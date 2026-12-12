package br.com.bratatouille.management.productionSimulation.service;

import br.com.bratatouille.management.generated.model.ProductionSimulationItemResponse;
import br.com.bratatouille.management.generated.model.ProductionSimulationPurchaseItemResponse;
import br.com.bratatouille.management.generated.model.ProductionSimulationInputRequest;
import br.com.bratatouille.management.generated.model.ProductionSimulationRequest;
import br.com.bratatouille.management.generated.model.ProductionSimulationResponse;
import br.com.bratatouille.management.common.util.MoneyUtils;
import br.com.bratatouille.management.cost.service.CostService;
import br.com.bratatouille.management.cost.service.OverheadRateService;
import br.com.bratatouille.management.production.entity.Production;
import br.com.bratatouille.management.production.repository.ProductionRepository;
import br.com.bratatouille.management.recipe.entity.Recipe;
import br.com.bratatouille.management.recipe.entity.RecipeItem;
import br.com.bratatouille.management.recipe.repository.RecipeRepository;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.stock.entity.Stock;
import br.com.bratatouille.management.stock.repository.StockRepository;
import br.com.bratatouille.management.stockLot.service.StockLotService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class ProductionSimulationService {

    private final RecipeRepository recipeRepository;
    private final StockRepository stockRepository;
    private final CostService costService;
    private final StockLotService stockLotService;
    private final OverheadRateService overheadRateService;
    private final ProductionRepository productionRepository;

    public ProductionSimulationService(
            RecipeRepository recipeRepository,
            StockRepository stockRepository,
            CostService costService,
            StockLotService stockLotService,
            OverheadRateService overheadRateService,
            ProductionRepository productionRepository
    ) {
        this.recipeRepository = recipeRepository;
        this.stockRepository = stockRepository;
        this.costService = costService;
        this.stockLotService = stockLotService;
        this.overheadRateService = overheadRateService;
        this.productionRepository = productionRepository;
    }

    /**
     * PR-B rule 3: the simulation prices every item at the HIGHEST price
     * ever paid for it, so the estimate is a ceiling — it may err, but only
     * upwards. An item that was never bought has no price reference: the
     * line is flagged and the estimate is marked incomplete, never zeroed
     * in disguise. The simulation persists nothing.
     */
    private java.util.Optional<BigDecimal> ceilingPrice(br.com.bratatouille.management.item.entity.Item item) {
        return stockLotService.findHighestPurchaseUnitPrice(item);
    }

    private void applyCeilingPrice(ProductionSimulationItemResponse line,
                                   br.com.bratatouille.management.item.entity.Item item,
                                   BigDecimal requiredQuantity) {
        java.util.Optional<BigDecimal> price = ceilingPrice(item);
        if (price.isEmpty()) {
            line.setUnitCost(null);
            line.setTotalCost(BigDecimal.ZERO);
            line.setNoPriceReference(true);
        } else {
            line.setUnitCost(price.get());
            line.setTotalCost(MoneyUtils.normalize(price.get().multiply(requiredQuantity)));
            line.setNoPriceReference(false);
        }
    }

    /**
     * Adds the estimated general-costs line (rate of the last closed month,
     * or the current month's partial rate) and marks the estimate as a
     * ceiling. The overhead line is what represents the stove/energy/water
     * share — it is inside the rate, never added on top of it (PR-B 5.4).
     * Also derives the shopping list of the shortages and the cost per pot,
     * which every simulation mode shows.
     */
    private void applyOverheadAndFlags(ProductionSimulationResponse response, BigDecimal pots) {
        BigDecimal rate = overheadRateService.findEstimatedRate(java.time.LocalDate.now());
        BigDecimal overhead = pots == null
                ? BigDecimal.ZERO
                : MoneyUtils.normalize(rate.multiply(pots));
        response.setEstimatedOverheadCost(overhead);
        boolean incomplete = response.getItems() != null && response.getItems().stream()
                .anyMatch(line -> Boolean.TRUE.equals(line.getNoPriceReference()));
        response.setEstimateIncomplete(incomplete);
        response.setCeilingEstimate(true);
        BigDecimal itemsTotal = response.getItems() == null
                ? BigDecimal.ZERO
                : response.getItems().stream()
                        .map(ProductionSimulationItemResponse::getTotalCost)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
        response.setEstimatedTotalCost(MoneyUtils.normalize(itemsTotal.add(overhead)));
        applyPurchaseListAndCostPerPot(response, pots);
    }

    /**
     * The shopping list carries ONLY the shortages: the gross quantity to
     * buy (already grossed up by the item yield) and its estimated value
     * at the ceiling price. An item without a price reference keeps a null
     * value instead of a fake zero. The cost per pot divides the estimated
     * total by the estimated pots, when the pot count is known.
     */
    private void applyPurchaseListAndCostPerPot(ProductionSimulationResponse response, BigDecimal pots) {
        List<ProductionSimulationPurchaseItemResponse> purchaseItems = response.getItems() == null
                ? List.of()
                : response.getItems().stream()
                        .filter(line -> line.getMissingQuantity() != null
                                && line.getMissingQuantity().compareTo(BigDecimal.ZERO) > 0)
                        .map(line -> {
                            ProductionSimulationPurchaseItemResponse purchase =
                                    new ProductionSimulationPurchaseItemResponse();
                            purchase.setItemId(line.getItemId());
                            purchase.setItemName(line.getItemName());
                            purchase.setQuantity(line.getMissingQuantity());
                            purchase.setUnitCost(line.getUnitCost());
                            purchase.setNoPriceReference(Boolean.TRUE.equals(line.getNoPriceReference()));
                            purchase.setTotalCost(line.getUnitCost() == null
                                    ? null
                                    : MoneyUtils.normalize(
                                            line.getUnitCost().multiply(line.getMissingQuantity())));
                            return purchase;
                        })
                        .toList();
        response.setPurchaseItems(purchaseItems);
        if (pots != null && pots.compareTo(BigDecimal.ZERO) > 0
                && response.getEstimatedTotalCost() != null) {
            response.setEstimatedCostPerPot(MoneyUtils.normalize(
                    response.getEstimatedTotalCost().divide(pots, 6, RoundingMode.HALF_UP)));
        } else {
            response.setEstimatedCostPerPot(null);
        }
    }

    /**
     * The registered yield of an item: the usable fraction of what is
     * bought (0.8 = 80% survives cleaning/peeling). An item without a
     * registered yield counts as 1 — no loss.
     */
    private BigDecimal itemYield(br.com.bratatouille.management.item.entity.Item item) {
        return item.getYieldPercentage() == null ? BigDecimal.ONE : item.getYieldPercentage();
    }

    /**
     * Builds one planning line from the NET quantity the recipe actually
     * uses. The registered yield grosses the need up — required is what
     * must be on hand (and bought) so the usable part survives the loss.
     * Stock is kept in bought units, so the shortage is measured against
     * the gross requirement: missing = max(required − stock, 0). The line
     * is priced at the ceiling on the gross requirement.
     */
    private ProductionSimulationItemResponse buildLine(RecipeItem recipeItem, BigDecimal usableQuantity) {
        br.com.bratatouille.management.item.entity.Item item = recipeItem.getItem();
        BigDecimal yield = itemYield(item);
        BigDecimal requiredQuantity = usableQuantity.divide(yield, 6, RoundingMode.HALF_UP);
        BigDecimal lossQuantity = requiredQuantity.subtract(usableQuantity);
        BigDecimal currentStock = stockRepository.findByItemId(item.getId())
                .map(Stock::getQuantity).orElse(BigDecimal.ZERO);

        ProductionSimulationItemResponse line = new ProductionSimulationItemResponse();
        line.setItemId(item.getId());
        line.setItemName(item.getName());
        line.setItemType(item.getType() == ItemType.PACKAGING
                ? ProductionSimulationItemResponse.ItemTypeEnum.PACKAGING
                : ProductionSimulationItemResponse.ItemTypeEnum.INGREDIENT);
        line.setRequiredQuantity(requiredQuantity);
        line.setUsableQuantity(usableQuantity);
        line.setLossQuantity(lossQuantity);
        line.setYieldPercentage(yield);
        line.setCurrentStock(currentStock);
        line.setMissingQuantity(requiredQuantity.subtract(currentStock).max(BigDecimal.ZERO));
        applyCeilingPrice(line, item, requiredQuantity);
        return line;
    }

    private record EffectiveYield(BigDecimal yieldPerBatch, boolean fromHistory) {
    }

    /**
     * PR-B rule 3.5: the yield comes from the system's own production
     * history, using the WORST yield ever observed for the recipe (fewer
     * pots per batch), so the simulation never promises pots that may not
     * come out. Without history, the registered nominal yield is used.
     */
    private EffectiveYield effectiveYield(Recipe recipe) {
        BigDecimal nominal = recipe.getYieldQuantity();
        List<Production> productions = productionRepository.findByRecipeIdWithItems(recipe.getId());
        BigDecimal worst = null;
        for (Production production : productions) {
            BigDecimal limitingBatches = null;
            for (br.com.bratatouille.management.production.entity.ProductionItem produced
                    : production.getItems()) {
                if (produced.getItem().getType() == ItemType.PACKAGING) {
                    continue;
                }
                BigDecimal recipeQuantity = recipe.getItems().stream()
                        .filter(ri -> ri.getItem().getId().equals(produced.getItem().getId()))
                        .map(RecipeItem::getQuantity)
                        .findFirst()
                        .orElse(null);
                if (recipeQuantity == null || recipeQuantity.compareTo(BigDecimal.ZERO) == 0) {
                    continue;
                }
                BigDecimal batches = produced.getConsumedQuantity()
                        .divide(recipeQuantity, 6, RoundingMode.HALF_UP);
                if (limitingBatches == null || batches.compareTo(limitingBatches) > 0) {
                    limitingBatches = batches;
                }
            }
            if (limitingBatches == null || limitingBatches.compareTo(BigDecimal.ZERO) == 0) {
                continue;
            }
            BigDecimal potsPerBatch = production.getProducedQuantity()
                    .divide(limitingBatches, 6, RoundingMode.HALF_UP);
            if (worst == null || potsPerBatch.compareTo(worst) < 0) {
                worst = potsPerBatch;
            }
        }
        if (worst != null) {
            return new EffectiveYield(worst, true);
        }
        return new EffectiveYield(nominal, false);
    }

    @Transactional(readOnly = true)
    public ProductionSimulationResponse simulate(Long recipeId, BigDecimal quantity) {
        validateRequest(recipeId, quantity);

        Recipe recipe = recipeRepository.findById(recipeId)
                .orElseThrow(() -> new NoSuchElementException("Recipe not found"));

        if (!Boolean.TRUE.equals(recipe.getActive())) {
            throw new IllegalArgumentException("Recipe is inactive");
        }

        if (recipe.getYieldQuantity() == null) {
            throw new IllegalArgumentException("Cannot estimate finished units without a reference yield");
        }
        EffectiveYield yield = effectiveYield(recipe);
        List<ProductionSimulationItemResponse> items = recipe.getItems()
                .stream()
                .map(item -> simulateItem(item, quantity, yield.yieldPerBatch()))
                .toList();

        ProductionSimulationResponse response = new ProductionSimulationResponse();

        response.setRecipeId(recipeId);
        response.setRecipeName(recipe.getName());
        response.setOutputItemId(recipe.getOutputItem().getId());
        response.setOutputItemName(recipe.getOutputItem().getName());
        response.setQuantity(quantity);
        response.setItems(items);
        if (!yield.fromHistory()) {
            response.setPlanningNote(
                    "Rendimento estimado pelo cadastro da receita, ainda sem histórico de produções.");
        }
        applyOverheadAndFlags(response, quantity);

        return response;
    }

    @Transactional(readOnly = true)
    public ProductionSimulationResponse simulateFromInputs(ProductionSimulationRequest request) {
        if (request == null || request.getRecipeId() == null) {
            throw new IllegalArgumentException("recipeId is required");
        }
        if (request.getAnchorItemId() != null || request.getAnchorQuantity() != null) {
            return simulateFromAnchor(request);
        }
        if (request.getInputs() == null || request.getInputs().isEmpty()) {
            return simulateByTarget(request);
        }
        Recipe recipe = recipeRepository.findById(request.getRecipeId())
                .orElseThrow(() -> new NoSuchElementException("Recipe not found"));
        if (!Boolean.TRUE.equals(recipe.getActive())) {
            throw new IllegalArgumentException("Recipe is inactive");
        }
        Map<Long, BigDecimal> supplied = request.getInputs().stream().collect(Collectors.toMap(
                ProductionSimulationInputRequest::getItemId,
                ProductionSimulationInputRequest::getQuantity,
                BigDecimal::add
        ));
        if (supplied.values().stream().anyMatch(quantity -> quantity == null || quantity.compareTo(BigDecimal.ZERO) < 0)) {
            throw new IllegalArgumentException("input quantities cannot be negative");
        }
        Set<Long> recipeInputIds = recipe.getItems().stream()
                .filter(recipeItem -> recipeItem.getItem().getType() == ItemType.INGREDIENT)
                .map(recipeItem -> recipeItem.getItem().getId())
                .collect(Collectors.toSet());
        if (supplied.keySet().stream().anyMatch(itemId -> itemId == null || !recipeInputIds.contains(itemId))) {
            throw new IllegalArgumentException("simulation inputs must belong to the selected recipe");
        }
        recipe.getItems().forEach(recipeItem -> {
            if (recipeItem.getItem().getType() == ItemType.PACKAGING) {
                return;
            }
            BigDecimal quantity = supplied.get(recipeItem.getItem().getId());
            if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("all recipe inputs must be informed");
            }
            if (recipeItem.getItem().getType() == br.com.bratatouille.management.item.entity.ItemType.FINISHED_PRODUCT) {
                throw new IllegalArgumentException("finished products cannot be simulation inputs");
            }
        });
        BigDecimal factor = recipe.getItems().stream()
                .filter(item -> item.getItem().getType() == ItemType.INGREDIENT)
                .map(item -> supplied.getOrDefault(item.getItem().getId(), BigDecimal.ZERO)
                        .divide(item.getQuantity(), 6, RoundingMode.DOWN))
                .min(BigDecimal::compareTo)
                .orElse(BigDecimal.ZERO);
        EffectiveYield yield = effectiveYield(recipe);
        BigDecimal pots = yield.yieldPerBatch() == null ? null
                : factor.multiply(yield.yieldPerBatch()).setScale(0, RoundingMode.DOWN);
        if (request.getPlannedFinishedQuantity() != null) {
            if (request.getPlannedFinishedQuantity().compareTo(BigDecimal.ZERO) <= 0
                    || request.getPlannedFinishedQuantity().stripTrailingZeros().scale() > 0) {
                throw new IllegalArgumentException("plannedFinishedQuantity must be a positive whole number");
            }
            pots = request.getPlannedFinishedQuantity();
        }
        final BigDecimal finishedUnits = pots;
        List<ProductionSimulationItemResponse> items = recipe.getItems().stream()
                .filter(item -> item.getItem().getType() != ItemType.PACKAGING || finishedUnits != null)
                .map(item -> item.getItem().getType() == ItemType.PACKAGING
                        ? simulatePackagingItem(item, finishedUnits)
                        : simulateInputItem(item, supplied.getOrDefault(item.getItem().getId(), BigDecimal.ZERO), factor))
                .toList();
        ProductionSimulationResponse response = new ProductionSimulationResponse();
        response.setRecipeId(recipe.getId());
        response.setRecipeName(recipe.getName());
        response.setOutputItemId(recipe.getOutputItem().getId());
        response.setOutputItemName(recipe.getOutputItem().getName());
        response.setQuantity(pots);
        response.setItems(items);
        if (!yield.fromHistory() && recipe.getYieldQuantity() != null) {
            response.setPlanningNote(
                    "Rendimento estimado pelo cadastro da receita, ainda sem histórico de produções.");
        }
        applyOverheadAndFlags(response, pots);
        return response;
    }

    /**
     * Anchor mode — the dynamic simulation (Thiago, 2026-12-11): ONE
     * ingredient and how much of it is at hand scale the WHOLE recipe by
     * simple proportion (a rule of three). Every other ingredient follows
     * the same factor; pots are the factor applied to the effective yield
     * (worst observed, PR-B rule 3.5). Real stock is never a gate here —
     * it only informs what is missing. Nothing is persisted or moved.
     */
    @Transactional(readOnly = true)
    public ProductionSimulationResponse simulateFromAnchor(ProductionSimulationRequest request) {
        if (request.getAnchorItemId() == null || request.getAnchorQuantity() == null) {
            throw new IllegalArgumentException("anchorItemId and anchorQuantity are required together");
        }
        if (request.getAnchorQuantity().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("anchorQuantity must be greater than zero");
        }
        if ((request.getInputs() != null && !request.getInputs().isEmpty())
                || request.getPlannedFinishedQuantity() != null) {
            throw new IllegalArgumentException(
                    "anchor simulation cannot be combined with inputs or plannedFinishedQuantity");
        }
        Recipe recipe = recipeRepository.findById(request.getRecipeId())
                .orElseThrow(() -> new NoSuchElementException("Recipe not found"));
        if (!Boolean.TRUE.equals(recipe.getActive())) {
            throw new IllegalArgumentException("Recipe is inactive");
        }
        RecipeItem anchor = recipe.getItems().stream()
                .filter(recipeItem -> recipeItem.getItem().getId().equals(request.getAnchorItemId()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "anchor item does not belong to the recipe"));
        if (anchor.getItem().getType() != ItemType.INGREDIENT) {
            throw new IllegalArgumentException("anchor item must be an ingredient of the recipe");
        }
        if (recipe.getYieldQuantity() == null) {
            throw new IllegalArgumentException("Cannot estimate finished units without a reference yield");
        }
        EffectiveYield yield = effectiveYield(recipe);
        BigDecimal factor = request.getAnchorQuantity()
                .divide(anchor.getQuantity(), 6, RoundingMode.HALF_UP);
        BigDecimal pots = factor.multiply(yield.yieldPerBatch()).setScale(0, RoundingMode.DOWN);

        List<ProductionSimulationItemResponse> items = recipe.getItems().stream()
                .map(recipeItem -> recipeItem.getItem().getType() == ItemType.PACKAGING
                        ? buildLine(recipeItem, recipeItem.getQuantity().multiply(pots))
                        : buildLine(recipeItem, recipeItem.getQuantity().multiply(factor)))
                .toList();

        ProductionSimulationResponse response = new ProductionSimulationResponse();
        response.setRecipeId(recipe.getId());
        response.setRecipeName(recipe.getName());
        response.setOutputItemId(recipe.getOutputItem().getId());
        response.setOutputItemName(recipe.getOutputItem().getName());
        response.setQuantity(pots);
        response.setItems(items);
        response.setAnchorItemId(anchor.getItem().getId());
        response.setAnchorItemName(anchor.getItem().getName());
        response.setAnchorQuantity(request.getAnchorQuantity());
        response.setBatchPercentage(factor.multiply(new BigDecimal("100")));
        if (!yield.fromHistory()) {
            response.setPlanningNote(
                    "Rendimento estimado pelo cadastro da receita, ainda sem histórico de produções.");
        }
        applyOverheadAndFlags(response, pots);
        return response;
    }

    /**
     * Output-driven planning never guesses ingredient quantities for recipes without a reference yield.
     * Stock shortages are informational; no stock change is performed.
     */
    private ProductionSimulationResponse simulateByTarget(ProductionSimulationRequest request) {
        BigDecimal planned = request.getPlannedFinishedQuantity();
        if (planned == null || planned.signum() <= 0 || planned.stripTrailingZeros().scale() > 0) {
            throw new IllegalArgumentException("plannedFinishedQuantity must be a positive whole number");
        }
        Recipe recipe = recipeRepository.findById(request.getRecipeId())
                .orElseThrow(() -> new NoSuchElementException("Recipe not found"));
        if (!Boolean.TRUE.equals(recipe.getActive())) {
            throw new IllegalArgumentException("Recipe is inactive");
        }

        boolean knownYield = recipe.getYieldQuantity() != null;
        EffectiveYield yield = effectiveYield(recipe);
        List<ProductionSimulationItemResponse> lines = recipe.getItems().stream()
                .filter(line -> knownYield || line.getItem().getType() == ItemType.PACKAGING)
                .map(line -> simulateItemForTarget(line, planned, yield.yieldPerBatch()))
                .toList();

        ProductionSimulationResponse response = new ProductionSimulationResponse();
        response.setRecipeId(recipe.getId());
        response.setRecipeName(recipe.getName());
        response.setOutputItemId(recipe.getOutputItem().getId());
        response.setOutputItemName(recipe.getOutputItem().getName());
        response.setQuantity(planned);
        response.setItems(lines);
        response.setPlanningNote(knownYield
                ? (yield.fromHistory() ? null
                        : "Rendimento estimado pelo cadastro da receita, ainda sem histórico de produções.")
                : "Rendimento desconhecido: ingredientes e custos correspondentes não podem ser estimados. Apenas embalagens foram planejadas.");
        applyOverheadAndFlags(response, planned);
        return response;
    }

    private ProductionSimulationItemResponse simulateItemForTarget(
            RecipeItem recipeItem, BigDecimal finishedQuantity, BigDecimal referenceYield
    ) {
        BigDecimal usable = recipeItem.getItem().getType() == ItemType.PACKAGING
                ? recipeItem.getQuantity().multiply(finishedQuantity)
                : recipeItem.getQuantity().multiply(finishedQuantity)
                    .divide(referenceYield, 6, RoundingMode.HALF_UP);
        return buildLine(recipeItem, usable);
    }

    private ProductionSimulationItemResponse simulateInputItem(RecipeItem recipeItem, BigDecimal supplied, BigDecimal factor) {
        BigDecimal required = recipeItem.getQuantity().multiply(factor);
        BigDecimal excess = supplied.subtract(required).max(BigDecimal.ZERO);
        BigDecimal missing = required.subtract(supplied).max(BigDecimal.ZERO);
        ProductionSimulationItemResponse response = new ProductionSimulationItemResponse();
        response.setItemId(recipeItem.getItem().getId());
        response.setItemName(recipeItem.getItem().getName());
        response.setItemType(ProductionSimulationItemResponse.ItemTypeEnum.INGREDIENT);
        response.setRequiredQuantity(required);
        response.setUsableQuantity(supplied);
        response.setLossQuantity(excess);
        response.setYieldPercentage(BigDecimal.ONE);
        response.setCurrentStock(supplied);
        response.setMissingQuantity(missing);
        applyCeilingPrice(response, recipeItem.getItem(), required);
        return response;
    }

    private ProductionSimulationItemResponse simulatePackagingItem(RecipeItem recipeItem, BigDecimal producedUnits) {
        return buildLine(recipeItem, recipeItem.getQuantity().multiply(producedUnits));
    }

    private ProductionSimulationItemResponse simulateItem(RecipeItem recipeItem, BigDecimal quantity, BigDecimal yieldPerBatch) {
        BigDecimal usableQuantity = recipeItem.getItem().getType() == ItemType.PACKAGING
                ? recipeItem.getQuantity().multiply(quantity)
                : recipeItem.getQuantity().multiply(quantity)
                    .divide(yieldPerBatch, 6, RoundingMode.HALF_UP);
        return buildLine(recipeItem, usableQuantity);
    }

    private void validateRequest(Long recipeId, BigDecimal quantity) {
        if (recipeId == null) {
            throw new IllegalArgumentException("recipeId is required");
        }

        if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("quantity must be greater than zero");
        }
    }
}
