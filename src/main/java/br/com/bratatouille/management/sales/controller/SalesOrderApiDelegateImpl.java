package br.com.bratatouille.management.sales.controller;

import br.com.bratatouille.management.generated.api.SalesOrdersApiDelegate;
import br.com.bratatouille.management.generated.model.OrderProductionNeedResponse;
import br.com.bratatouille.management.generated.model.OrderProductionPurchaseDraftResponse;
import br.com.bratatouille.management.generated.model.SalesOrderApprovalResponse;
import br.com.bratatouille.management.generated.model.SalesOrderCreateRequest;
import br.com.bratatouille.management.generated.model.SalesOrderResponse;
import br.com.bratatouille.management.productionNeed.service.OrderProductionNeedService;
import br.com.bratatouille.management.sales.service.SalesOrderService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class SalesOrderApiDelegateImpl implements SalesOrdersApiDelegate {

    private final SalesOrderService salesOrderService;
    private final OrderProductionNeedService productionNeedService;

    public SalesOrderApiDelegateImpl(
            SalesOrderService salesOrderService,
            OrderProductionNeedService productionNeedService
    ) {
        this.salesOrderService = salesOrderService;
        this.productionNeedService = productionNeedService;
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
    public ResponseEntity<OrderProductionNeedResponse> getOrderProductionNeed(Long id) {
        return ResponseEntity.ok(productionNeedService.findNeed(id));
    }

    @Override
    public ResponseEntity<OrderProductionNeedResponse> approveOrderProduction(Long id) {
        return ResponseEntity.ok(productionNeedService.approveProduction(id, currentUsername()));
    }

    @Override
    public ResponseEntity<OrderProductionPurchaseDraftResponse> generateOrderProductionPurchase(Long id) {
        return ResponseEntity.ok(productionNeedService.generatePurchase(id, currentUsername()));
    }

    private String currentUsername() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null ? authentication.getName() : "sistema";
    }
}
