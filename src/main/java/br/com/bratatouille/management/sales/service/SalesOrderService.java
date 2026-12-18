package br.com.bratatouille.management.sales.service;

import br.com.bratatouille.management.generated.model.ProductionSimulationItemResponse;
import br.com.bratatouille.management.generated.model.ProductionSimulationRequest;
import br.com.bratatouille.management.generated.model.ProductionSimulationResponse;
import br.com.bratatouille.management.generated.model.SalesOrderApprovalResponse;
import br.com.bratatouille.management.generated.model.SalesOrderCreateRequest;
import br.com.bratatouille.management.generated.model.SalesOrderProductionNeedResponse;
import br.com.bratatouille.management.generated.model.SalesOrderItemRequest;
import br.com.bratatouille.management.generated.model.SalesOrderResponse;
import br.com.bratatouille.management.customer.entity.CustomerProfile;
import br.com.bratatouille.management.financialClosing.service.FinancialClosingValidationService;
import br.com.bratatouille.management.companyAccount.service.CompanyAccountService;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.sales.domain.SalesOrderItemData;
import br.com.bratatouille.management.cost.service.CostService;
import br.com.bratatouille.management.sales.entity.SalesOrder;
import br.com.bratatouille.management.productionSimulation.service.ProductionSimulationService;
import br.com.bratatouille.management.recipe.entity.Recipe;
import br.com.bratatouille.management.recipe.repository.RecipeRepository;
import br.com.bratatouille.management.sales.entity.SalesCustomerType;
import br.com.bratatouille.management.sales.entity.SalesFulfillmentStatus;
import br.com.bratatouille.management.sales.entity.SalesOrderItem;
import br.com.bratatouille.management.stock.service.StockService;
import br.com.bratatouille.management.sales.mapper.SalesOrderMapper;
import br.com.bratatouille.management.sales.repository.SalesOrderRepository;
import br.com.bratatouille.management.sellableStock.service.SellableStockService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;

@Service
public class SalesOrderService {

    private final SalesOrderRepository salesOrderRepository;
    private final SalesOrderMapper salesOrderMapper;
    private final ItemRepository itemRepository;
    private final SellableStockService sellableStockService;
    private final CostService costService;
    private final StockService stockService;
    private final RecipeRepository recipeRepository;
    private final ProductionSimulationService productionSimulationService;
    private final FinancialClosingValidationService closingValidationService;
    private final CompanyAccountService companyAccountService;

    public SalesOrderService(
            SalesOrderRepository salesOrderRepository,
            SalesOrderMapper salesOrderMapper,
            CostService costService,
            ItemRepository itemRepository,
            SellableStockService sellableStockService,
            StockService stockService,
            RecipeRepository recipeRepository,
            ProductionSimulationService productionSimulationService,
            FinancialClosingValidationService closingValidationService,
            CompanyAccountService companyAccountService
    ) {
        this.salesOrderRepository = salesOrderRepository;
        this.salesOrderMapper = salesOrderMapper;
        this.costService = costService;
        this.itemRepository = itemRepository;
        this.sellableStockService = sellableStockService;
        this.stockService = stockService;
        this.recipeRepository = recipeRepository;
        this.productionSimulationService = productionSimulationService;
        this.closingValidationService = closingValidationService;
        this.companyAccountService = companyAccountService;
    }

    @Transactional
    public SalesOrderResponse create(SalesOrderCreateRequest request) {
        return create(request, null);
    }

    /**
     * Same creation path as the internal sale, additionally stamping the
     * owning customer account. Used by the customer-facing store surface;
     * pricing, sellable-stock and closing invariants are unchanged - the
     * customer only decides ownership, never price or identity fields.
     */
    @Transactional
    public SalesOrderResponse create(SalesOrderCreateRequest request, CustomerProfile customer) {
        validate(request);

        closingValidationService.validateNotClosed(request.getSaleDate());

        SalesCustomerType customerType = toCustomerType(request.getCustomerType());

        List<SalesOrderItemData> itemsData = request.getItems()
                .stream()
                .map(itemRequest -> toItemData(itemRequest, customerType))
                .toList();

        SalesOrder salesOrder = SalesOrder.create(
                request.getSaleDate(),
                customerType,
                request.getCustomerName(),
                request.getCustomerEmail(),
                request.getCustomerPhone(),
                request.getDeliveryAddress() == null ? null : request.getDeliveryAddress().getZipCode(),
                request.getDeliveryAddress() == null ? null : request.getDeliveryAddress().getStreet(),
                request.getDeliveryAddress() == null ? null : request.getDeliveryAddress().getNumber(),
                request.getDeliveryAddress() == null ? null : request.getDeliveryAddress().getNeighborhood(),
                request.getDeliveryAddress() == null ? null : request.getDeliveryAddress().getState(),
                request.getDeliveryAddress() == null ? null : request.getDeliveryAddress().getCity(),
                request.getDeliveryAddress() == null ? null : request.getDeliveryAddress().getComplement(),
                request.getNote(),
                itemsData,
                customer
        );

        SalesOrder saved = salesOrderRepository.save(salesOrder);

        itemsData.forEach(itemData ->
                sellableStockService.decreaseAfterSale(itemData.item(), itemData.quantity())
        );

        return salesOrderMapper.toResponse(saved);
    }

    public List<SalesOrderResponse> findAll() {
        return salesOrderRepository.findAll()
                .stream()
                .map(salesOrderMapper::toResponse)
                .toList();
    }

    public SalesOrderResponse findById(Long id) {
        SalesOrder salesOrder = salesOrderRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Sales order not found"));

        return salesOrderMapper.toResponse(salesOrder);
    }


    /**
     * Approval is where an order created against the sellable (fake) stock meets
     * the real stock: each item is decremented by what is available, and the
     * uncovered quantity is recorded as a production need whose missing inputs
     * are computed by the production simulation for the item's recipe.
     */
    @Transactional
    public SalesOrderApprovalResponse approve(Long id) {
        SalesOrder salesOrder = salesOrderRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Sales order not found"));

        if (salesOrder.getFulfillmentStatus() != SalesFulfillmentStatus.PENDING_APPROVAL) {
            throw new IllegalStateException("Sales order already approved");
        }

        List<SalesOrderProductionNeedResponse> productionNeeds = new ArrayList<>();
        boolean anyMissing = false;

        for (SalesOrderItem orderItem : salesOrder.getItems()) {
            BigDecimal available = stockService.findAvailableQuantity(orderItem.getItem());
            BigDecimal fulfilled = available.min(orderItem.getQuantity());

            if (fulfilled.compareTo(BigDecimal.ZERO) > 0) {
                stockService.removeForSale(orderItem.getItem(), fulfilled, salesOrder.getId());
            }

            BigDecimal missing = orderItem.getQuantity().subtract(fulfilled);
            orderItem.recordFulfillment(fulfilled, missing);

            if (missing.compareTo(BigDecimal.ZERO) > 0) {
                anyMissing = true;
                productionNeeds.add(buildProductionNeed(orderItem, missing));
            }
        }

        salesOrder.approve(
                anyMissing ? SalesFulfillmentStatus.PENDING_PRODUCTION : SalesFulfillmentStatus.FULFILLED,
                LocalDateTime.now()
        );

        SalesOrder saved = salesOrderRepository.save(salesOrder);

        SalesOrderApprovalResponse response = new SalesOrderApprovalResponse();
        response.setSalesOrder(salesOrderMapper.toResponse(saved));
        response.setProductionNeeds(productionNeeds);

        return response;
    }

    /**
     * Manual payment confirmation for an order created in the dashboard, where
     * no payment provider webhook will ever arrive (for example, a business
     * customer that orders now and pays later). Only the payment axis flips to
     * APPROVED, which is what the sales report, the financial views and the
     * dashboard already count; stock and fulfillment stay with approve().
     */
    @Transactional
    public SalesOrderResponse confirmPayment(Long id) {
        SalesOrder salesOrder = salesOrderRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Sales order not found"));

        salesOrder.confirmManualPayment(LocalDateTime.now());

        SalesOrder saved = salesOrderRepository.save(salesOrder);

        // Conta da Empresa: the confirmed payment is company cash in, in the
        // same transaction. confirmManualPayment rejects an already-approved
        // order before this point, so the hook fires exactly once per order.
        companyAccountService.recordSaleReceived(saved);

        return salesOrderMapper.toResponse(saved);
    }

    private SalesOrderProductionNeedResponse buildProductionNeed(SalesOrderItem orderItem, BigDecimal missing) {
        SalesOrderProductionNeedResponse need = new SalesOrderProductionNeedResponse();
        need.setItemId(orderItem.getItem().getId());
        need.setItemName(orderItem.getItem().getName());
        need.setMissingQuantity(missing);
        need.setMissingInputs(List.of());

        Recipe recipe = recipeRepository
                .findFirstByOutputItemIdAndActiveTrueOrderByIdAsc(orderItem.getItem().getId())
                .orElse(null);

        if (recipe == null) {
            need.setPlanningNote("No active recipe for this item; production inputs cannot be planned automatically.");
            return need;
        }

        need.setRecipeId(recipe.getId());
        need.setRecipeName(recipe.getName());

        if (missing.stripTrailingZeros().scale() > 0) {
            need.setPlanningNote("Missing quantity is not a whole number of finished units; production inputs were not simulated.");
            return need;
        }

        ProductionSimulationRequest simulationRequest = new ProductionSimulationRequest();
        simulationRequest.setRecipeId(recipe.getId());
        simulationRequest.setPlannedFinishedQuantity(missing);

        ProductionSimulationResponse simulation = productionSimulationService.simulateFromInputs(simulationRequest);

        need.setEstimatedProductionCost(simulation.getEstimatedTotalCost());
        need.setPlanningNote(simulation.getPlanningNote());
        need.setMissingInputs(
                simulation.getItems()
                        .stream()
                        .filter(line -> line.getMissingQuantity() != null
                                && line.getMissingQuantity().compareTo(BigDecimal.ZERO) > 0)
                        .toList()
        );

        return need;
    }

    @Transactional
    public void updateCheckoutMetadata(Long orderId, String checkoutUrl, String invoiceSlug) {
        SalesOrder salesOrder = salesOrderRepository.findById(orderId)
                .orElseThrow(() -> new NoSuchElementException("Sales order not found"));

        salesOrder.updateCheckoutMetadata(checkoutUrl, invoiceSlug);
        salesOrderRepository.save(salesOrder);
    }

    private SalesOrderItemData toItemData(SalesOrderItemRequest request, SalesCustomerType customerType) {
        Item item = itemRepository.findById(request.getItemId())
                .orElseThrow(() -> new NoSuchElementException("Item not found"));

        if (item.getPricePf() == null || item.getPricePj() == null) {
            throw new IllegalArgumentException("item prices are required for sales");
        }

        BigDecimal expectedUnitPrice = switch (customerType) {
            case PJ -> item.getPricePj();
            case PF, GUEST -> item.getPricePf();
        };

        BigDecimal unitCost = costService.findUnitCostOrZero(item);
        boolean costIncomplete = costService.isCostIncomplete(unitCost);

        return new SalesOrderItemData(
                item,
                request.getQuantity(),
                expectedUnitPrice,
                item.getPricePf(),
                item.getPricePj(),
                unitCost,
                costIncomplete
        );
    }

    private SalesCustomerType toCustomerType(br.com.bratatouille.management.generated.model.SalesOrderCustomerType customerType) {
        if (customerType == null) {
            return SalesCustomerType.GUEST;
        }

        return SalesCustomerType.valueOf(customerType.name());
    }


    private void validate(SalesOrderCreateRequest request) {
        if (request.getSaleDate() == null) {
            throw new IllegalArgumentException("saleDate is required");
        }

        if (request.getItems() == null || request.getItems().isEmpty()) {
            throw new IllegalArgumentException("items are required");
        }
    }
}
