package br.com.bratatouille.management.productionSimulation.service;

import br.com.bratatouille.management.generated.model.ProductionCreateRequest;
import br.com.bratatouille.management.generated.model.ProductionSimulationItemResponse;
import br.com.bratatouille.management.generated.model.ProductionSimulationPurchaseItemResponse;
import br.com.bratatouille.management.generated.model.ProductionSimulationRequest;
import br.com.bratatouille.management.generated.model.ProductionSimulationResponse;
import br.com.bratatouille.management.generated.model.PurchaseCreateRequest;
import br.com.bratatouille.management.generated.model.PurchaseItemRequest;
import br.com.bratatouille.management.generated.model.RecipeCreateRequest;
import br.com.bratatouille.management.generated.model.RecipeItemRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.production.repository.ProductionRepository;
import br.com.bratatouille.management.production.service.ProductionService;
import br.com.bratatouille.management.purchase.service.PurchaseService;
import br.com.bratatouille.management.recipe.service.RecipeService;
import br.com.bratatouille.management.stock.entity.Stock;
import br.com.bratatouille.management.stock.repository.StockRepository;
import br.com.bratatouille.management.stockLot.repository.StockLotRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Dynamic simulation (Thiago, 2026-12-11): a rule of three over the recipe.
 * Reference recipe used by most tests: 10,000 g olive + 2,000 g sugar +
 * 1 jar per pot, yielding 100 pots per batch. Olive bought at R$ 0.02/g,
 * sugar at R$ 0.01/g (ceiling = highest price ever paid).
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ProductionSimulationDynamicIT {

    @Autowired
    private ProductionSimulationService simulationService;
    @Autowired
    private ProductionService productionService;
    @Autowired
    private RecipeService recipeService;
    @Autowired
    private PurchaseService purchaseService;
    @Autowired
    private ItemRepository itemRepository;
    @Autowired
    private StockRepository stockRepository;
    @Autowired
    private StockLotRepository stockLotRepository;
    @Autowired
    private ProductionRepository productionRepository;

    @Test
    void byPotsScalesEveryIngredientProportionally() {
        Fixture f = fixture("pots");

        // 50 pots = half a batch: olive 5,000 g, sugar 1,000 g, 50 jars.
        ProductionSimulationResponse response = simulationService.simulate(f.recipeId, new BigDecimal("50"));

        assertEquals(0, new BigDecimal("50").compareTo(response.getQuantity()));
        assertEquals(0, new BigDecimal("5000").compareTo(line(response, f.olive).getUsableQuantity()));
        assertEquals(0, new BigDecimal("5000").compareTo(line(response, f.olive).getRequiredQuantity()));
        assertEquals(0, new BigDecimal("1000").compareTo(line(response, f.sugar).getUsableQuantity()));
        assertEquals(0, new BigDecimal("50").compareTo(line(response, f.jar).getRequiredQuantity()));
    }

    @Test
    void anchorScalesTheWholeRecipeBySimpleProportion() {
        Fixture f = fixture("anchor");
        f.olive.changeYieldPercentage(new BigDecimal("0.8"));
        itemRepository.save(f.olive);

        // 2,000 g of olive = 20% of the 10,000 g batch: everything at 20%,
        // 20 pots. The olive's 80% yield grosses its need up to 2,500 g.
        ProductionSimulationResponse response = simulationService.simulateFromInputs(
                anchorRequest(f.recipeId, f.olive, "2000"));

        assertEquals(0, new BigDecimal("20").compareTo(response.getBatchPercentage()));
        assertEquals(0, new BigDecimal("20").compareTo(response.getQuantity()));
        assertEquals(f.olive.getId(), response.getAnchorItemId());
        assertEquals(0, new BigDecimal("2000").compareTo(response.getAnchorQuantity()));

        ProductionSimulationItemResponse olive = line(response, f.olive);
        assertEquals(0, new BigDecimal("2000").compareTo(olive.getUsableQuantity()));
        assertEquals(0, new BigDecimal("2500").compareTo(olive.getRequiredQuantity()));
        assertEquals(0, new BigDecimal("500").compareTo(olive.getLossQuantity()));
        assertEquals(0, new BigDecimal("0.8").compareTo(olive.getYieldPercentage()));

        assertEquals(0, new BigDecimal("400").compareTo(line(response, f.sugar).getUsableQuantity()));
        assertEquals(0, new BigDecimal("20").compareTo(line(response, f.jar).getRequiredQuantity()));
    }

    @Test
    void shortageIsMeasuredAgainstStockWithZeroFloorAndBuildsTheShoppingList() {
        Fixture f = fixture("shortage");
        buy(f.olive, "10000", "200.00"); // R$ 0.02/g
        buy(f.sugar, "10000", "100.00"); // R$ 0.01/g
        setStock(f.olive, "1000");
        setStock(f.sugar, "5000");

        // 50 pots: olive needs 5,000 (has 1,000 -> missing 4,000);
        // sugar needs 1,000 (has 5,000 -> missing 0, floor);
        // jars need 50 (no stock row -> missing 50, never bought).
        ProductionSimulationResponse response = simulationService.simulate(f.recipeId, new BigDecimal("50"));

        assertEquals(0, new BigDecimal("4000").compareTo(line(response, f.olive).getMissingQuantity()));
        assertEquals(0, BigDecimal.ZERO.compareTo(line(response, f.sugar).getMissingQuantity()));
        assertEquals(0, new BigDecimal("50").compareTo(line(response, f.jar).getMissingQuantity()));

        // Shopping list carries ONLY the shortages.
        assertEquals(2, response.getPurchaseItems().size());
        ProductionSimulationPurchaseItemResponse oliveBuy = purchaseLine(response, f.olive);
        assertEquals(0, new BigDecimal("4000").compareTo(oliveBuy.getQuantity()));
        assertEquals(0, new BigDecimal("80.00").compareTo(oliveBuy.getTotalCost()));
        assertFalse(oliveBuy.getNoPriceReference());
        assertTrue(response.getPurchaseItems().stream()
                .noneMatch(p -> p.getItemId().equals(f.sugar.getId())));
    }

    @Test
    void registeredYieldGrossesUpThePurchaseNeed() {
        Fixture f = fixture("grossup");
        f.olive.changeYieldPercentage(new BigDecimal("0.8"));
        itemRepository.save(f.olive);
        buy(f.olive, "10000", "200.00"); // R$ 0.02/g
        setStock(f.olive, "0");

        // The desenho example: the recipe uses 10,000 g clean; at 80%
        // yield, 12,500 g must be bought. 100 pots -> cost R$ 250.00,
        // R$ 2.50 per pot.
        ProductionSimulationResponse response = simulationService.simulate(f.recipeId, new BigDecimal("100"));

        ProductionSimulationItemResponse olive = line(response, f.olive);
        assertEquals(0, new BigDecimal("10000").compareTo(olive.getUsableQuantity()));
        assertEquals(0, new BigDecimal("12500").compareTo(olive.getRequiredQuantity()));
        assertEquals(0, new BigDecimal("2500").compareTo(olive.getLossQuantity()));
        assertEquals(0, new BigDecimal("12500").compareTo(olive.getMissingQuantity()));

        ProductionSimulationPurchaseItemResponse oliveBuy = purchaseLine(response, f.olive);
        assertEquals(0, new BigDecimal("12500").compareTo(oliveBuy.getQuantity()));
        assertEquals(0, new BigDecimal("250.00").compareTo(oliveBuy.getTotalCost()));
        assertEquals(0, new BigDecimal("2.50").compareTo(response.getEstimatedCostPerPot()));
    }

    @Test
    void neverBoughtItemIsFlaggedWithoutBlockingTheEstimate() {
        Fixture f = fixture("noprice");
        Item herb = item("Dynamic herb " + "noprice", ItemType.INGREDIENT, UnitType.G);
        buy(f.olive, "10000", "200.00");
        Long recipeId = recipe(f.jam, List.of(
                line(f.olive, "10000"), line(herb, "500"), line(f.jar, "1")));

        ProductionSimulationResponse response = simulationService.simulate(recipeId, new BigDecimal("10"));

        ProductionSimulationItemResponse herbLine = line(response, herb);
        assertTrue(herbLine.getNoPriceReference());
        assertNull(herbLine.getUnitCost());
        assertEquals(0, new BigDecimal("0.02").compareTo(line(response, f.olive).getUnitCost()));
        assertTrue(response.getEstimateIncomplete());

        ProductionSimulationPurchaseItemResponse herbBuy = purchaseLine(response, herb);
        assertTrue(herbBuy.getNoPriceReference());
        assertNull(herbBuy.getTotalCost());
    }

    @Test
    void simulationWorksWithNoStockAtAll() {
        Fixture f = fixture("nostock");

        ProductionSimulationResponse byAnchor = simulationService.simulateFromInputs(
                anchorRequest(f.recipeId, f.olive, "2000"));
        assertEquals(0, new BigDecimal("20").compareTo(byAnchor.getQuantity()));
        assertEquals(0, BigDecimal.ZERO.compareTo(line(byAnchor, f.olive).getCurrentStock()));
        assertEquals(0, new BigDecimal("2000").compareTo(line(byAnchor, f.olive).getMissingQuantity()));

        ProductionSimulationResponse byTarget = simulationService.simulateFromInputs(
                targetRequest(f.recipeId, "30"));
        assertEquals(0, new BigDecimal("30").compareTo(byTarget.getQuantity()));
        assertEquals(0, new BigDecimal("3000").compareTo(line(byTarget, f.olive).getMissingQuantity()));
    }

    @Test
    void simulationPersistsAndMovesNothing() {
        Fixture f = fixture("readonly");
        buy(f.olive, "10000", "200.00");
        setStock(f.olive, "3000");

        long productionsBefore = productionRepository.count();
        long lotsBefore = stockLotRepository.count();
        long itemsBefore = itemRepository.count();

        simulationService.simulateFromInputs(anchorRequest(f.recipeId, f.olive, "2000"));
        simulationService.simulate(f.recipeId, new BigDecimal("50"));

        assertEquals(productionsBefore, productionRepository.count());
        assertEquals(lotsBefore, stockLotRepository.count());
        assertEquals(itemsBefore, itemRepository.count());
        assertEquals(0, new BigDecimal("3000").compareTo(
                stockRepository.findByItemId(f.olive.getId()).orElseThrow().getQuantity()));
    }

    @Test
    void productionIsRefusedNamingExactlyWhatIsMissing() {
        Fixture f = fixture("gate");
        setStock(f.olive, "3000");
        setStock(f.sugar, "5000");
        setStock(f.jar, "200");
        long productionsBefore = productionRepository.count();

        // One batch (100 pots) needs 10,000 g of olive; only 3,000 g exist.
        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(f.recipeId);
        request.setProducedQuantity(new BigDecimal("100"));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> productionService.create(request));
        assertTrue(error.getMessage().contains(f.olive.getName()), error.getMessage());
        assertTrue(error.getMessage().contains("missing: 7000"), error.getMessage());

        assertEquals(productionsBefore, productionRepository.count());
        assertEquals(0, new BigDecimal("3000").compareTo(
                stockRepository.findByItemId(f.olive.getId()).orElseThrow().getQuantity()));
    }

    @Test
    void productionIsRefusedWhenTheItemHasNoStockRecordAtAll() {
        Fixture f = fixture("gateempty");
        setStock(f.sugar, "5000");
        setStock(f.jar, "200");

        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(f.recipeId);
        request.setProducedQuantity(new BigDecimal("100"));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> productionService.create(request));
        assertTrue(error.getMessage().contains(f.olive.getName()), error.getMessage());
        assertTrue(error.getMessage().contains("available: 0"), error.getMessage());
        assertTrue(error.getMessage().contains("missing: 10000"), error.getMessage());
    }

    @Test
    void anchorValidationRejectsBadCombinations() {
        Fixture f = fixture("validation");

        // Anchor outside the recipe.
        Item outsider = item("Dynamic outsider validation", ItemType.INGREDIENT, UnitType.G);
        assertThrows(IllegalArgumentException.class, () -> simulationService.simulateFromInputs(
                anchorRequest(f.recipeId, outsider, "100")));

        // Packaging cannot anchor.
        assertThrows(IllegalArgumentException.class, () -> simulationService.simulateFromInputs(
                anchorRequest(f.recipeId, f.jar, "10")));

        // Non-positive anchor quantity.
        assertThrows(IllegalArgumentException.class, () -> simulationService.simulateFromInputs(
                anchorRequest(f.recipeId, f.olive, "0")));

        // Anchor combined with a target.
        ProductionSimulationRequest mixed = anchorRequest(f.recipeId, f.olive, "100");
        mixed.setPlannedFinishedQuantity(new BigDecimal("10"));
        assertThrows(IllegalArgumentException.class,
                () -> simulationService.simulateFromInputs(mixed));
    }

    // ---------- helpers ----------

    private record Fixture(Item olive, Item sugar, Item jar, Item jam, Long recipeId) {
    }

    private Fixture fixture(String tag) {
        Item olive = item("Dynamic olive " + tag, ItemType.INGREDIENT, UnitType.G);
        Item sugar = item("Dynamic sugar " + tag, ItemType.INGREDIENT, UnitType.G);
        Item jar = item("Dynamic jar " + tag, ItemType.PACKAGING, UnitType.UN);
        Item jam = item("Dynamic jam " + tag, ItemType.FINISHED_PRODUCT, UnitType.UN);
        Long recipeId = recipe(jam, List.of(
                line(olive, "10000"), line(sugar, "2000"), line(jar, "1")));
        return new Fixture(olive, sugar, jar, jam, recipeId);
    }

    private Item item(String name, ItemType type, UnitType unit) {
        return itemRepository.save(new Item(name, type, unit, null, null));
    }

    private RecipeItemRequest line(Item item, String quantity) {
        RecipeItemRequest request = new RecipeItemRequest();
        request.setItemId(item.getId());
        request.setQuantity(new BigDecimal(quantity));
        return request;
    }

    private Long recipe(Item output, List<RecipeItemRequest> items) {
        RecipeCreateRequest request = new RecipeCreateRequest();
        request.setName("Dynamic recipe " + output.getName());
        request.setOutputItemId(output.getId());
        request.setYieldQuantity(new BigDecimal("100"));
        request.setItems(items);
        return recipeService.create(request).getId();
    }

    private void buy(Item item, String quantity, String totalPrice) {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE);
        request.setPurchaseDate(LocalDate.now());
        request.setSupplier("Dynamic simulation supplier");
        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(new BigDecimal(quantity));
        purchaseItem.setUnit(item.getBaseUnit() == UnitType.UN
                ? PurchaseItemRequest.UnitEnum.UN
                : PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(new BigDecimal(totalPrice));
        request.setItems(List.of(purchaseItem));
        purchaseService.create(request);
    }

    private void setStock(Item item, String quantity) {
        Stock stock = stockRepository.findByItemId(item.getId())
                .orElseGet(() -> new Stock(item, BigDecimal.ZERO));
        stock.adjust(new BigDecimal(quantity));
        stockRepository.save(stock);
    }

    private ProductionSimulationRequest anchorRequest(Long recipeId, Item anchor, String quantity) {
        ProductionSimulationRequest request = new ProductionSimulationRequest();
        request.setRecipeId(recipeId);
        request.setAnchorItemId(anchor.getId());
        request.setAnchorQuantity(new BigDecimal(quantity));
        return request;
    }

    private ProductionSimulationRequest targetRequest(Long recipeId, String pots) {
        ProductionSimulationRequest request = new ProductionSimulationRequest();
        request.setRecipeId(recipeId);
        request.setPlannedFinishedQuantity(new BigDecimal(pots));
        return request;
    }

    private ProductionSimulationItemResponse line(ProductionSimulationResponse response, Item item) {
        return response.getItems().stream()
                .filter(l -> l.getItemId().equals(item.getId()))
                .findFirst().orElseThrow();
    }

    private ProductionSimulationPurchaseItemResponse purchaseLine(
            ProductionSimulationResponse response, Item item) {
        return response.getPurchaseItems().stream()
                .filter(p -> p.getItemId().equals(item.getId()))
                .findFirst().orElseThrow();
    }
}
