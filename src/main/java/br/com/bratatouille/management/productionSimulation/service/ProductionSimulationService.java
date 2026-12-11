package br.com.bratatouille.management.productionSimulation.service;

import br.com.bratatouille.management.generated.model.ProductionSimulationItemResponse;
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
        BigDecimal required = recipeItem.getItem().getType() == ItemType.PACKAGING
                ? recipeItem.getQuantity().multiply(finishedQuantity)
                : recipeItem.getQuantity().multiply(finishedQuantity)
                    .divide(referenceYield, 6, RoundingMode.HALF_UP);
        BigDecimal currentStock = stockRepository.findByItemId(recipeItem.getItem().getId())
                .map(Stock::getQuantity).orElse(BigDecimal.ZERO);
        ProductionSimulationItemResponse line = new ProductionSimulationItemResponse();
        line.setItemId(recipeItem.getItem().getId());
        line.setItemName(recipeItem.getItem().getName());
        line.setItemType(recipeItem.getItem().getType() == ItemType.PACKAGING
                ? ProductionSimulationItemResponse.ItemTypeEnum.PACKAGING
                : ProductionSimulationItemResponse.ItemTypeEnum.INGREDIENT);
        line.setRequiredQuantity(required);
        line.setUsableQuantity(required);
        line.setLossQuantity(BigDecimal.ZERO);
        line.setYieldPercentage(BigDecimal.ONE);
        line.setCurrentStock(currentStock);
        line.setMissingQuantity(required.subtract(currentStock).max(BigDecimal.ZERO));
        applyCeilingPrice(line, recipeItem.getItem(), required);
        return line;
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
        BigDecimal required = recipeItem.getQuantity().multiply(producedUnits);
        BigDecimal currentStock = stockRepository.findByItemId(recipeItem.getItem().getId())
                .map(Stock::getQuantity).orElse(BigDecimal.ZERO);
        ProductionSimulationItemResponse response = new ProductionSimulationItemResponse();
        response.setItemId(recipeItem.getItem().getId());
        response.setItemName(recipeItem.getItem().getName());
        response.setItemType(ProductionSimulationItemResponse.ItemTypeEnum.PACKAGING);
        response.setRequiredQuantity(required);
        response.setUsableQuantity(required);
        response.setLossQuantity(BigDecimal.ZERO);
        response.setYieldPercentage(BigDecimal.ONE);
        response.setCurrentStock(currentStock);
        response.setMissingQuantity(required.subtract(currentStock).max(BigDecimal.ZERO));
        applyCeilingPrice(response, recipeItem.getItem(), required);
        return response;
    }

    private ProductionSimulationItemResponse simulateItem(RecipeItem recipeItem, BigDecimal quantity, BigDecimal yieldPerBatch) {
        BigDecimal usableQuantity = recipeItem.getItem().getType() == ItemType.PACKAGING
                ? recipeItem.getQuantity().multiply(quantity)
                : recipeItem.getQuantity().multiply(quantity)
                    .divide(yieldPerBatch, 6, RoundingMode.HALF_UP);

        BigDecimal requiredQuantity = usableQuantity.divide(
                BigDecimal.ONE,
                6,
                RoundingMode.HALF_UP
        );

        BigDecimal lossQuantity = requiredQuantity.subtract(usableQuantity);

        Stock stock = stockRepository.findByItemId(recipeItem.getItem().getId()).orElse(null);

        BigDecimal currentStock = stock == null ? BigDecimal.ZERO : stock.getQuantity();

        BigDecimal missing = requiredQuantity.subtract(currentStock).max(BigDecimal.ZERO);

        ProductionSimulationItemResponse response = new ProductionSimulationItemResponse();

        response.setItemId(recipeItem.getItem().getId());
        response.setItemName(recipeItem.getItem().getName());
        response.setItemType(recipeItem.getItem().getType() == ItemType.PACKAGING
                ? ProductionSimulationItemResponse.ItemTypeEnum.PACKAGING
                : ProductionSimulationItemResponse.ItemTypeEnum.INGREDIENT);
        response.setRequiredQuantity(requiredQuantity);
        response.setUsableQuantity(usableQuantity);
        response.setLossQuantity(lossQuantity);
        response.setYieldPercentage(BigDecimal.ONE);
        response.setCurrentStock(currentStock);
        response.setMissingQuantity(missing);
        applyCeilingPrice(response, recipeItem.getItem(), requiredQuantity);

        return response;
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
