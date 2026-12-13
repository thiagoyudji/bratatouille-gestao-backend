package br.com.bratatouille.management.sales.service;

import br.com.bratatouille.management.generated.model.SalesOrderCreateRequest;
import br.com.bratatouille.management.generated.model.SalesOrderItemRequest;
import br.com.bratatouille.management.generated.model.SalesOrderResponse;
import br.com.bratatouille.management.generated.model.SalesSummaryResponse;
import br.com.bratatouille.management.generated.model.SellableStockUpsertRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.sales.entity.SalesOrder;
import br.com.bratatouille.management.sales.entity.SalesPaymentStatus;
import br.com.bratatouille.management.sales.repository.SalesOrderRepository;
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
import java.time.LocalDateTime;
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
class SalesOrderConfirmPaymentIT {

    private static final LocalDate SALE_DATE = LocalDate.of(2026, 9, 15);
    private static final LocalDate PERIOD_START = LocalDate.of(2026, 9, 1);
    private static final LocalDate PERIOD_END = LocalDate.of(2026, 9, 30);

    @Autowired
    private SalesOrderService salesOrderService;

    @Autowired
    private SalesReportService salesReportService;

    @Autowired
    private SellableStockService sellableStockService;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private SalesOrderRepository salesOrderRepository;

    @Autowired
    private StockRepository stockRepository;

    @Test
    void confirmPaymentMarksPendingSaleAsApprovedAndSalesReportCountsIt() {
        Item pizza = saveFinishedItem("Pizza Manual Payment");
        upsertSellableStock(pizza.getId());

        SalesOrderResponse created = salesOrderService.create(orderRequest(pizza.getId(), "2"));
        assertEquals(SalesOrderResponse.PaymentStatusEnum.PENDING, created.getPaymentStatus());
        assertNull(created.getPaidAt());

        SalesSummaryResponse before = salesReportService.getSummary(PERIOD_START, PERIOD_END);
        assertEquals(0L, before.getTotalOrders());
        assertEquals(0, BigDecimal.ZERO.compareTo(before.getTotalAmount()));

        SalesOrderResponse confirmed = salesOrderService.confirmPayment(created.getId());

        assertEquals(SalesOrderResponse.PaymentStatusEnum.APPROVED, confirmed.getPaymentStatus());
        assertNotNull(confirmed.getPaidAt());
        assertEquals("MANUAL", confirmed.getPaymentProvider());
        assertEquals("PAID", confirmed.getPaymentProviderStatus());

        SalesOrder persisted = salesOrderRepository.findById(created.getId()).orElseThrow();
        assertEquals(SalesPaymentStatus.APPROVED, persisted.getPaymentStatus());
        assertNotNull(persisted.getPaidAt());

        SalesSummaryResponse after = salesReportService.getSummary(PERIOD_START, PERIOD_END);
        assertEquals(1L, after.getTotalOrders());
        assertEquals(0, new BigDecimal("37.00").compareTo(after.getTotalAmount()));
        assertEquals(0, new BigDecimal("37.00").compareTo(after.getGrossProfit()));
    }

    @Test
    void confirmPaymentTwiceRejectsWithClearErrorAndCountsOnce() {
        Item pizza = saveFinishedItem("Pizza Double Manual Payment");
        upsertSellableStock(pizza.getId());

        SalesOrderResponse created = salesOrderService.create(orderRequest(pizza.getId(), "1"));

        salesOrderService.confirmPayment(created.getId());

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> salesOrderService.confirmPayment(created.getId()));
        assertEquals("Sales order payment already approved", exception.getMessage());

        SalesSummaryResponse summary = salesReportService.getSummary(PERIOD_START, PERIOD_END);
        assertEquals(1L, summary.getTotalOrders());
    }

    @Test
    void confirmPaymentOnProviderApprovedSaleRejects() {
        Item pizza = saveFinishedItem("Pizza Provider Approved");
        upsertSellableStock(pizza.getId());

        SalesOrderResponse created = salesOrderService.create(orderRequest(pizza.getId(), "1"));

        // Simulates the state the InfinitePay webhook leaves behind.
        SalesOrder salesOrder = salesOrderRepository.findById(created.getId()).orElseThrow();
        salesOrder.updatePayment(
                SalesPaymentStatus.APPROVED,
                "INFINITEPAY",
                "TXN-PROVIDER-1",
                "PAID",
                "https://receipt.test/provider-1",
                null,
                "invoice-provider-1",
                LocalDateTime.now()
        );
        salesOrderRepository.save(salesOrder);

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> salesOrderService.confirmPayment(created.getId()));
        assertEquals("Sales order payment already approved", exception.getMessage());

        SalesOrder persisted = salesOrderRepository.findById(created.getId()).orElseThrow();
        assertEquals("INFINITEPAY", persisted.getPaymentProvider());
        assertEquals("TXN-PROVIDER-1", persisted.getPaymentProviderTransactionId());
    }

    @Test
    void confirmPaymentOnCanceledSaleRejects() {
        Item pizza = saveFinishedItem("Pizza Canceled Payment");
        upsertSellableStock(pizza.getId());

        SalesOrderResponse created = salesOrderService.create(orderRequest(pizza.getId(), "1"));

        SalesOrder salesOrder = salesOrderRepository.findById(created.getId()).orElseThrow();
        salesOrder.updatePayment(
                SalesPaymentStatus.CANCELED,
                "INFINITEPAY",
                "TXN-CANCELED-1",
                "CANCELED",
                null,
                null,
                null,
                null
        );
        salesOrderRepository.save(salesOrder);

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> salesOrderService.confirmPayment(created.getId()));
        assertEquals("Sales order payment is already finalized", exception.getMessage());

        SalesSummaryResponse summary = salesReportService.getSummary(PERIOD_START, PERIOD_END);
        assertEquals(0L, summary.getTotalOrders());
    }

    @Test
    void confirmPaymentDoesNotChangeRealStockOrFulfillment() {
        Item pizza = saveFinishedItem("Pizza Payment Only");
        upsertSellableStock(pizza.getId());
        stockRepository.save(new Stock(pizza, new BigDecimal("10.000")));

        SalesOrderResponse created = salesOrderService.create(orderRequest(pizza.getId(), "4"));

        SalesOrderResponse confirmed = salesOrderService.confirmPayment(created.getId());

        assertEquals(SalesOrderResponse.PaymentStatusEnum.APPROVED, confirmed.getPaymentStatus());
        assertEquals(SalesOrderResponse.FulfillmentStatusEnum.PENDING_APPROVAL, confirmed.getFulfillmentStatus());
        assertNull(confirmed.getApprovedAt());
        assertEquals(0, BigDecimal.ZERO.compareTo(confirmed.getItems().get(0).getFulfilledQuantity()));
        assertEquals(0, BigDecimal.ZERO.compareTo(confirmed.getItems().get(0).getMissingQuantity()));
        assertEquals(0, new BigDecimal("10.000").compareTo(
                stockRepository.findByItemId(pizza.getId()).orElseThrow().getQuantity()));
    }

    @Test
    void confirmPaymentForMissingOrderThrowsNotFound() {
        assertThrows(NoSuchElementException.class,
                () -> salesOrderService.confirmPayment(Long.MAX_VALUE));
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
        request.setSaleDate(SALE_DATE);
        request.setCustomerName("Manual payment customer");

        SalesOrderItemRequest itemRequest = new SalesOrderItemRequest();
        itemRequest.setItemId(itemId);
        itemRequest.setQuantity(new BigDecimal(quantity));
        request.setItems(List.of(itemRequest));
        return request;
    }

    @Test
    void confirmedSaleKeepsProviderFieldsEmptyExceptManualMarker() {
        Item pizza = saveFinishedItem("Pizza Manual Marker");
        upsertSellableStock(pizza.getId());

        SalesOrderResponse created = salesOrderService.create(orderRequest(pizza.getId(), "1"));
        SalesOrderResponse confirmed = salesOrderService.confirmPayment(created.getId());

        assertTrue(confirmed.getPaymentProviderTransactionId() == null
                || confirmed.getPaymentProviderTransactionId().isBlank());
        assertNull(confirmed.getPaymentReceiptUrl());
        assertNull(confirmed.getPaymentInvoiceSlug());
    }
}
