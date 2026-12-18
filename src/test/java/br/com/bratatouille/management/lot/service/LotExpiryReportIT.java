package br.com.bratatouille.management.lot.service;

import br.com.bratatouille.management.generated.model.LotExpiryReportResponse;
import br.com.bratatouille.management.generated.model.LotExpiryResponse;
import br.com.bratatouille.management.generated.model.ProductionCreateRequest;
import br.com.bratatouille.management.generated.model.ProductionResponse;
import br.com.bratatouille.management.generated.model.PurchaseCreateRequest;
import br.com.bratatouille.management.generated.model.PurchaseItemRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.production.service.ProductionService;
import br.com.bratatouille.management.purchase.service.PurchaseService;
import br.com.bratatouille.management.recipe.domain.ItemQuantityData;
import br.com.bratatouille.management.recipe.entity.Recipe;
import br.com.bratatouille.management.recipe.repository.RecipeRepository;
import br.com.bratatouille.management.stock.entity.Stock;
import br.com.bratatouille.management.stock.repository.StockRepository;
import br.com.bratatouille.management.stockLot.entity.StockLot;
import br.com.bratatouille.management.stockLot.repository.StockLotRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Expiry report (idea round 2026-12-17, item 8): production lots expired or
 * expiring within the horizon, with the quantity still on hand and the money
 * sitting in them at the lots' real cost. Productions are created "today"
 * through the real service and then backdated in the database, because the
 * creation flow always stamps the current date.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class LotExpiryReportIT {

    @Autowired
    private LotService lotService;

    @Autowired
    private ProductionService productionService;

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private RecipeRepository recipeRepository;

    @Autowired
    private StockRepository stockRepository;

    @Autowired
    private StockLotRepository stockLotRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @PersistenceContext
    private EntityManager entityManager;

    @Test
    void expiredLotComesFirstAndTotalsSeparateExpiredFromExpiring() {
        Item flour = saveItem("Expiry flour", ItemType.INGREDIENT, UnitType.G);
        Item cake = saveItem("Expiry cake", ItemType.FINISHED_PRODUCT, UnitType.UN);
        buyCompany(flour, "1000", "100.00");
        Recipe recipe = saveRecipe("Expiry cake recipe", cake, flour, "100");

        ProductionResponse expiredProduction = produce(recipe, "10");
        backdate(expiredProduction.getId(), LocalDate.now().minusDays(200));

        ProductionResponse expiringProduction = produce(recipe, "4");
        backdate(expiringProduction.getId(), LocalDate.now().minusDays(170));

        LotExpiryReportResponse report = lotService.findExpiringSoon(60);

        assertEquals(2, report.getLots().size());

        LotExpiryResponse expired = report.getLots().get(0);
        assertEquals(expiredProduction.getId(), expired.getProductionId());
        assertEquals(Boolean.TRUE, expired.getExpired());
        assertTrue(expired.getDaysRemaining() < 0);
        assertEquals(0, new BigDecimal("10").compareTo(expired.getQuantityOnHand()));
        // 100 g at R$ 0.10/g = R$ 10.00 of cost over 10 pots -> R$ 1.00 a pot.
        assertEquals(0, new BigDecimal("1.00").compareTo(expired.getUnitCost()));
        assertEquals(0, new BigDecimal("10.00").compareTo(expired.getTotalCostValue()));
        assertEquals(Boolean.FALSE, expired.getCostIncomplete());

        LotExpiryResponse expiring = report.getLots().get(1);
        assertEquals(expiringProduction.getId(), expiring.getProductionId());
        assertEquals(Boolean.FALSE, expiring.getExpired());
        LocalDate expectedExpiry = LocalDate.now().minusDays(170).plusMonths(6);
        assertEquals(expectedExpiry, expiring.getExpirationDate());
        assertEquals(ChronoUnit.DAYS.between(LocalDate.now(), expectedExpiry), expiring.getDaysRemaining());
        // 40 g at R$ 0.10/g = R$ 4.00 of cost over 4 pots -> R$ 1.00 a pot.
        assertEquals(0, new BigDecimal("1.00").compareTo(expiring.getUnitCost()));
        assertEquals(0, new BigDecimal("4.00").compareTo(expiring.getTotalCostValue()));

        assertEquals(0, new BigDecimal("14").compareTo(report.getTotalQuantityOnHand()));
        assertEquals(0, new BigDecimal("14.00").compareTo(report.getTotalValueAtRisk()));
        assertEquals(0, new BigDecimal("10").compareTo(report.getExpiredQuantity()));
        assertEquals(0, new BigDecimal("10.00").compareTo(report.getExpiredValue()));
        assertEquals(Boolean.FALSE, report.getHasCostIncomplete());
        assertEquals(60, report.getHorizonDays());
    }

    @Test
    void lotOutsideTheHorizonIsExcludedUntilTheHorizonReachesIt() {
        Item flour = saveItem("Horizon flour", ItemType.INGREDIENT, UnitType.G);
        Item cake = saveItem("Horizon cake", ItemType.FINISHED_PRODUCT, UnitType.UN);
        buyCompany(flour, "1000", "100.00");
        Recipe recipe = saveRecipe("Horizon cake recipe", cake, flour, "100");

        ProductionResponse fresh = produce(recipe, "5");

        assertTrue(lotService.findExpiringSoon(60).getLots().isEmpty());
        assertTrue(lotService.findExpiringSoon(null).getLots().isEmpty());
        assertTrue(lotService.findExpiringSoon(0).getLots().isEmpty());

        LotExpiryReportResponse wide = lotService.findExpiringSoon(200);
        assertEquals(1, wide.getLots().size());
        assertEquals(fresh.getId(), wide.getLots().get(0).getProductionId());
        assertEquals(Boolean.FALSE, wide.getLots().get(0).getExpired());
    }

    @Test
    void fullyDrainedLotIsExcludedAndPartialDrainShowsWhatIsLeft() {
        Item flour = saveItem("Drain flour", ItemType.INGREDIENT, UnitType.G);
        Item cake = saveItem("Drain cake", ItemType.FINISHED_PRODUCT, UnitType.UN);
        buyCompany(flour, "2000", "200.00");
        Recipe recipe = saveRecipe("Drain cake recipe", cake, flour, "100");

        ProductionResponse drained = produce(recipe, "10");
        backdate(drained.getId(), LocalDate.now().minusDays(170));
        drainProductionLot(drained.getId(), "10");

        ProductionResponse partial = produce(recipe, "10");
        backdate(partial.getId(), LocalDate.now().minusDays(170));
        drainProductionLot(partial.getId(), "4");

        LotExpiryReportResponse report = lotService.findExpiringSoon(60);

        assertEquals(1, report.getLots().size());
        LotExpiryResponse entry = report.getLots().get(0);
        assertEquals(partial.getId(), entry.getProductionId());
        assertEquals(0, new BigDecimal("10").compareTo(entry.getProducedQuantity()));
        assertEquals(0, new BigDecimal("6").compareTo(entry.getQuantityOnHand()));
        assertEquals(0, new BigDecimal("6.00").compareTo(entry.getTotalCostValue()));
        assertEquals(0, new BigDecimal("6.00").compareTo(report.getTotalValueAtRisk()));
    }

    @Test
    void lotWithIncompleteCostIsFlaggedInsteadOfDisguised() {
        Item orphan = saveItem("Orphan input", ItemType.INGREDIENT, UnitType.G);
        Item output = saveItem("Orphan product", ItemType.FINISHED_PRODUCT, UnitType.UN);
        // Stock balance without any purchase lot behind it: the production
        // cannot be fully priced, and the report must say so.
        stockRepository.save(new Stock(orphan, new BigDecimal("1000")));
        Recipe recipe = saveRecipe("Orphan recipe", output, orphan, "100");

        ProductionResponse production = produce(recipe, "5");
        backdate(production.getId(), LocalDate.now().minusDays(170));

        LotExpiryReportResponse report = lotService.findExpiringSoon(60);

        assertEquals(1, report.getLots().size());
        assertEquals(Boolean.TRUE, report.getLots().get(0).getCostIncomplete());
        assertEquals(Boolean.TRUE, report.getHasCostIncomplete());
    }

    @Test
    void negativeHorizonIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> lotService.findExpiringSoon(-1));
    }

    private Item saveItem(String name, ItemType type, UnitType unit) {
        return itemRepository.save(new Item(
                name,
                type,
                unit,
                new BigDecimal("1.000"),
                new BigDecimal("1.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));
    }

    private void buyCompany(Item item, String quantity, String totalValue) {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE);
        request.setPurchaseDate(LocalDate.now());
        request.setSupplier("Expiry supplier");

        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(new BigDecimal(quantity));
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(new BigDecimal(totalValue));
        request.setItems(List.of(purchaseItem));

        purchaseService.create(request);
    }

    private Recipe saveRecipe(String name, Item output, Item input, String inputQuantity) {
        // Yield of 10 pots per batch of the recipe: with 100 g of input in
        // the recipe, each pot consumes 10 g.
        return recipeRepository.save(Recipe.create(
                name,
                output,
                new BigDecimal("10"),
                List.of(new ItemQuantityData(input, new BigDecimal(inputQuantity), BigDecimal.ONE))
        ));
    }

    private ProductionResponse produce(Recipe recipe, String quantity) {
        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(recipe.getId());
        request.setProducedQuantity(new BigDecimal(quantity));
        return productionService.create(request);
    }

    /** Moves a production (and its validity + stock lots) to a past date. */
    private void backdate(Long productionId, LocalDate productionDate) {
        LocalDate expirationDate = productionDate.plusMonths(6);
        jdbcTemplate.update("UPDATE productions SET production_date = ? WHERE id = ?",
                productionDate, productionId);
        jdbcTemplate.update("UPDATE lots SET production_date = ?, expiration_date = ? WHERE production_id = ?",
                productionDate, expirationDate, productionId);
        jdbcTemplate.update("UPDATE stock_lots SET lot_date = ? WHERE production_id = ?",
                productionDate, productionId);
        // The JDBC backdoor bypasses JPA: flush and clear so the report
        // reads the backdated rows, not the copies still held in memory.
        entityManager.flush();
        entityManager.clear();
    }

    private void drainProductionLot(Long productionId, String quantity) {
        StockLot stockLot = stockLotRepository.findByProductionId(productionId).orElseThrow();
        stockLot.consume(new BigDecimal(quantity));
        stockLotRepository.save(stockLot);
    }
}
