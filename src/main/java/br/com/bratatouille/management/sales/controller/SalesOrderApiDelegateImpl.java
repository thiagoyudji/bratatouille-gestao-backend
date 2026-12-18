package br.com.bratatouille.management.sales.controller;

import br.com.bratatouille.management.generated.api.SalesOrdersApiDelegate;
import br.com.bratatouille.management.generated.model.CustomerSalesOrderCreateRequest;
import br.com.bratatouille.management.generated.model.GuestSalesOrderCreateRequest;
import br.com.bratatouille.management.generated.model.CustomerSalesOrderResponse;
import br.com.bratatouille.management.generated.model.SalesOrderApprovalResponse;
import br.com.bratatouille.management.generated.model.SalesOrderCreateRequest;
import br.com.bratatouille.management.generated.model.SalesOrderResponse;
import br.com.bratatouille.management.sales.service.CustomerSalesOrderService;
import br.com.bratatouille.management.sales.service.SalesOrderService;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class SalesOrderApiDelegateImpl implements SalesOrdersApiDelegate {

    private final SalesOrderService salesOrderService;
    private final CustomerSalesOrderService customerSalesOrderService;

    public SalesOrderApiDelegateImpl(
            SalesOrderService salesOrderService,
            CustomerSalesOrderService customerSalesOrderService
    ) {
        this.salesOrderService = salesOrderService;
        this.customerSalesOrderService = customerSalesOrderService;
    }

    @Override
    public ResponseEntity<SalesOrderResponse> createSalesOrder(SalesOrderCreateRequest request) {
        return ResponseEntity.ok(salesOrderService.create(request));
    }

    @Override
    public ResponseEntity<List<SalesOrderResponse>> findAllSalesOrders() {
        return ResponseEntity.ok(salesOrderService.findAll());
    }

    @Override
    public ResponseEntity<SalesOrderApprovalResponse> approveSalesOrder(Long id) {
        return ResponseEntity.ok(salesOrderService.approve(id));
    }

    @Override
    public ResponseEntity<SalesOrderResponse> confirmSalesOrderPayment(Long id) {
        return ResponseEntity.ok(salesOrderService.confirmPayment(id));
    }

    @Override
    public ResponseEntity<SalesOrderResponse> findSalesOrderById(Long id) {
        return ResponseEntity.ok(salesOrderService.findById(id));
    }

    @Override
    public ResponseEntity<CustomerSalesOrderResponse> createMySalesOrder(CustomerSalesOrderCreateRequest request) {
        return ResponseEntity.ok(customerSalesOrderService.create(request));
    }

    @Override
    public ResponseEntity<CustomerSalesOrderResponse> createGuestSalesOrder(GuestSalesOrderCreateRequest request) {
        return ResponseEntity.ok(customerSalesOrderService.createGuest(request));
    }

    @Override
    public ResponseEntity<List<CustomerSalesOrderResponse>> findMySalesOrders() {
        return ResponseEntity.ok(customerSalesOrderService.findMine());
    }

    @Override
    public ResponseEntity<CustomerSalesOrderResponse> findMySalesOrderById(Long id) {
        return ResponseEntity.ok(customerSalesOrderService.findMineById(id));
    }
}