package br.com.bratatouille.management.productionNeed.service;

import br.com.bratatouille.management.common.mapper.ApiResponseMapperSupport;
import br.com.bratatouille.management.common.util.MoneyUtils;
import br.com.bratatouille.management.generated.model.OrderProductionEconomicsResponse;
import br.com.bratatouille.management.generated.model.OrderProductionExcludedItemResponse;
import br.com.bratatouille.management.generated.model.OrderProductionNeedItemResponse;
import br.com.bratatouille.management.generated.model.OrderProductionNeedResponse;
import br.com.bratatouille.management.generated.model.OrderProductionPurchaseDraftResponse;
import br.com.bratatouille.management.generated.model.OrderProductionSimulationResponse;
import br.com.bratatouille.management.generated.model.OrderProductionUnpricedItemResponse;
import br.com.bratatouille.management.generated.model.ProductionSimulationItemResponse;
import br.com.bratatouille.management.generated.model.ProductionSimulationPurchaseItemResponse;
import br.com.bratatouille.management.generated.model.ProductionSimulationRequest;
import br.com.bratatouille.management.generated.model.ProductionSimulationResponse;
import br.com.bratatouille.management.generated.model.PurchaseCreateRequest;
import br.com.bratatouille.management.generated.model.PurchaseItemRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.productionNeed.domain.ProductionNeedPurchasePolicy;
import br.com.bratatouille.management.productionNeed.entity.OrderProductionNeed;
import br.com.bratatouille.management.productionNeed.repository.OrderProductionNeedRepository;
import br.com.bratatouille.management.productionSimulation.service.ProductionSimulationService;
import br.com.bratatouille.management.recipe.entity.Recipe;
import br.com.bratatouille.management.recipe.repository.RecipeRepository;
import br.com.bratatouille.management.sales.entity.SalesFulfillmentStatus;
import br.com.bratatouille.management.sales.entity.SalesOrder;
import br.com.bratatouille.management.sales.entity.SalesOrderItem;
import br.com.bratatouille.management.sales.repository.SalesOrderRepository;
import br.com.bratatouille.management.stock.service.StockService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * The dashboard side of Thiago's seam ruling (2026-12-17): the site sells
 * against the sellable (fake) stock, so an order may exceed the real stock
 * and the missing part becomes a production need. This service exposes,
 * per order: the real x fake split, ONE aggregated simulation of producing
 * what is missing (built by the existing simulation engine), the partner
 * approval unlock, and the assembled purchase draft of the shortages.
 *
 * Aggregation note: the engine simulates ONE recipe at a time. Its line
 * math is linear in the gross requirement, so merging is arithmetic over
 * engine outputs only — gross requirements are summed per ingredient and
 * the shortage is computed ONCE against the real stock, which keeps a
 * shared ingredient from counting the same stock twice. No simulation
 * rule is reimplemented here.
 */
@Service
public class OrderProductionNeedService {

    private final SalesOrderRepository salesOrderRepository;
    private final OrderProductionNeedRepository productionNeedRepository;
    private final RecipeRepository recipeRepository;
    private final ItemRepository itemRepository;
    private final StockService stockService;
    private final ProductionSimulationService productionSimulationService;

    public OrderProductionNeedService(
            SalesOrderRepository salesOrderRepository,
            OrderProductionNeedRepository productionNeedRepository,
            RecipeRepository recipeRepository,
            ItemRepository itemRepository,
            StockService stockService,
            ProductionSimulationService productionSimulationService
    ) {
        this.salesOrderRepository = salesOrderRepository;
        this.productionNeedRepository = productionNeedRepository;
        this.recipeRepository = recipeRepository;
        this.itemRepository = itemRepository;
        this.stockService = stockService;
        this.productionSimulationService = productionSimulationService;
    }

    @Transactional(readOnly = true)
    public OrderProductionNeedResponse findNeed(Long salesOrderId) {
        SalesOrder salesOrder = loadOrder(salesOrderId);
        OrderProductionNeed record = productionNeedRepository.findBySalesOrderId(salesOrderId).orElse(null);
        return computeNeed(salesOrder, record);
    }

    /**
     * The production unlock. The split only becomes real at ORDER approval
     * (that is when the real stock is decremented and the missing quantity
     * is recorded), so the production approval requires that step first —
     * approving production against a prospective estimate would freeze
     * numbers the order approval may still change.
     */
    @Transactional
    public OrderProductionNeedResponse approveProduction(Long salesOrderId, String username) {
        SalesOrder salesOrder = loadOrder(salesOrderId);

        if (salesOrder.getFulfillmentStatus() == SalesFulfillmentStatus.PENDING_APPROVAL) {
            throw new IllegalStateException(
                    "Approve the sales order before approving its production: "
                            + "the real x fake split is only recorded at order approval");
        }

        if (salesOrder.getTotalMissingQuantity().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalStateException("Sales order has no production need");
        }

        if (productionNeedRepository.findBySalesOrderId(salesOrderId).isPresent()) {
            throw new IllegalStateException("Production already approved for this sales order");
        }

        OrderProductionNeed saved = productionNeedRepository.save(
                OrderProductionNeed.approve(salesOrder, username, LocalDateTime.now()));

        return computeNeed(salesOrder, saved);
    }

    /**
     * Assembles the purchase draft of the shortages. The purchase model has
     * no draft state and a real purchase creation moves stock and money
     * immediately, so the honest equivalent is: this method persists
     * NOTHING as bought — it returns the draft in the exact purchase
     * creation shape and marks the generation on the need. The partner
     * reviews and saves it in the normal purchase flow, which is when
     * stock and money actually move.
     */
    @Transactional
    public OrderProductionPurchaseDraftResponse generatePurchase(Long salesOrderId, String username) {
        SalesOrder salesOrder = loadOrder(salesOrderId);

        OrderProductionNeed record = productionNeedRepository.findBySalesOrderId(salesOrderId)
                .orElseThrow(() -> new IllegalStateException(
                        "Production must be approved before generating the purchase"));

        OrderProductionNeedResponse need = computeNeed(salesOrder, record);

        List<ProductionSimulationPurchaseItemResponse> purchaseItems = need.getSimulation() == null
                ? List.of()
                : need.getSimulation().getPurchaseItems();

        ProductionNeedPurchasePolicy.Classification classification =
                ProductionNeedPurchasePolicy.classify(purchaseItems);

        PurchaseCreateRequest draft = buildDraft(salesOrder, need, classification.included());

        record.markPurchaseGenerated(username, LocalDateTime.now());
        productionNeedRepository.save(record);

        OrderProductionPurchaseDraftResponse response = new OrderProductionPurchaseDraftResponse();
        response.setProductionNeed(computeNeed(salesOrder, record));
        response.setDraft(draft);
        response.setExcludedItems(classification.excludedGlassPot().stream()
                .map(line -> {
                    OrderProductionExcludedItemResponse excluded = new OrderProductionExcludedItemResponse();
                    excluded.setItemId(line.getItemId());
                    excluded.setItemName(line.getItemName());
                    excluded.setQuantity(line.getQuantity());
                    excluded.setReason(ProductionNeedPurchasePolicy.GLASS_POT_REASON);
                    return excluded;
                })
                .toList());
        response.setUnpricedItems(classification.unpriced().stream()
                .map(line -> {
                    OrderProductionUnpricedItemResponse unpriced = new OrderProductionUnpricedItemResponse();
                    unpriced.setItemId(line.getItemId());
                    unpriced.setItemName(line.getItemName());
                    unpriced.setQuantity(line.getQuantity());
                    return unpriced;
                })
                .toList());

        return response;
    }

    private PurchaseCreateRequest buildDraft(
            SalesOrder salesOrder,
            OrderProductionNeedResponse need,
            List<ProductionSimulationPurchaseItemResponse> included
    ) {
        if (included.isEmpty()) {
            return null;
        }

        List<PurchaseItemRequest> items = included.stream()
                .map(line -> {
                    Item item = itemRepository.findById(line.getItemId())
                            .orElseThrow(() -> new NoSuchElementException("Item not found"));
                    PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
                    purchaseItem.setItemId(item.getId());
                    purchaseItem.setQuantity(line.getQuantity());
                    purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.valueOf(item.getBaseUnit().name()));
                    purchaseItem.setTotalValue(line.getTotalCost());
                    return purchaseItem;
                })
                .toList();

        PurchaseCreateRequest draft = new PurchaseCreateRequest();
        draft.setPayerType(PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE);
        draft.setPurchaseDate(LocalDate.now());
        draft.setSupplier("");
        draft.setNote("Compra gerada da necessidade de produção do pedido #" + salesOrder.getId()
                + " (faltam " + need.getTotalToProduce().stripTrailingZeros().toPlainString()
                + " potes). Valores estimados pelo maior preço já pago; "
                + "conferir fornecedor e valores antes de salvar.");
        draft.setItems(items);
        return draft;
    }

    private OrderProductionNeedResponse computeNeed(SalesOrder salesOrder, OrderProductionNeed record) {
        boolean recorded = salesOrder.getApprovedAt() != null;

        List<OrderProductionNeedItemResponse> itemResponses = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        List<ProductionSimulationResponse> simulations = new ArrayList<>();
        BigDecimal totalToProduce = BigDecimal.ZERO;
        BigDecimal coveredCost = BigDecimal.ZERO;
        boolean anyCostIncomplete = false;

        for (SalesOrderItem orderItem : salesOrder.getItems()) {
            BigDecimal covered;
            BigDecimal toProduce;
            if (recorded) {
                covered = orderItem.getFulfilledQuantity();
                toProduce = orderItem.getMissingQuantity();
            } else {
                BigDecimal available = stockService.findAvailableQuantity(orderItem.getItem());
                covered = available.min(orderItem.getQuantity());
                toProduce = orderItem.getQuantity().subtract(covered);
            }

            coveredCost = coveredCost.add(orderItem.getUnitCost().multiply(covered));
            if (Boolean.TRUE.equals(orderItem.getCostIncomplete())) {
                anyCostIncomplete = true;
            }

            OrderProductionNeedItemResponse itemResponse = new OrderProductionNeedItemResponse();
            itemResponse.setItemId(orderItem.getItem().getId());
            itemResponse.setItemName(orderItem.getItem().getName());
            itemResponse.setOrderedQuantity(orderItem.getQuantity());
            itemResponse.setCoveredQuantity(covered);
            itemResponse.setToProduceQuantity(toProduce);
            itemResponses.add(itemResponse);

            if (toProduce.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }

            totalToProduce = totalToProduce.add(toProduce);

            Recipe recipe = recipeRepository
                    .findFirstByOutputItemIdAndActiveTrueOrderByIdAsc(orderItem.getItem().getId())
                    .orElse(null);

            if (recipe == null) {
                String note = orderItem.getItem().getName()
                        + ": sem receita ativa; insumos não planejados automaticamente.";
                itemResponse.setPlanningNote(note);
                notes.add(note);
                continue;
            }

            itemResponse.setRecipeId(recipe.getId());
            itemResponse.setRecipeName(recipe.getName());

            if (toProduce.stripTrailingZeros().scale() > 0) {
                String note = orderItem.getItem().getName()
                        + ": quantidade faltante não é um número inteiro de potes; insumos não simulados.";
                itemResponse.setPlanningNote(note);
                notes.add(note);
                continue;
            }

            ProductionSimulationRequest simulationRequest = new ProductionSimulationRequest();
            simulationRequest.setRecipeId(recipe.getId());
            simulationRequest.setPlannedFinishedQuantity(toProduce);

            ProductionSimulationResponse simulation =
                    productionSimulationService.simulateFromInputs(simulationRequest);
            simulations.add(simulation);

            if (simulation.getPlanningNote() != null) {
                notes.add(orderItem.getItem().getName() + ": " + simulation.getPlanningNote());
            }
        }

        boolean hasNeed = totalToProduce.compareTo(BigDecimal.ZERO) > 0;

        OrderProductionNeedResponse response = new OrderProductionNeedResponse();
        response.setSalesOrderId(salesOrder.getId());
        response.setHasNeed(hasNeed);
        response.setTotalToProduce(totalToProduce);
        response.setBasis(recorded
                ? OrderProductionNeedResponse.BasisEnum.RECORDED
                : OrderProductionNeedResponse.BasisEnum.ESTIMATED);
        response.setItems(itemResponses);
        OrderProductionSimulationResponse simulation = simulations.isEmpty()
                ? null
                : aggregate(simulations, totalToProduce);
        response.setSimulation(simulation);
        response.setEconomics(buildEconomics(salesOrder, coveredCost, anyCostIncomplete, hasNeed, simulation));
        response.setNotes(notes);
        applyApprovalState(response, hasNeed, record);

        return response;
    }

    /**
     * The deal's full picture (Thiago, 2026-12-17): revenue of the order,
     * the snapshot cost of the part the real stock covers, the estimated
     * cost of producing the missing part, and the resulting profit/ROI.
     * A figure that cannot be computed honestly stays null instead of
     * being disguised as zero — the dashboard shows it as not computable.
     */
    private OrderProductionEconomicsResponse buildEconomics(
            SalesOrder salesOrder,
            BigDecimal coveredCostRaw,
            boolean anyCostIncomplete,
            boolean hasNeed,
            OrderProductionSimulationResponse simulation
    ) {
        BigDecimal coveredCost = MoneyUtils.normalize(coveredCostRaw);

        BigDecimal missingProductionCost;
        if (!hasNeed) {
            missingProductionCost = BigDecimal.ZERO;
        } else if (simulation != null) {
            missingProductionCost = simulation.getEstimatedTotalCost();
        } else {
            missingProductionCost = null;
        }

        BigDecimal totalCost = missingProductionCost == null
                ? null
                : MoneyUtils.normalize(coveredCost.add(missingProductionCost));

        BigDecimal profit = totalCost == null
                ? null
                : MoneyUtils.normalize(salesOrder.getTotalAmount().subtract(totalCost));

        BigDecimal roiPercentage = totalCost != null
                && totalCost.compareTo(BigDecimal.ZERO) > 0
                && profit != null
                ? MoneyUtils.normalize(profit
                        .divide(totalCost, 6, RoundingMode.HALF_UP)
                        .multiply(new BigDecimal("100")))
                : null;

        boolean costIncomplete = anyCostIncomplete
                || (simulation != null && Boolean.TRUE.equals(simulation.getEstimateIncomplete()))
                || (hasNeed && simulation == null);

        OrderProductionEconomicsResponse economics = new OrderProductionEconomicsResponse();
        economics.setRevenue(salesOrder.getTotalAmount());
        economics.setCoveredCost(coveredCost);
        economics.setMissingProductionCost(missingProductionCost);
        economics.setTotalCost(totalCost);
        economics.setProfit(profit);
        economics.setRoiPercentage(roiPercentage);
        economics.setCostIncomplete(costIncomplete);

        return economics;
    }

    private void applyApprovalState(
            OrderProductionNeedResponse response,
            boolean hasNeed,
            OrderProductionNeed record
    ) {
        if (!hasNeed) {
            response.setApprovalStatus(OrderProductionNeedResponse.ApprovalStatusEnum.NOT_REQUIRED);
            return;
        }
        if (record == null) {
            response.setApprovalStatus(OrderProductionNeedResponse.ApprovalStatusEnum.PENDING);
            return;
        }
        response.setApprovalStatus(switch (record.getStatus()) {
            case APPROVED -> OrderProductionNeedResponse.ApprovalStatusEnum.APPROVED;
            case PURCHASE_GENERATED -> OrderProductionNeedResponse.ApprovalStatusEnum.PURCHASE_GENERATED;
        });
        response.setApprovedBy(record.getApprovedBy());
        response.setApprovedAt(ApiResponseMapperSupport.toUtc(record.getApprovedAt()));
        response.setPurchaseGeneratedBy(record.getPurchaseGeneratedBy());
        response.setPurchaseGeneratedAt(ApiResponseMapperSupport.toUtc(record.getPurchaseGeneratedAt()));
    }

    /**
     * Merges the per-recipe engine results into ONE simulation. Only the
     * merge is done here; every number on every line was produced by the
     * engine. The shortage is recomputed once per ingredient against the
     * real stock after summing the gross requirements, so two recipes
     * sharing an ingredient never count the same stock twice.
     */
    private OrderProductionSimulationResponse aggregate(
            List<ProductionSimulationResponse> simulations,
            BigDecimal totalPots
    ) {
        Map<Long, ProductionSimulationItemResponse> mergedByItem = new LinkedHashMap<>();
        BigDecimal overhead = BigDecimal.ZERO;

        for (ProductionSimulationResponse simulation : simulations) {
            if (simulation.getEstimatedOverheadCost() != null) {
                overhead = overhead.add(simulation.getEstimatedOverheadCost());
            }
            if (simulation.getItems() == null) {
                continue;
            }
            for (ProductionSimulationItemResponse line : simulation.getItems()) {
                ProductionSimulationItemResponse merged = mergedByItem.get(line.getItemId());
                if (merged == null) {
                    mergedByItem.put(line.getItemId(), copyLine(line));
                    continue;
                }
                merged.setRequiredQuantity(merged.getRequiredQuantity().add(line.getRequiredQuantity()));
                merged.setUsableQuantity(merged.getUsableQuantity().add(line.getUsableQuantity()));
                merged.setLossQuantity(merged.getLossQuantity().add(line.getLossQuantity()));
                merged.setTotalCost(merged.getTotalCost().add(
                        line.getTotalCost() == null ? BigDecimal.ZERO : line.getTotalCost()));
            }
        }

        List<ProductionSimulationItemResponse> items = new ArrayList<>(mergedByItem.values());
        for (ProductionSimulationItemResponse line : items) {
            line.setMissingQuantity(line.getRequiredQuantity()
                    .subtract(line.getCurrentStock())
                    .max(BigDecimal.ZERO));
        }

        List<ProductionSimulationPurchaseItemResponse> purchaseItems = items.stream()
                .filter(line -> line.getMissingQuantity().compareTo(BigDecimal.ZERO) > 0)
                .map(line -> {
                    ProductionSimulationPurchaseItemResponse purchase =
                            new ProductionSimulationPurchaseItemResponse();
                    purchase.setItemId(line.getItemId());
                    purchase.setItemName(line.getItemName());
                    purchase.setQuantity(line.getMissingQuantity());
                    purchase.setUnitCost(line.getUnitCost());
                    purchase.setNoPriceReference(line.getNoPriceReference());
                    purchase.setTotalCost(line.getUnitCost() == null
                            ? null
                            : MoneyUtils.normalize(line.getUnitCost().multiply(line.getMissingQuantity())));
                    return purchase;
                })
                .toList();

        BigDecimal itemsTotal = items.stream()
                .map(line -> line.getTotalCost() == null ? BigDecimal.ZERO : line.getTotalCost())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal estimatedTotal = MoneyUtils.normalize(itemsTotal.add(overhead));

        OrderProductionSimulationResponse response = new OrderProductionSimulationResponse();
        response.setTotalPots(totalPots);
        response.setItems(items);
        response.setPurchaseItems(purchaseItems);
        response.setEstimatedOverheadCost(MoneyUtils.normalize(overhead));
        response.setEstimatedTotalCost(estimatedTotal);
        response.setEstimatedCostPerPot(totalPots.compareTo(BigDecimal.ZERO) > 0
                ? MoneyUtils.normalize(estimatedTotal.divide(totalPots, 6, RoundingMode.HALF_UP))
                : null);
        response.setEstimateIncomplete(items.stream()
                .anyMatch(line -> Boolean.TRUE.equals(line.getNoPriceReference())));
        response.setCeilingEstimate(true);

        return response;
    }

    private ProductionSimulationItemResponse copyLine(ProductionSimulationItemResponse line) {
        ProductionSimulationItemResponse copy = new ProductionSimulationItemResponse();
        copy.setItemId(line.getItemId());
        copy.setItemName(line.getItemName());
        copy.setItemType(line.getItemType());
        copy.setRequiredQuantity(line.getRequiredQuantity());
        copy.setUsableQuantity(line.getUsableQuantity());
        copy.setLossQuantity(line.getLossQuantity());
        copy.setYieldPercentage(line.getYieldPercentage());
        copy.setCurrentStock(line.getCurrentStock());
        copy.setMissingQuantity(line.getMissingQuantity());
        copy.setUnitCost(line.getUnitCost());
        copy.setTotalCost(line.getTotalCost() == null ? BigDecimal.ZERO : line.getTotalCost());
        copy.setNoPriceReference(line.getNoPriceReference());
        return copy;
    }

    private SalesOrder loadOrder(Long salesOrderId) {
        return salesOrderRepository.findById(salesOrderId)
                .orElseThrow(() -> new NoSuchElementException("Sales order not found"));
    }
}
