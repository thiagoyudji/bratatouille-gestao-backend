package br.com.bratatouille.management.companyAccount.service;

import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovement;
import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovementDirection;
import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovementOrigin;
import br.com.bratatouille.management.companyAccount.repository.CompanyAccountMovementRepository;
import br.com.bratatouille.management.generated.model.InfinitePayWebhookRequest;
import br.com.bratatouille.management.generated.model.SalesOrderCreateRequest;
import br.com.bratatouille.management.generated.model.SalesOrderCustomerType;
import br.com.bratatouille.management.generated.model.SalesOrderItemRequest;
import br.com.bratatouille.management.generated.model.SalesOrderResponse;
import br.com.bratatouille.management.generated.model.SellableStockUpsertRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.payment.gateway.InfinitePayPaymentVerificationGateway;
import br.com.bratatouille.management.payment.gateway.InfinitePayPaymentVerificationGateway.InfinitePayPaymentVerification;
import br.com.bratatouille.management.payment.service.InfinitePayWebhookService;
import br.com.bratatouille.management.sales.service.SalesOrderService;
import br.com.bratatouille.management.sellableStock.service.SellableStockService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Conta da Empresa hook on sales: only a CONFIRMED payment enters the
 * account (cash basis). An unpaid order posts nothing, and a replayed
 * confirmation webhook never posts twice.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class CompanyAccountSaleHookIT {

    @Autowired
    private SalesOrderService salesOrderService;

    @Autowired
    private InfinitePayWebhookService infinitePayWebhookService;

    @Autowired
    private SellableStockService sellableStockService;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private CompanyAccountMovementRepository movementRepository;

    @MockBean
    private InfinitePayPaymentVerificationGateway paymentVerificationGateway;

    @Test
    void confirmedSalePaymentCreditsTheAccountOnce() {
        SalesOrderResponse order = createOrder();

        // Unpaid: nothing in the account.
        assertTrue(movementRepository.findStatement(null, null).isEmpty());

        mockVerifiedPayment();
        infinitePayWebhookService.handle(webhook(order.getId()));

        List<CompanyAccountMovement> movements = movementRepository.findStatement(null, null);
        assertEquals(1, movements.size());
        CompanyAccountMovement movement = movements.get(0);
        assertEquals(CompanyAccountMovementOrigin.SALE_RECEIVED, movement.getOrigin());
        assertEquals(CompanyAccountMovementDirection.ENTRY, movement.getDirection());
        assertEquals(0, movement.getAmount().compareTo(new BigDecimal("18.50")));
        assertEquals(0, movement.getBalanceAfter().compareTo(new BigDecimal("18.50")));
        assertEquals(order.getId(), movement.getReferenceId());
        assertEquals("SALES_ORDER", movement.getReferenceType());
        // The movement is dated on the payment date (today), not the sale date.
        assertEquals(LocalDate.now(), movement.getMovementDate());

        // A replayed webhook is idempotent: no second movement.
        infinitePayWebhookService.handle(webhook(order.getId()));
        assertEquals(1, movementRepository.findStatement(null, null).size());
    }

    @Test
    void manualPaymentConfirmationCreditsTheAccountOnce() {
        SalesOrderResponse order = createOrder();

        // Unpaid: nothing in the account.
        assertTrue(movementRepository.findStatement(null, null).isEmpty());

        salesOrderService.confirmPayment(order.getId());

        List<CompanyAccountMovement> movements = movementRepository.findStatement(null, null);
        assertEquals(1, movements.size());
        CompanyAccountMovement movement = movements.get(0);
        assertEquals(CompanyAccountMovementOrigin.SALE_RECEIVED, movement.getOrigin());
        assertEquals(CompanyAccountMovementDirection.ENTRY, movement.getDirection());
        assertEquals(0, movement.getAmount().compareTo(new BigDecimal("18.50")));
        assertEquals(0, movement.getBalanceAfter().compareTo(new BigDecimal("18.50")));
        assertEquals(order.getId(), movement.getReferenceId());
        assertEquals("SALES_ORDER", movement.getReferenceType());
        // The movement is dated on the payment date (today), not the sale date.
        assertEquals(LocalDate.now(), movement.getMovementDate());

        // A second confirmation is rejected by the domain before the hook
        // runs, so it never posts a second movement.
        assertThrows(IllegalStateException.class, () -> salesOrderService.confirmPayment(order.getId()));
        assertEquals(1, movementRepository.findStatement(null, null).size());
    }

    private SalesOrderResponse createOrder() {
        Item item = itemRepository.save(new Item(
                "Company Account Pizza",
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")));

        SellableStockUpsertRequest stock = new SellableStockUpsertRequest();
        stock.setInfinite(true);
        stock.setActive(true);
        sellableStockService.upsert(item.getId(), stock);

        SalesOrderCreateRequest request = new SalesOrderCreateRequest();
        request.setSaleDate(LocalDate.of(2026, 8, 5));
        request.setCustomerType(SalesOrderCustomerType.PF);
        request.setCustomerName("Account customer");

        SalesOrderItemRequest itemRequest = new SalesOrderItemRequest();
        itemRequest.setItemId(item.getId());
        itemRequest.setQuantity(new BigDecimal("1"));
        request.setItems(List.of(itemRequest));

        return salesOrderService.create(request);
    }

    private InfinitePayWebhookRequest webhook(Long orderId) {
        InfinitePayWebhookRequest request = new InfinitePayWebhookRequest();
        request.setOrderNsu(String.valueOf(orderId));
        request.setTransactionNsu("TXN-ACC-" + orderId);
        request.setInvoiceSlug("invoice-" + orderId);
        request.setAmount(1850L);
        request.setPaidAmount(1850L);
        request.setReceiptUrl("https://receipt.test/" + orderId);
        return request;
    }

    private void mockVerifiedPayment() {
        when(paymentVerificationGateway.verify(anyString(), anyString(), anyString()))
                .thenReturn(new InfinitePayPaymentVerification(true, 1850, 1850, "pix"));
    }
}
