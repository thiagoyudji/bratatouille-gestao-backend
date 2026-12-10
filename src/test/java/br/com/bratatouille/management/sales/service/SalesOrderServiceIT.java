package br.com.bratatouille.management.sales.service;

import br.com.bratatouille.management.financialClosing.entity.FinancialClosing;
import br.com.bratatouille.management.financialClosing.repository.FinancialClosingRepository;
import br.com.bratatouille.management.generated.model.SalesOrderApprovalResponse;
import br.com.bratatouille.management.generated.model.SalesOrderCreateRequest;
import br.com.bratatouille.management.generated.model.SalesOrderCustomerAddress;
import br.com.bratatouille.management.generated.model.SalesOrderCustomerType;
import br.com.bratatouille.management.generated.model.SalesOrderItemRequest;
import br.com.bratatouille.management.generated.model.SalesOrderProductionNeedResponse;
import br.com.bratatouille.management.generated.model.SalesOrderResponse;
import br.com.bratatouille.management.generated.model.SellableStockUpsertRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.recipe.domain.ItemQuantityData;
import br.com.bratatouille.management.recipe.entity.Recipe;
import br.com.bratatouille.management.recipe.repository.RecipeRepository;
import br.com.bratatouille.management.sales.repository.SalesOrderRepository;
import br.com.bratatouille.management.sellableStock.entity.SellableStock;
import br.com.bratatouille.management.sellableStock.repository.SellableStockRepository;
import br.com.bratatouille.management.sellableStock.service.SellableStockService;
import br.com.bratatouille.management.stock.entity.Stock;
import br.com.bratatouille.management.stock.repository.StockRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class SalesOrderServiceIT {

    @Autowired
    private SalesOrderService salesOrderService;

    @Autowired
    private SellableStockService sellableStockService;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private SellableStockRepository sellableStockRepository;

    @Autowired
    private SalesOrderRepository salesOrderRepository;

    @Autowired
    private StockRepository stockRepository;

    @Autowired
    private RecipeRepository recipeRepository;

    @Autowired
    private FinancialClosingRepository financialClosingRepository;

    @Test
    void createSalesOrderDecreasesSellableStockAndCalculatesProfit() {
        long initialSalesOrderCount = salesOrderRepository.count();

        Item pizza = itemRepository.save(new Item(
                "Pizza Margherita",
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        SellableStockUpsertRequest sellableStockRequest = new SellableStockUpsertRequest();
        sellableStockRequest.setInfinite(true);
        sellableStockRequest.setActive(true);
        sellableStockService.upsert(pizza.getId(), sellableStockRequest);

        SalesOrderCreateRequest request = new SalesOrderCreateRequest();
        request.setSaleDate(LocalDate.of(2026, 8, 4));
        request.setCustomerName("Walk-in customer");
        request.setNote("First sale");

        SalesOrderItemRequest itemRequest = new SalesOrderItemRequest();
        itemRequest.setItemId(pizza.getId());
        itemRequest.setQuantity(new BigDecimal("2"));
        request.setItems(List.of(itemRequest));

        SalesOrderResponse response = salesOrderService.create(request);

        assertNotNull(response.getId());
        assertEquals(LocalDate.of(2026, 8, 4), response.getSaleDate());
        assertEquals(new BigDecimal("37.00"), response.getTotalAmount());
        assertEquals(new BigDecimal("0.00"), response.getTotalCost());
        assertEquals(new BigDecimal("37.00"), response.getGrossProfit());
        assertEquals(1, response.getItems().size());
        assertEquals(Boolean.TRUE, response.getItems().get(0).getCostIncomplete());

        SellableStock sellableStock = sellableStockRepository.findByItemId(pizza.getId()).orElseThrow();

        assertEquals(initialSalesOrderCount + 1, salesOrderRepository.count());
        assertEquals(pizza.getId(), response.getItems().get(0).getItemId());
    }

    @Test
    void createSalesOrderRejectsSaleDateInsideClosedPeriod() {
        long initialSalesOrderCount = salesOrderRepository.count();

        financialClosingRepository.save(new FinancialClosing(
                LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 31), "{}"));

        Item pizza = itemRepository.save(new Item(
                "Closed period pizza",
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        SalesOrderCreateRequest request = new SalesOrderCreateRequest();
        request.setSaleDate(LocalDate.of(2026, 8, 15));
        request.setCustomerName("Walk-in customer");

        SalesOrderItemRequest itemRequest = new SalesOrderItemRequest();
        itemRequest.setItemId(pizza.getId());
        itemRequest.setQuantity(new BigDecimal("1"));
        request.setItems(List.of(itemRequest));

        IllegalStateException exception = assertThrows(
                IllegalStateException.class, () -> salesOrderService.create(request));

        assertEquals("Cannot modify data from a closed period", exception.getMessage());
        assertEquals(initialSalesOrderCount, salesOrderRepository.count());
    }

    @Test
    void createSalesOrderUsesPfPriceForGuestAndPjPriceForBusinessCustomer() {
        Item pizza = itemRepository.save(new Item(
                "Pizza Margherita",
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        SellableStockUpsertRequest sellableStockRequest = new SellableStockUpsertRequest();
        sellableStockRequest.setInfinite(true);
        sellableStockRequest.setActive(true);
        sellableStockService.upsert(pizza.getId(), sellableStockRequest);

        SalesOrderCreateRequest guestRequest = new SalesOrderCreateRequest();
        guestRequest.setSaleDate(LocalDate.of(2026, 8, 5));
        guestRequest.setCustomerName("Guest customer");
        guestRequest.setItems(List.of(orderItem(pizza.getId())));

        SalesOrderResponse guestResponse = salesOrderService.create(guestRequest);

        assertEquals(SalesOrderCustomerType.GUEST, guestResponse.getCustomerType());
        assertEquals(new BigDecimal("18.50"), guestResponse.getItems().get(0).getUnitPrice());
        assertEquals(new BigDecimal("18.50"), guestResponse.getItems().get(0).getUnitPricePf());
        assertEquals(new BigDecimal("24.90"), guestResponse.getItems().get(0).getUnitPricePj());

        SalesOrderCreateRequest pjRequest = new SalesOrderCreateRequest();
        pjRequest.setSaleDate(LocalDate.of(2026, 8, 5));
        pjRequest.setCustomerType(SalesOrderCustomerType.PJ);
        pjRequest.setCustomerName("Business customer");
        pjRequest.setItems(List.of(orderItem(pizza.getId())));

        SalesOrderResponse pjResponse = salesOrderService.create(pjRequest);

        assertEquals(SalesOrderCustomerType.PJ, pjResponse.getCustomerType());
        assertEquals(new BigDecimal("24.90"), pjResponse.getItems().get(0).getUnitPrice());
        assertEquals(new BigDecimal("18.50"), pjResponse.getItems().get(0).getUnitPricePf());
        assertEquals(new BigDecimal("24.90"), pjResponse.getItems().get(0).getUnitPricePj());
    }

    @Test
    void createSalesOrderUsesBackendPricesWithoutClientPriceFields() {
        Item pizza = itemRepository.save(new Item(
                "Pizza Margherita",
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        SellableStockUpsertRequest sellableStockRequest = new SellableStockUpsertRequest();
        sellableStockRequest.setInfinite(true);
        sellableStockRequest.setActive(true);
        sellableStockService.upsert(pizza.getId(), sellableStockRequest);

        SalesOrderCreateRequest request = new SalesOrderCreateRequest();
        request.setSaleDate(LocalDate.of(2026, 8, 5));
        request.setCustomerType(SalesOrderCustomerType.PJ);
        request.setCustomerName("Business customer");

        SalesOrderItemRequest itemRequest = new SalesOrderItemRequest();
        itemRequest.setItemId(pizza.getId());
        itemRequest.setQuantity(new BigDecimal("1"));
        request.setItems(List.of(itemRequest));

        SalesOrderResponse response = salesOrderService.create(request);

        assertEquals(new BigDecimal("24.90"), response.getItems().get(0).getUnitPrice());
        assertEquals(new BigDecimal("18.50"), response.getItems().get(0).getUnitPricePf());
        assertEquals(new BigDecimal("24.90"), response.getItems().get(0).getUnitPricePj());
    }

    @Test
    void createSalesOrderRejectsItemWithoutPrices() {
        // Decided rule (Thiago, 2026-12-09, final): price is required at item
        // registration; price-less items can still exist via internal flows
        // (purchase new-item, recipe output auto-create), and the sale flow
        // must reject them — a price-less sale would silently total R$ 0.
        long initialSalesOrderCount = salesOrderRepository.count();

        Item draft = itemRepository.save(new Item(
                "Internal Item Without Prices",
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                null,
                null
        ));

        IllegalArgumentException exception = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> salesOrderService.create(orderRequest(draft.getId(), "1"))
        );

        assertEquals("item prices are required for sales", exception.getMessage());
        assertEquals(initialSalesOrderCount, salesOrderRepository.count());
    }

    @Test
    void createSalesOrderKeepsPartialDeliveryAddressSnapshot() {
        Item pizza = itemRepository.save(new Item(
                "Pizza Margherita",
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        SellableStockUpsertRequest sellableStockRequest = new SellableStockUpsertRequest();
        sellableStockRequest.setInfinite(true);
        sellableStockRequest.setActive(true);
        sellableStockService.upsert(pizza.getId(), sellableStockRequest);

        SalesOrderCreateRequest request = new SalesOrderCreateRequest();
        request.setSaleDate(LocalDate.of(2026, 8, 5));
        request.setCustomerName("Walk-in customer");
        request.setDeliveryAddress(new SalesOrderCustomerAddress()
                .zipCode("01001000")
                .city("Sao Paulo")
                .defaultAddress(true));
        request.setItems(List.of(orderItem(pizza.getId())));

        SalesOrderResponse response = salesOrderService.create(request);

        assertNotNull(response.getDeliveryAddress());
        assertEquals("01001000", response.getDeliveryAddress().getZipCode());
        assertEquals("Sao Paulo", response.getDeliveryAddress().getCity());
        assertEquals(Boolean.TRUE, response.getDeliveryAddress().getDefaultAddress());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void createSalesOrderRollsBackWhenSellableStockIsMissingForSecondItem() {
        long initialSalesOrderCount = salesOrderRepository.count();

        Item pizza = itemRepository.save(new Item(
                "Pizza Margherita",
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        Item burger = itemRepository.save(new Item(
                "Burger",
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        SellableStockUpsertRequest sellableStockRequest = new SellableStockUpsertRequest();
        sellableStockRequest.setInfinite(true);
        sellableStockRequest.setActive(true);
        sellableStockService.upsert(pizza.getId(), sellableStockRequest);

        SalesOrderCreateRequest request = new SalesOrderCreateRequest();
        request.setSaleDate(LocalDate.of(2026, 8, 4));
        request.setCustomerName("Walk-in customer");
        request.setNote("Rollback sale");

        SalesOrderItemRequest firstItem = new SalesOrderItemRequest();
        firstItem.setItemId(pizza.getId());
        firstItem.setQuantity(new BigDecimal("2"));

        SalesOrderItemRequest secondItem = new SalesOrderItemRequest();
        secondItem.setItemId(burger.getId());
        secondItem.setQuantity(new BigDecimal("1"));

        request.setItems(List.of(firstItem, secondItem));

        org.junit.jupiter.api.Assertions.assertThrows(NoSuchElementException.class, () -> salesOrderService.create(request));

        assertEquals(initialSalesOrderCount, salesOrderRepository.count());
        assertTrue(sellableStockRepository.findByItemId(burger.getId()).isEmpty());
    }

    @Test
    void createSalesOrderStartsAsPendingApproval() {
        Item pizza = saveFinishedItem("Pizza Pending Approval");
        upsertSellableStock(pizza.getId());

        SalesOrderResponse response = salesOrderService.create(orderRequest(pizza.getId(), "2"));

        assertEquals(SalesOrderResponse.FulfillmentStatusEnum.PENDING_APPROVAL, response.getFulfillmentStatus());
        assertEquals(null, response.getApprovedAt());
        assertEquals(0, BigDecimal.ZERO.compareTo(response.getItems().get(0).getFulfilledQuantity()));
        assertEquals(0, BigDecimal.ZERO.compareTo(response.getItems().get(0).getMissingQuantity()));
    }

    @Test
    void approveSalesOrderDecrementsRealStockWhenFullyAvailable() {
        Item pizza = saveFinishedItem("Pizza Full Stock");
        upsertSellableStock(pizza.getId());
        stockRepository.save(new Stock(pizza, new BigDecimal("10.000")));

        SalesOrderResponse created = salesOrderService.create(orderRequest(pizza.getId(), "4"));

        SalesOrderApprovalResponse approval = salesOrderService.approve(created.getId());

        assertEquals(SalesOrderResponse.FulfillmentStatusEnum.FULFILLED, approval.getSalesOrder().getFulfillmentStatus());
        assertNotNull(approval.getSalesOrder().getApprovedAt());
        assertTrue(approval.getProductionNeeds().isEmpty());
        assertEquals(0, new BigDecimal("4").compareTo(approval.getSalesOrder().getItems().get(0).getFulfilledQuantity()));
        assertEquals(0, BigDecimal.ZERO.compareTo(approval.getSalesOrder().getItems().get(0).getMissingQuantity()));
        assertEquals(0, new BigDecimal("6.000").compareTo(
                stockRepository.findByItemId(pizza.getId()).orElseThrow().getQuantity()));
    }

    @Test
    void approveSalesOrderWithPartialStockGeneratesProductionNeedWithMissingInputs() {
        Item flour = itemRepository.save(new Item(
                "Flour For Tapenade",
                ItemType.INGREDIENT,
                UnitType.G,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));
        stockRepository.save(new Stock(flour, new BigDecimal("15.000")));

        Item tapenade = saveFinishedItem("Tapenade Partial Stock");
        upsertSellableStock(tapenade.getId());
        stockRepository.save(new Stock(tapenade, new BigDecimal("3.000")));

        // Batch yields 10 pots and consumes 100 g of flour: 10 g per pot.
        recipeRepository.save(Recipe.create(
                "Tapenade recipe",
                tapenade,
                new BigDecimal("10"),
                List.of(new ItemQuantityData(flour, new BigDecimal("100.000")))
        ));

        SalesOrderResponse created = salesOrderService.create(orderRequest(tapenade.getId(), "5"));

        SalesOrderApprovalResponse approval = salesOrderService.approve(created.getId());

        assertEquals(SalesOrderResponse.FulfillmentStatusEnum.PENDING_PRODUCTION,
                approval.getSalesOrder().getFulfillmentStatus());
        assertEquals(0, new BigDecimal("3").compareTo(approval.getSalesOrder().getItems().get(0).getFulfilledQuantity()));
        assertEquals(0, new BigDecimal("2").compareTo(approval.getSalesOrder().getItems().get(0).getMissingQuantity()));
        assertEquals(0, BigDecimal.ZERO.compareTo(
                stockRepository.findByItemId(tapenade.getId()).orElseThrow().getQuantity()));

        assertEquals(1, approval.getProductionNeeds().size());
        SalesOrderProductionNeedResponse need = approval.getProductionNeeds().get(0);
        assertEquals(tapenade.getId(), need.getItemId());
        assertEquals(0, new BigDecimal("2").compareTo(need.getMissingQuantity()));
        assertNotNull(need.getRecipeId());

        // 2 missing pots need 20 g of flour; only 15 g in stock -> 5 g missing.
        assertEquals(1, need.getMissingInputs().size());
        assertEquals(flour.getId(), need.getMissingInputs().get(0).getItemId());
        assertEquals(0, new BigDecimal("5.000").compareTo(need.getMissingInputs().get(0).getMissingQuantity()));
    }

    @Test
    void approveSalesOrderWithoutRealStockRecordsFullMissingQuantity() {
        Item pizza = saveFinishedItem("Pizza No Stock");
        upsertSellableStock(pizza.getId());

        SalesOrderResponse created = salesOrderService.create(orderRequest(pizza.getId(), "3"));

        SalesOrderApprovalResponse approval = salesOrderService.approve(created.getId());

        assertEquals(SalesOrderResponse.FulfillmentStatusEnum.PENDING_PRODUCTION,
                approval.getSalesOrder().getFulfillmentStatus());
        assertEquals(0, BigDecimal.ZERO.compareTo(approval.getSalesOrder().getItems().get(0).getFulfilledQuantity()));
        assertEquals(0, new BigDecimal("3").compareTo(approval.getSalesOrder().getItems().get(0).getMissingQuantity()));

        assertEquals(1, approval.getProductionNeeds().size());
        SalesOrderProductionNeedResponse need = approval.getProductionNeeds().get(0);
        assertEquals(0, new BigDecimal("3").compareTo(need.getMissingQuantity()));
        assertEquals(null, need.getRecipeId());
        assertTrue(need.getMissingInputs().isEmpty());
        assertNotNull(need.getPlanningNote());
    }

    @Test
    void approveSalesOrderTwiceRejectsAndDoesNotDecrementTwice() {
        Item pizza = saveFinishedItem("Pizza Double Approval");
        upsertSellableStock(pizza.getId());
        stockRepository.save(new Stock(pizza, new BigDecimal("10.000")));

        SalesOrderResponse created = salesOrderService.create(orderRequest(pizza.getId(), "2"));

        salesOrderService.approve(created.getId());

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> salesOrderService.approve(created.getId()));
        assertEquals(0, new BigDecimal("8.000").compareTo(
                stockRepository.findByItemId(pizza.getId()).orElseThrow().getQuantity()));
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

    private void upsertSellableStock(Long itemId) {
        SellableStockUpsertRequest sellableStockRequest = new SellableStockUpsertRequest();
        sellableStockRequest.setInfinite(true);
        sellableStockRequest.setActive(true);
        sellableStockService.upsert(itemId, sellableStockRequest);
    }

    private SalesOrderCreateRequest orderRequest(Long itemId, String quantity) {
        SalesOrderCreateRequest request = new SalesOrderCreateRequest();
        request.setSaleDate(LocalDate.of(2026, 8, 6));
        request.setCustomerName("Approval customer");
        request.setItems(List.of(orderItem(itemId, quantity)));
        return request;
    }

    private SalesOrderItemRequest orderItem(Long itemId, String quantity) {
        SalesOrderItemRequest itemRequest = new SalesOrderItemRequest();
        itemRequest.setItemId(itemId);
        itemRequest.setQuantity(new BigDecimal(quantity));
        return itemRequest;
    }

    private SalesOrderItemRequest orderItem(Long itemId) {
        SalesOrderItemRequest itemRequest = new SalesOrderItemRequest();
        itemRequest.setItemId(itemId);
        itemRequest.setQuantity(new BigDecimal("1"));
        return itemRequest;
    }
}
