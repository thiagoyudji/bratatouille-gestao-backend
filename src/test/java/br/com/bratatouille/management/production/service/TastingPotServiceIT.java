package br.com.bratatouille.management.production.service;

import br.com.bratatouille.management.generated.model.ProductionCreateRequest;
import br.com.bratatouille.management.generated.model.ProductionResponse;
import br.com.bratatouille.management.generated.model.PurchaseCreateRequest;
import br.com.bratatouille.management.generated.model.PurchaseItemRequest;
import br.com.bratatouille.management.generated.model.TastingPotDistributeRequest;
import br.com.bratatouille.management.generated.model.TastingPotResponse;
import br.com.bratatouille.management.generated.model.TastingPotUpdateRequest;
import br.com.bratatouille.management.auth.entity.AuthUser;
import br.com.bratatouille.management.auth.entity.UserRole;
import br.com.bratatouille.management.auth.repository.AuthUserRepository;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.lot.repository.LotRepository;
import br.com.bratatouille.management.partner.entity.Partner;
import br.com.bratatouille.management.partner.entity.PartnerRole;
import br.com.bratatouille.management.partner.repository.PartnerRepository;
import br.com.bratatouille.management.production.domain.TastingPotStatus;
import br.com.bratatouille.management.production.entity.TastingPot;
import br.com.bratatouille.management.production.repository.ProductionRepository;
import br.com.bratatouille.management.production.repository.TastingPotRepository;
import br.com.bratatouille.management.purchase.service.PurchaseService;
import br.com.bratatouille.management.recipe.domain.ItemQuantityData;
import br.com.bratatouille.management.recipe.entity.Recipe;
import br.com.bratatouille.management.recipe.repository.RecipeRepository;
import br.com.bratatouille.management.sales.repository.SalesOrderRepository;
import br.com.bratatouille.management.sellableStock.service.SellableStockService;
import br.com.bratatouille.management.stock.repository.StockRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class TastingPotServiceIT {

    @Autowired
    private ProductionService productionService;

    @Autowired
    private TastingPotService tastingPotService;

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private PartnerRepository partnerRepository;

    @Autowired
    private AuthUserRepository authUserRepository;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private RecipeRepository recipeRepository;

    @Autowired
    private StockRepository stockRepository;

    @Autowired
    private ProductionRepository productionRepository;

    @Autowired
    private LotRepository lotRepository;

    @Autowired
    private TastingPotRepository tastingPotRepository;

    @Autowired
    private SalesOrderRepository salesOrderRepository;

    @Autowired
    private SellableStockService sellableStockService;

    @Test
    void productionWithTastingPotsRegistersThemWithoutTouchingStockLotCostOrSales() {
        long salesOrdersBefore = salesOrderRepository.count();
        SeededRecipe seeded = seedRecipe();

        sellableStockService.ensureSellableStock(seeded.cake());

        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(seeded.recipe().getId());
        request.setProducedQuantity(new BigDecimal("2.000"));
        request.setTastingPotsQuantity(2L);

        ProductionResponse response = productionService.create(request);

        // The countable production is exactly as if no tasting pot existed:
        // same produced quantity, same cost math (seed: 2 x 2.000 g of flour
        // at R$ 2.00/g-unit cost -> R$ 8.00 total, R$ 4.00 per pot).
        assertEquals(2L, response.getTastingPotsQuantity());
        assertEquals(new BigDecimal("2.000"), response.getProducedQuantity());
        assertTrue(response.getTotalCost().compareTo(new BigDecimal("8.00")) == 0);
        assertTrue(response.getUnitCost().compareTo(new BigDecimal("4.000000")) == 0);

        // Physical stock and the production lot hold only the countable pots.
        assertEquals(new BigDecimal("2.000"),
                stockRepository.findByItemId(seeded.cake().getId()).orElseThrow().getQuantity());
        assertEquals(new BigDecimal("2.000"),
                lotRepository.findByProductionId(response.getId()).orElseThrow().getQuantity());

        // The sellable (admin/catalog) read shows only the countable stock.
        assertEquals(new BigDecimal("2.000"),
                sellableStockService.findAdminByItemId(seeded.cake().getId()).getCurrentStockQuantity());

        // No sale was created for the tasting pots.
        assertEquals(salesOrdersBefore, salesOrderRepository.count());

        // One tasting record holds the launched total, with no destination yet.
        List<TastingPot> records = tastingPotRepository.findAll().stream()
                .filter(record -> record.getProduction().getId().equals(response.getId()))
                .toList();
        assertEquals(1, records.size());
        assertEquals(2, records.get(0).getQuantity());
        assertEquals(TastingPotStatus.AGUARDANDO, records.get(0).getStatus());
        assertNull(records.get(0).getDestination());

        // The production reads carry the tasting total as information only.
        assertEquals(2L, productionService.findById(response.getId()).getTastingPotsQuantity());
        assertEquals(2L, productionService.findAll().stream()
                .filter(production -> production.getId().equals(response.getId()))
                .findFirst()
                .orElseThrow()
                .getTastingPotsQuantity());
    }

    @Test
    void productionWithoutTastingPotsRegistersNothing() {
        long tastingRecordsBefore = tastingPotRepository.count();
        SeededRecipe seeded = seedRecipe();

        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(seeded.recipe().getId());
        request.setProducedQuantity(new BigDecimal("2.000"));

        ProductionResponse response = productionService.create(request);

        assertEquals(0L, response.getTastingPotsQuantity());
        assertEquals(tastingRecordsBefore, tastingPotRepository.count());
        assertEquals(0L, tastingPotService.totalForProduction(response.getId()));
    }

    @Test
    void productionWithZeroTastingPotsRegistersNothing() {
        long tastingRecordsBefore = tastingPotRepository.count();
        SeededRecipe seeded = seedRecipe();

        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(seeded.recipe().getId());
        request.setProducedQuantity(new BigDecimal("2.000"));
        request.setTastingPotsQuantity(0L);

        ProductionResponse response = productionService.create(request);

        assertEquals(0L, response.getTastingPotsQuantity());
        assertEquals(tastingRecordsBefore, tastingPotRepository.count());
    }

    @Test
    void productionWithNegativeTastingPotsIsRejected() {
        long productionsBefore = productionRepository.count();
        long tastingRecordsBefore = tastingPotRepository.count();
        SeededRecipe seeded = seedRecipe();

        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(seeded.recipe().getId());
        request.setProducedQuantity(new BigDecimal("2.000"));
        request.setTastingPotsQuantity(-1L);

        assertThrows(IllegalArgumentException.class, () -> productionService.create(request));

        assertEquals(productionsBefore, productionRepository.count());
        assertEquals(tastingRecordsBefore, tastingPotRepository.count());
    }

    @Test
    void updateRecordsWhereThePotWentAndWhetherItConverted() {
        SeededRecipe seeded = seedRecipe();
        ProductionResponse production = createProductionWithTastingPots(seeded.recipe(), 2L);

        TastingPotResponse record = tastingPotService.findAll().stream()
                .filter(candidate -> candidate.getProductionId().equals(production.getId()))
                .findFirst()
                .orElseThrow();
        assertEquals("Cake", record.getOutputItemName());
        assertEquals("Cake recipe", record.getRecipeName());
        assertEquals(br.com.bratatouille.management.generated.model.TastingPotStatus.AGUARDANDO,
                record.getStatus());

        TastingPotUpdateRequest update = new TastingPotUpdateRequest();
        update.setDestination("Padaria X — dono Fulano");
        update.setStatus(br.com.bratatouille.management.generated.model.TastingPotStatus.CONVERTEU);
        update.setNote("Pediu 12 potes na semana seguinte");

        TastingPotResponse updated = tastingPotService.update(record.getId(), update);

        assertEquals("Padaria X — dono Fulano", updated.getDestination());
        assertEquals(br.com.bratatouille.management.generated.model.TastingPotStatus.CONVERTEU,
                updated.getStatus());
        assertEquals("Pediu 12 potes na semana seguinte", updated.getNote());

        TastingPot persisted = tastingPotRepository.findById(record.getId()).orElseThrow();
        assertEquals("Padaria X — dono Fulano", persisted.getDestination());
        assertEquals(TastingPotStatus.CONVERTEU, persisted.getStatus());
    }

    @Test
    void distributeSplitsTheRecordAndKeepsTheProductionTotal() {
        SeededRecipe seeded = seedRecipe();
        ProductionResponse production = createProductionWithTastingPots(seeded.recipe(), 3L);

        TastingPotResponse source = tastingPotService.findAll().stream()
                .filter(candidate -> candidate.getProductionId().equals(production.getId()))
                .findFirst()
                .orElseThrow();

        TastingPotDistributeRequest distribute = new TastingPotDistributeRequest();
        distribute.setQuantity(1L);
        distribute.setDestination("Padaria X — dono Fulano");

        TastingPotResponse created = tastingPotService.distribute(source.getId(), distribute);

        assertEquals(1L, created.getQuantity());
        assertEquals("Padaria X — dono Fulano", created.getDestination());
        assertEquals(br.com.bratatouille.management.generated.model.TastingPotStatus.AGUARDANDO,
                created.getStatus());

        assertEquals(2, tastingPotRepository.findById(source.getId()).orElseThrow().getQuantity());
        assertEquals(3L, tastingPotService.totalForProduction(production.getId()));
        assertEquals(2, tastingPotService.findAll().stream()
                .filter(candidate -> candidate.getProductionId().equals(production.getId()))
                .count());
    }

    @Test
    void distributeRejectsQuantitiesThatWouldEmptyOrExceedTheRecord() {
        SeededRecipe seeded = seedRecipe();
        ProductionResponse production = createProductionWithTastingPots(seeded.recipe(), 3L);

        TastingPotResponse source = tastingPotService.findAll().stream()
                .filter(candidate -> candidate.getProductionId().equals(production.getId()))
                .findFirst()
                .orElseThrow();

        TastingPotDistributeRequest everything = new TastingPotDistributeRequest();
        everything.setQuantity(3L);
        assertThrows(IllegalArgumentException.class,
                () -> tastingPotService.distribute(source.getId(), everything));

        TastingPotDistributeRequest zero = new TastingPotDistributeRequest();
        zero.setQuantity(0L);
        assertThrows(IllegalArgumentException.class,
                () -> tastingPotService.distribute(source.getId(), zero));

        assertEquals(3L, tastingPotService.totalForProduction(production.getId()));
    }

    private ProductionResponse createProductionWithTastingPots(Recipe recipe, long tastingPots) {
        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(recipe.getId());
        request.setProducedQuantity(new BigDecimal("2.000"));
        request.setTastingPotsQuantity(tastingPots);

        return productionService.create(request);
    }

    private record SeededRecipe(Item cake, Recipe recipe) {
    }

    private SeededRecipe seedRecipe() {
        // A partner payer is only eligible when associated with an active
        // ADMIN dashboard user (PurchaseService rule) — same seed pattern as
        // ProductionServiceIT.
        AuthUser admin = authUserRepository.save(
                new AuthUser("tasting-admin", "hash", UserRole.ADMIN));
        Partner payer = new Partner(
                "Tasting Partner",
                true,
                new BigDecimal("50.00"),
                LocalDateTime.of(2026, 8, 1, 10, 0),
                Set.of(PartnerRole.ADMIN)
        );
        payer.associateAuthUser(admin);
        payer = partnerRepository.save(payer);

        Item flour = itemRepository.save(new Item(
                "Tasting Flour",
                ItemType.INGREDIENT,
                UnitType.G,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        Item cake = itemRepository.save(new Item(
                "Cake",
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        seedPurchase(payer, flour, new BigDecimal("10.000"), new BigDecimal("20.00"));

        Recipe recipe = recipeRepository.save(Recipe.create(
                "Cake recipe",
                cake,
                List.of(new ItemQuantityData(flour, new BigDecimal("2.000"), BigDecimal.ONE))
        ));

        return new SeededRecipe(cake, recipe);
    }

    private void seedPurchase(Partner payer, Item item, BigDecimal quantity, BigDecimal totalValue) {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.PARTNER);
        request.setPaidByPartnerId(payer.getId());
        request.setPurchaseDate(LocalDate.of(2026, 8, 4));
        request.setSupplier("Tasting seed supplier");

        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(quantity);
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(totalValue);
        request.setItems(List.of(purchaseItem));

        purchaseService.create(request);
    }
}
