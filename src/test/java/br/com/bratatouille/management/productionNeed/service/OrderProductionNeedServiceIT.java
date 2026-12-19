package br.com.bratatouille.management.productionNeed.service;

import br.com.bratatouille.management.generated.model.OrderProductionNeedResponse;
import br.com.bratatouille.management.generated.model.OrderProductionPurchaseDraftResponse;
import br.com.bratatouille.management.generated.model.ProductionSimulationRequest;
import br.com.bratatouille.management.generated.model.ProductionSimulationResponse;
import br.com.bratatouille.management.generated.model.PurchaseCreateRequest;
import br.com.bratatouille.management.generated.model.PurchaseItemRequest;
import br.com.bratatouille.management.generated.model.SalesOrderCreateRequest;
import br.com.bratatouille.management.generated.model.SalesOrderItemRequest;
import br.com.bratatouille.management.generated.model.SalesOrderResponse;
import br.com.bratatouille.management.generated.model.SellableStockUpsertRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.productionNeed.domain.ProductionNeedPurchasePolicy;
import br.com.bratatouille.management.productionSimulation.service.ProductionSimulationService;
import br.com.bratatouille.management.purchase.service.PurchaseService;
import br.com.bratatouille.management.recipe.domain.ItemQuantityData;
import br.com.bratatouille.management.recipe.entity.Recipe;
import br.com.bratatouille.management.recipe.repository.RecipeRepository;
import br.com.bratatouille.management.sales.service.SalesOrderService;
import br.com.bratatouille.management.sellableStock.service.SellableStockService;
import br.com.bratatouille.management.stock.entity.Stock;
import br.com.bratatouille.management.stock.repository.StockRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class OrderProductionNeedServiceIT {

    @Autowired
    private OrderProductionNeedService productionNeedService;

    @Autowired
    private SalesOrderService salesOrderService;

    @Autowired
    private ProductionSimulationService productionSimulationService;

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private SellableStockService sellableStockService;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private StockRepository stockRepository;

    @Autowired
    private RecipeRepository recipeRepository;

    @Test
    void orderWithinRealStockHasNoProductionNeed() {
        Item product = saveFinishedItem("Product Full Coverage");
        upsertSellableStock(product.getId());
        stockRepository.save(new Stock(product, new BigDecimal("10.000")));

        SalesOrderResponse created = salesOrderService.create(orderRequest(product.getId(), "4"));
        salesOrderService.approve(created.getId());

        OrderProductionNeedResponse need = productionNeedService.findNeed(created.getId());

        assertEquals(Boolean.FALSE, need.getHasNeed());
        assertEquals(0, BigDecimal.ZERO.compareTo(need.getTotalToProduce()));
        assertEquals(OrderProductionNeedResponse.BasisEnum.RECORDED, need.getBasis());
        assertEquals(OrderProductionNeedResponse.ApprovalStatusEnum.NOT_REQUIRED, need.getApprovalStatus());
        assertEquals(0, new BigDecimal("4").compareTo(need.getItems().get(0).getCoveredQuantity()));
        assertEquals(0, BigDecimal.ZERO.compareTo(need.getItems().get(0).getToProduceQuantity()));
        assertNull(need.getSimulation());
    }

    /**
     * Thiago's acceptance case (2026-12-17): 20 ordered x 10 in real stock.
     * Before approval the need is only projected and the real stock is
     * untouched; on approval, 10 draw down and 10 become the need.
     */
    @Test
    void twentyOrderedTenInStockTenToProduceOnApproval() {
        Item product = saveFinishedItem("Product Twenty Ten");
        upsertSellableStock(product.getId());
        stockRepository.save(new Stock(product, new BigDecimal("10.000")));

        SalesOrderResponse created = salesOrderService.create(orderRequest(product.getId(), "20"));

        OrderProductionNeedResponse projected = productionNeedService.findNeed(created.getId());
        assertEquals(OrderProductionNeedResponse.BasisEnum.ESTIMATED, projected.getBasis());
        assertEquals(Boolean.TRUE, projected.getHasNeed());
        assertEquals(0, new BigDecimal("10").compareTo(projected.getItems().get(0).getCoveredQuantity()));
        assertEquals(0, new BigDecimal("10").compareTo(projected.getItems().get(0).getToProduceQuantity()));
        assertEquals(0, new BigDecimal("10").compareTo(projected.getTotalToProduce()));
        // Nothing was drawn down yet: the split is realized at approval.
        assertEquals(0, new BigDecimal("10.000").compareTo(
                stockRepository.findByItemId(product.getId()).orElseThrow().getQuantity()));

        salesOrderService.approve(created.getId());

        assertEquals(0, BigDecimal.ZERO.compareTo(
                stockRepository.findByItemId(product.getId()).orElseThrow().getQuantity()));

        OrderProductionNeedResponse realized = productionNeedService.findNeed(created.getId());
        assertEquals(OrderProductionNeedResponse.BasisEnum.RECORDED, realized.getBasis());
        assertEquals(0, new BigDecimal("10").compareTo(realized.getItems().get(0).getCoveredQuantity()));
        assertEquals(0, new BigDecimal("10").compareTo(realized.getItems().get(0).getToProduceQuantity()));
        assertEquals(0, new BigDecimal("10").compareTo(realized.getTotalToProduce()));
        assertEquals(OrderProductionNeedResponse.ApprovalStatusEnum.PENDING, realized.getApprovalStatus());
    }

    @Test
    void aggregatedSimulationMatchesEngineForTheSamePots() {
        Item flour = saveIngredient("Flour Match", UnitType.G);
        stockRepository.save(new Stock(flour, new BigDecimal("15.000")));

        Item product = saveFinishedItem("Product Match");
        upsertSellableStock(product.getId());
        stockRepository.save(new Stock(product, new BigDecimal("3.000")));
        Recipe recipe = recipeRepository.save(Recipe.create(
                "Match recipe", product, new BigDecimal("10"),
                List.of(new ItemQuantityData(flour, new BigDecimal("100.000")))));

        SalesOrderResponse created = salesOrderService.create(orderRequest(product.getId(), "5"));
        salesOrderService.approve(created.getId());

        OrderProductionNeedResponse need = productionNeedService.findNeed(created.getId());
        assertNotNull(need.getSimulation());
        assertEquals(0, new BigDecimal("2").compareTo(need.getSimulation().getTotalPots()));
        assertEquals(1, need.getSimulation().getItems().size());

        ProductionSimulationRequest engineRequest = new ProductionSimulationRequest();
        engineRequest.setRecipeId(recipe.getId());
        engineRequest.setPlannedFinishedQuantity(new BigDecimal("2"));
        ProductionSimulationResponse engine = productionSimulationService.simulateFromInputs(engineRequest);

        var aggregatedLine = need.getSimulation().getItems().get(0);
        var engineLine = engine.getItems().get(0);
        assertEquals(0, engineLine.getRequiredQuantity().compareTo(aggregatedLine.getRequiredQuantity()));
        assertEquals(0, engineLine.getCurrentStock().compareTo(aggregatedLine.getCurrentStock()));
        assertEquals(0, engineLine.getMissingQuantity().compareTo(aggregatedLine.getMissingQuantity()));
        assertEquals(0, engineLine.getTotalCost().compareTo(aggregatedLine.getTotalCost()));
        assertEquals(0, engine.getEstimatedTotalCost().compareTo(need.getSimulation().getEstimatedTotalCost()));
        assertEquals(0, engine.getEstimatedCostPerPot().compareTo(need.getSimulation().getEstimatedCostPerPot()));

        // 2 pots need 20 g of flour; 15 g in stock -> 5 g short.
        assertEquals(1, need.getSimulation().getPurchaseItems().size());
        assertEquals(0, new BigDecimal("5.000").compareTo(
                need.getSimulation().getPurchaseItems().get(0).getQuantity()));
    }

    @Test
    void aggregatedSimulationDoesNotDoubleCountSharedIngredientStock() {
        Item flour = saveIngredient("Flour Shared", UnitType.G);
        stockRepository.save(new Stock(flour, new BigDecimal("15.000")));

        Item productA = saveFinishedItem("Product Shared A");
        upsertSellableStock(productA.getId());
        recipeRepository.save(Recipe.create(
                "Shared recipe A", productA, new BigDecimal("10"),
                List.of(new ItemQuantityData(flour, new BigDecimal("100.000")))));

        Item productB = saveFinishedItem("Product Shared B");
        upsertSellableStock(productB.getId());
        recipeRepository.save(Recipe.create(
                "Shared recipe B", productB, new BigDecimal("10"),
                List.of(new ItemQuantityData(flour, new BigDecimal("100.000")))));

        SalesOrderCreateRequest request = new SalesOrderCreateRequest();
        request.setSaleDate(LocalDate.of(2026, 8, 6));
        request.setCustomerName("Shared customer");
        request.setItems(List.of(orderItem(productA.getId(), "2"), orderItem(productB.getId(), "2")));
        SalesOrderResponse created = salesOrderService.create(request);
        salesOrderService.approve(created.getId());

        OrderProductionNeedResponse need = productionNeedService.findNeed(created.getId());

        assertEquals(0, new BigDecimal("4").compareTo(need.getTotalToProduce()));
        assertNotNull(need.getSimulation());
        assertEquals(1, need.getSimulation().getItems().size());
        var flourLine = need.getSimulation().getItems().get(0);
        // Combined gross need is 40 g against the same 15 g of stock: the
        // shortage is 25 g, NOT the 5 g + 5 g the per-recipe runs suggest.
        assertEquals(0, new BigDecimal("40.000").compareTo(flourLine.getRequiredQuantity()));
        assertEquals(0, new BigDecimal("25.000").compareTo(flourLine.getMissingQuantity()));
        assertEquals(1, need.getSimulation().getPurchaseItems().size());
        assertEquals(0, new BigDecimal("25.000").compareTo(
                need.getSimulation().getPurchaseItems().get(0).getQuantity()));
    }

    @Test
    void approveProductionRecordsAuthorAndTimeAndRejectsSecondApproval() {
        Item product = saveFinishedItem("Product Approval Record");
        upsertSellableStock(product.getId());

        SalesOrderResponse created = salesOrderService.create(orderRequest(product.getId(), "3"));
        salesOrderService.approve(created.getId());

        OrderProductionNeedResponse approved = productionNeedService.approveProduction(created.getId(), "victor");

        assertEquals(OrderProductionNeedResponse.ApprovalStatusEnum.APPROVED, approved.getApprovalStatus());
        assertEquals("victor", approved.getApprovedBy());
        assertNotNull(approved.getApprovedAt());

        assertThrows(IllegalStateException.class,
                () -> productionNeedService.approveProduction(created.getId(), "victor"));
    }

    @Test
    void approveProductionBeforeOrderApprovalIsRefused() {
        Item product = saveFinishedItem("Product Early Production Approval");
        upsertSellableStock(product.getId());

        SalesOrderResponse created = salesOrderService.create(orderRequest(product.getId(), "3"));

        assertThrows(IllegalStateException.class,
                () -> productionNeedService.approveProduction(created.getId(), "victor"));
    }

    @Test
    void generatePurchaseIsRefusedBeforeProductionApproval() {
        Item product = saveFinishedItem("Product Purchase Gate");
        upsertSellableStock(product.getId());

        SalesOrderResponse created = salesOrderService.create(orderRequest(product.getId(), "3"));
        salesOrderService.approve(created.getId());

        assertThrows(IllegalStateException.class,
                () -> productionNeedService.generatePurchase(created.getId(), "victor"));
    }

    @Test
    void generatedPurchaseContainsTheShortagesPricedAtTheCeilingEstimate() {
        Item flour = saveIngredient("Flour Draft", UnitType.G);
        // A real purchase gives flour its price reference: R$ 20.00 for
        // 10 g -> ceiling unit price R$ 2.00/g. It also stocks 10 g.
        seedPurchase(flour, new BigDecimal("10.000"), new BigDecimal("20.00"));
        setStock(flour, new BigDecimal("15.000"));

        Item product = saveFinishedItem("Product Draft");
        upsertSellableStock(product.getId());
        stockRepository.save(new Stock(product, new BigDecimal("3.000")));
        recipeRepository.save(Recipe.create(
                "Draft recipe", product, new BigDecimal("10"),
                List.of(new ItemQuantityData(flour, new BigDecimal("100.000")))));

        SalesOrderResponse created = salesOrderService.create(orderRequest(product.getId(), "5"));
        salesOrderService.approve(created.getId());
        productionNeedService.approveProduction(created.getId(), "leo");

        OrderProductionPurchaseDraftResponse result =
                productionNeedService.generatePurchase(created.getId(), "leo");

        assertEquals(OrderProductionNeedResponse.ApprovalStatusEnum.PURCHASE_GENERATED,
                result.getProductionNeed().getApprovalStatus());
        assertEquals("leo", result.getProductionNeed().getPurchaseGeneratedBy());
        assertNotNull(result.getProductionNeed().getPurchaseGeneratedAt());
        assertTrue(result.getExcludedItems().isEmpty());
        assertTrue(result.getUnpricedItems().isEmpty());

        assertNotNull(result.getDraft());
        assertEquals(PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE, result.getDraft().getPayerType());
        assertTrue(result.getDraft().getNote().contains("#" + created.getId()));
        assertEquals(1, result.getDraft().getItems().size());

        PurchaseItemRequest draftItem = result.getDraft().getItems().get(0);
        assertEquals(flour.getId(), draftItem.getItemId());
        assertEquals(0, new BigDecimal("5.000").compareTo(draftItem.getQuantity()));
        assertEquals(PurchaseItemRequest.UnitEnum.G, draftItem.getUnit());
        // 5 g short at the R$ 2.00/g ceiling estimate.
        assertEquals(0, new BigDecimal("10.00").compareTo(draftItem.getTotalValue()));
        // The glass pot never enters an automatic purchase.
        assertTrue(result.getDraft().getItems().stream()
                .noneMatch(item -> item.getItemId() == ProductionNeedPurchasePolicy.GLASS_POT_ITEM_ID));

        // The draft persisted nothing: flour stock is still the seeded 15 g.
        assertEquals(0, new BigDecimal("15.000").compareTo(
                stockRepository.findByItemId(flour.getId()).orElseThrow().getQuantity()));

        assertThrows(IllegalStateException.class,
                () -> productionNeedService.generatePurchase(created.getId(), "leo"));
    }

    @Test
    void generatePurchaseWithInputsFullyStockedProducesNoDraft() {
        Item flour = saveIngredient("Flour Covered", UnitType.G);
        stockRepository.save(new Stock(flour, new BigDecimal("1000.000")));

        Item product = saveFinishedItem("Product Covered Inputs");
        upsertSellableStock(product.getId());
        recipeRepository.save(Recipe.create(
                "Covered recipe", product, new BigDecimal("10"),
                List.of(new ItemQuantityData(flour, new BigDecimal("100.000")))));

        SalesOrderResponse created = salesOrderService.create(orderRequest(product.getId(), "2"));
        salesOrderService.approve(created.getId());
        productionNeedService.approveProduction(created.getId(), "thiago");

        OrderProductionPurchaseDraftResponse result =
                productionNeedService.generatePurchase(created.getId(), "thiago");

        assertNull(result.getDraft());
        assertTrue(result.getExcludedItems().isEmpty());
        assertTrue(result.getUnpricedItems().isEmpty());
        assertEquals(OrderProductionNeedResponse.ApprovalStatusEnum.PURCHASE_GENERATED,
                result.getProductionNeed().getApprovalStatus());
    }

    /**
     * The deal's full picture (Thiago, 2026-12-17): revenue, the cost of
     * the real-covered part, the production cost of the missing part, and
     * profit = revenue - total cost. Fixture: 5 pots at R$ 18.50 (PF) =
     * R$ 92.50 of revenue; 3 covered by the real stock (no priced lot for
     * the product, so its snapshot cost is 0 and flagged incomplete);
     * 2 to produce, each pot consuming 10 g of flour priced at the
     * R$ 2.00/g ceiling -> production cost of the missing part = R$ 40.00.
     */
    @Test
    void needEconomicsShowRevenueCoveredCostProductionCostProfitAndRoi() {
        Item flour = saveIngredient("Flour Economics", UnitType.G);
        seedPurchase(flour, new BigDecimal("10.000"), new BigDecimal("20.00"));
        setStock(flour, new BigDecimal("15.000"));

        Item product = saveFinishedItem("Product Economics");
        upsertSellableStock(product.getId());
        stockRepository.save(new Stock(product, new BigDecimal("3.000")));
        recipeRepository.save(Recipe.create(
                "Economics recipe", product, new BigDecimal("10"),
                List.of(new ItemQuantityData(flour, new BigDecimal("100.000")))));

        SalesOrderResponse created = salesOrderService.create(orderRequest(product.getId(), "5"));
        salesOrderService.approve(created.getId());

        OrderProductionNeedResponse need = productionNeedService.findNeed(created.getId());
        var economics = need.getEconomics();

        assertNotNull(economics);
        assertEquals(0, new BigDecimal("92.50").compareTo(economics.getRevenue()));
        assertEquals(0, new BigDecimal("0.00").compareTo(economics.getCoveredCost()));
        assertEquals(0, new BigDecimal("40.00").compareTo(economics.getMissingProductionCost()));
        assertEquals(0, new BigDecimal("40.00").compareTo(economics.getTotalCost()));
        assertEquals(0, new BigDecimal("52.50").compareTo(economics.getProfit()));
        assertEquals(0, new BigDecimal("131.25").compareTo(economics.getRoiPercentage()));
        assertEquals(Boolean.TRUE, economics.getCostIncomplete());
        // The required identity, on the response's own figures:
        assertEquals(0, economics.getRevenue()
                .subtract(economics.getTotalCost())
                .compareTo(economics.getProfit()));
        // And the production cost of the missing part IS the simulation total:
        assertEquals(0, need.getSimulation().getEstimatedTotalCost()
                .compareTo(economics.getMissingProductionCost()));
    }

    @Test
    void findNeedForUnknownOrderThrows() {
        assertThrows(NoSuchElementException.class, () -> productionNeedService.findNeed(999999L));
    }

    private Item saveFinishedItem(String name) {
        return itemRepository.save(new Item(
                name,
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));
    }

    private Item saveIngredient(String name, UnitType unit) {
        return itemRepository.save(new Item(
                name,
                ItemType.INGREDIENT,
                unit,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));
    }

    private void upsertSellableStock(Long itemId) {
        SellableStockUpsertRequest request = new SellableStockUpsertRequest();
        request.setInfinite(true);
        request.setActive(true);
        sellableStockService.upsert(itemId, request);
    }

    private void seedPurchase(Item item, BigDecimal quantity, BigDecimal totalValue) {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE);
        request.setPurchaseDate(LocalDate.of(2026, 8, 4));
        request.setSupplier("Need supplier");
        request.setNote("need seed");

        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(quantity);
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(totalValue);
        request.setItems(List.of(purchaseItem));

        purchaseService.create(request);
    }

    private void setStock(Item item, BigDecimal quantity) {
        Stock stock = stockRepository.findByItemId(item.getId()).orElseThrow();
        stock.adjust(quantity);
        stockRepository.save(stock);
    }

    private SalesOrderCreateRequest orderRequest(Long itemId, String quantity) {
        SalesOrderCreateRequest request = new SalesOrderCreateRequest();
        request.setSaleDate(LocalDate.of(2026, 8, 6));
        request.setCustomerName("Need customer");
        request.setItems(List.of(orderItem(itemId, quantity)));
        return request;
    }

    private SalesOrderItemRequest orderItem(Long itemId, String quantity) {
        SalesOrderItemRequest itemRequest = new SalesOrderItemRequest();
        itemRequest.setItemId(itemId);
        itemRequest.setQuantity(new BigDecimal(quantity));
        return itemRequest;
    }
}
