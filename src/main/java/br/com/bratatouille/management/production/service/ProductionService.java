package br.com.bratatouille.management.production.service;

import br.com.bratatouille.management.common.util.MoneyUtils;
import br.com.bratatouille.management.financialClosing.service.FinancialClosingValidationService;
import br.com.bratatouille.management.generated.model.ProductionCreateRequest;
import br.com.bratatouille.management.generated.model.ProductionResponse;
import br.com.bratatouille.management.production.domain.ProductionItemData;
import br.com.bratatouille.management.production.entity.Production;
import br.com.bratatouille.management.production.mapper.ProductionMapper;
import br.com.bratatouille.management.production.repository.ProductionRepository;
import br.com.bratatouille.management.cost.service.CostService;
import br.com.bratatouille.management.recipe.entity.Recipe;
import br.com.bratatouille.management.recipe.entity.RecipeItem;
import br.com.bratatouille.management.recipe.repository.RecipeRepository;
import br.com.bratatouille.management.stock.entity.Stock;
import br.com.bratatouille.management.stock.repository.StockRepository;
import br.com.bratatouille.management.stock.service.StockService;
import br.com.bratatouille.management.stockLot.domain.LotConsumptionResult;
import br.com.bratatouille.management.stockLot.entity.StockLotConsumptionSource;
import br.com.bratatouille.management.stockLot.service.StockLotService;
import org.springframework.stereotype.Service;
import br.com.bratatouille.management.lot.entity.Lot;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.NoSuchElementException;

@Service
public class ProductionService {

    private final ProductionRepository productionRepository;
    private final RecipeRepository recipeRepository;
    private final ProductionMapper productionMapper;
    private final CostService costService;
    private final StockRepository stockRepository;
    private final StockService stockService;
    private final FinancialClosingValidationService closingValidationService;
    private final StockLotService stockLotService;
    private final TastingPotService tastingPotService;

    public ProductionService(
            ProductionRepository productionRepository,
            RecipeRepository recipeRepository,
            ProductionMapper productionMapper,
            CostService costService,
            StockRepository stockRepository,
            StockService stockService,
            FinancialClosingValidationService closingValidationService,
            StockLotService stockLotService,
            TastingPotService tastingPotService
    ) {
        this.productionRepository = productionRepository;
        this.recipeRepository = recipeRepository;
        this.productionMapper = productionMapper;
        this.costService = costService;
        this.stockRepository = stockRepository;
        this.stockService = stockService;
        this.closingValidationService = closingValidationService;
        this.stockLotService = stockLotService;
        this.tastingPotService = tastingPotService;
    }

    @Transactional
    public ProductionResponse create(ProductionCreateRequest request) {
        validate(request);

        LocalDate productionDate = LocalDate.now();
        closingValidationService.validateNotClosed(productionDate);

        Recipe recipe = recipeRepository.findById(request.getRecipeId())
                .orElseThrow(() -> new NoSuchElementException("Recipe not found"));

        if (!Boolean.TRUE.equals(recipe.getActive())) {
            throw new IllegalArgumentException("Recipe is inactive");
        }

        BigDecimal producedQuantity = request.getProducedQuantity();

        List<ProductionItemData> itemsData = buildProductionItems(recipe, request, producedQuantity);

        BigDecimal totalCost = itemsData.stream()
                .map(ProductionItemData::totalCost)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        Production production = Production.create(
                recipe,
                productionDate,
                producedQuantity,
                totalCost,
                itemsData
        );

        Production saved = productionRepository.save(production);

        // PR-B rule 1: the real cost of the production is the sum of the lot
        // drains — oldest lots first, at the prices really paid for them.
        // Each consumed item records which lots it drained and what each
        // drain cost. When lots do not cover an item, the item is flagged
        // cost-incomplete instead of silently costing the rest as zero.
        saved.getItems().forEach(productionItem -> {
            LotConsumptionResult result = stockLotService.consume(
                    productionItem.getItem(),
                    productionItem.getConsumedQuantity(),
                    StockLotConsumptionSource.PRODUCTION,
                    saved.getId(),
                    productionItem.getId()
            );
            productionItem.recordLotCost(
                    result.unitCost(),
                    result.totalValue(),
                    !result.complete()
            );
        });
        saved.recalculateCostsFromItems();
        Production costed = productionRepository.save(saved);

        itemsData.forEach(itemData -> stockService.removeForProduction(
                itemData.item(),
                itemData.consumedQuantity(),
                costed.getId()
        ));

        stockService.addFromProduction(
                recipe.getOutputItem(),
                producedQuantity,
                costed.getId()
        );

        // The output is born as a production lot at its direct cost; the
        // month closing later adds the general-costs share to this lot.
        stockLotService.createProductionLot(costed);

        // Tasting pots (degustação) are registered last and touch nothing
        // else: no stock, no lot, no cost, no money — only their own
        // tracking ledger (see TastingPotService).
        int tastingPotsQuantity = tastingPotsQuantityOf(request);
        tastingPotService.registerFromProduction(costed, tastingPotsQuantity);

        ProductionResponse response = productionMapper.toResponse(costed);
        response.setTastingPotsQuantity((long) tastingPotsQuantity);

        return response;
    }

    @Transactional(readOnly = true)
    public List<ProductionResponse> findAll() {
        List<Production> productions = productionRepository.findAllWithDetails();

        java.util.Map<Long, Long> tastingTotals = tastingPotService.totalsForProductions(
                productions.stream().map(Production::getId).toList());

        return productions.stream()
                .map(production -> {
                    ProductionResponse response = productionMapper.toResponse(production);
                    response.setTastingPotsQuantity(
                            tastingTotals.getOrDefault(production.getId(), 0L));
                    return response;
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public ProductionResponse findById(Long id) {
        Production production = productionRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new NoSuchElementException("Production not found"));

        ProductionResponse response = productionMapper.toResponse(production);
        response.setTastingPotsQuantity(tastingPotService.totalForProduction(id));

        return response;
    }

    private int tastingPotsQuantityOf(ProductionCreateRequest request) {
        Long quantity = request.getTastingPotsQuantity();

        if (quantity == null) {
            return 0;
        }

        if (quantity > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("tastingPotsQuantity is too large");
        }

        return quantity.intValue();
    }

    private List<ProductionItemData> buildProductionItems(
            Recipe recipe, ProductionCreateRequest request, BigDecimal producedQuantity
    ) {
        java.util.Map<Long, BigDecimal> supplied = new java.util.HashMap<>();
        if (request.getItems() != null) {
            request.getItems().forEach(input -> {
                if (input.getItemId() == null || input.getQuantity() == null
                        || input.getQuantity().compareTo(BigDecimal.ZERO) <= 0) {
                    throw new IllegalArgumentException("Every consumed item needs an id and positive quantity");
                }
                if (supplied.putIfAbsent(input.getItemId(), input.getQuantity()) != null) {
                    throw new IllegalArgumentException("Duplicated consumed item: " + input.getItemId());
                }
            });
        }

        java.util.Set<Long> recipeItemIds = recipe.getItems().stream()
                .map(item -> item.getItem().getId())
                .collect(java.util.stream.Collectors.toSet());
        if (!recipeItemIds.containsAll(supplied.keySet())) {
            throw new IllegalArgumentException("Actual consumption includes items outside the recipe");
        }

        boolean manual = !supplied.isEmpty();
        if (!manual && recipe.getYieldQuantity() == null) {
            throw new IllegalArgumentException(
                    "Actual ingredient consumption is required when recipe yield is unknown");
        }
        return recipe.getItems().stream().map(item -> {
            boolean packaging = item.getItem().getType()
                    == br.com.bratatouille.management.item.entity.ItemType.PACKAGING;
            BigDecimal required = packaging
                    ? item.getQuantity().multiply(producedQuantity)
                    : recipe.getYieldQuantity() == null ? null
                    : item.getQuantity().multiply(producedQuantity)
                        .divide(recipe.getYieldQuantity(), 6, RoundingMode.HALF_UP);

            if (required != null) {
                // Calculated quantities live in scale-3 columns; force the scale
                // here instead of letting the database round on write.
                required = required.setScale(3, RoundingMode.HALF_UP);
            }

            BigDecimal actual = supplied.get(item.getItem().getId());
            if (packaging) {
                if (actual == null) {
                    actual = required;
                } else if (actual.compareTo(required) < 0) {
                    throw new IllegalArgumentException(
                            "Packaging consumption cannot be lower than finished units: "
                                    + item.getItem().getName());
                }
                if (actual.stripTrailingZeros().scale() > 0) {
                    throw new IllegalArgumentException("Packaging consumption must be whole units");
                }
            } else if (actual == null) {
                if (manual) {
                    throw new IllegalArgumentException("All recipe ingredients must be supplied");
                }
                actual = required;
            }
            return buildProductionItemData(item, actual);
        }).toList();
    }

    private ProductionItemData buildProductionItemData(RecipeItem recipeItem, BigDecimal consumedQuantity) {
        validateStock(recipeItem, consumedQuantity);
        // Costs start at zero here on purpose: they are recorded from the
        // real lot drains right after the production is saved (PR-B rule 1).
        // No average and no "cost or zero" lookup is used anymore.
        return new ProductionItemData(
                recipeItem.getItem(), consumedQuantity, consumedQuantity,
                BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO
        );
    }

    /**
     * The stock gate lives in production, not in the simulation: a real
     * production cannot start without the real stock it will consume.
     * The refusal names the item and exactly what is missing, so the
     * kitchen knows what to buy instead of guessing. An item without a
     * stock record counts as zero available.
     */
    private void validateStock(RecipeItem recipeItem, BigDecimal requiredQuantity) {
        BigDecimal available = stockRepository.findByItemId(recipeItem.getItem().getId())
                .map(Stock::getQuantity)
                .orElse(BigDecimal.ZERO);

        if (available.compareTo(requiredQuantity) < 0) {
            BigDecimal missing = requiredQuantity.subtract(available);
            throw new IllegalArgumentException(
                    "Insufficient stock for item: " + recipeItem.getItem().getName()
                            + " (required: " + plain(requiredQuantity)
                            + ", available: " + plain(available)
                            + ", missing: " + plain(missing) + ")");
        }
    }

    private String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private void validate(ProductionCreateRequest request) {
        if (request.getRecipeId() == null) {
            throw new IllegalArgumentException("recipeId is required");
        }

        if (request.getProducedQuantity() == null || request.getProducedQuantity().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("producedQuantity must be greater than zero");
        }
        if (request.getProducedQuantity().stripTrailingZeros().scale() > 0) {
            throw new IllegalArgumentException("producedQuantity must be whole units");
        }

        if (request.getTastingPotsQuantity() != null && request.getTastingPotsQuantity() < 0) {
            throw new IllegalArgumentException("tastingPotsQuantity cannot be negative");
        }
    }
}
