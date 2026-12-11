package br.com.bratatouille.management.productionSimulation.service;

import br.com.bratatouille.management.generated.model.OperationalCostCreateRequest;
import br.com.bratatouille.management.generated.model.OperationalCostSplitRequest;
import br.com.bratatouille.management.generated.model.ProductionCreateRequest;
import br.com.bratatouille.management.generated.model.ProductionSimulationItemResponse;
import br.com.bratatouille.management.generated.model.ProductionSimulationResponse;
import br.com.bratatouille.management.generated.model.PurchaseCreateRequest;
import br.com.bratatouille.management.generated.model.PurchaseItemRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.cost.service.OverheadRateService;
import br.com.bratatouille.management.operationalCost.service.OperationalCostService;
import br.com.bratatouille.management.partner.entity.Partner;
import br.com.bratatouille.management.partner.entity.PartnerRole;
import br.com.bratatouille.management.partner.repository.PartnerRepository;
import br.com.bratatouille.management.production.repository.ProductionRepository;
import br.com.bratatouille.management.production.service.ProductionService;
import br.com.bratatouille.management.purchase.service.PurchaseService;
import br.com.bratatouille.management.recipe.domain.ItemQuantityData;
import br.com.bratatouille.management.recipe.entity.Recipe;
import br.com.bratatouille.management.recipe.repository.RecipeRepository;
import br.com.bratatouille.management.stock.entity.Stock;
import br.com.bratatouille.management.stock.repository.StockRepository;
import br.com.bratatouille.management.stockLot.repository.StockLotRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PR-B rule 3 (package section 9, tests 8, 9 and 10): the simulation is a
 * ceiling estimate — highest price ever paid per item, the month's general
 * costs as an explicit line, the worst yield ever observed — and it never
 * persists or moves anything.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ProductionSimulationPrbIT {

    @Autowired
    private ProductionSimulationService simulationService;

    @Autowired
    private ProductionService productionService;

    @Autowired
    private OverheadRateService overheadRateService;

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private OperationalCostService operationalCostService;

    @Autowired
    private PartnerRepository partnerRepository;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private RecipeRepository recipeRepository;

    @Autowired
    private StockRepository stockRepository;

    @Autowired
    private StockLotRepository stockLotRepository;

    @Autowired
    private ProductionRepository productionRepository;

    private Item item(String name, ItemType type, UnitType unit) {
        return itemRepository.save(new Item(
                name, type, unit,
                new BigDecimal("1.000"), new BigDecimal("1.000"),
                new BigDecimal("18.50"), new BigDecimal("24.90")));
    }

    private void buy(Item item, String quantity, PurchaseItemRequest.UnitEnum unit,
                     String totalValue, LocalDate date) {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE);
        request.setPurchaseDate(date);
        request.setSupplier("Simulation PR-B supplier");
        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(new BigDecimal(quantity));
        purchaseItem.setUnit(unit);
        purchaseItem.setTotalValue(new BigDecimal(totalValue));
        request.setItems(List.of(purchaseItem));
        purchaseService.create(request);
    }

    private ProductionSimulationItemResponse line(ProductionSimulationResponse response, Item item) {
        return response.getItems().stream()
                .filter(l -> l.getItemId().equals(item.getId()))
                .findFirst().orElseThrow();
    }

    // Test 9 (9.9): melon bought at R$ 20 and R$ 26 — the simulation prices
    // it at R$ 26 (R$ 312.00 for the batch) while the real production cost
    // was R$ 252.00: the estimate is a ceiling above the real cost.
    @Test
    void simulationPricesItemsAtTheHighestPriceEverPaid() {
        Item melon = item("Ceiling melon", ItemType.INGREDIENT, UnitType.G);
        Item jam = item("Ceiling jam", ItemType.FINISHED_PRODUCT, UnitType.UN);
        LocalDate date = LocalDate.of(2026, 12, 1);
        buy(melon, "10000", PurchaseItemRequest.UnitEnum.G, "200.00", date);
        buy(melon, "10000", PurchaseItemRequest.UnitEnum.G, "260.00", date);

        Recipe recipe = recipeRepository.save(Recipe.create("Ceiling recipe", jam, new BigDecimal("100"),
                List.of(new ItemQuantityData(melon, new BigDecimal("12000"), BigDecimal.ONE))));

        ProductionSimulationResponse simulation = simulationService.simulate(recipe.getId(), new BigDecimal("100"));
        ProductionSimulationItemResponse melonLine = line(simulation, melon);
        assertEquals(0, new BigDecimal("0.026000").compareTo(melonLine.getUnitCost()));
        assertEquals(0, new BigDecimal("312.00").compareTo(melonLine.getTotalCost()));
        assertEquals(Boolean.TRUE, simulation.getCeilingEstimate());
        assertEquals(Boolean.FALSE, simulation.getEstimateIncomplete());

        ProductionCreateRequest production = new ProductionCreateRequest();
        production.setRecipeId(recipe.getId());
        production.setProducedQuantity(new BigDecimal("100"));
        var produced = productionService.create(production);
        var melonProduced = produced.getItems().stream()
                .filter(l -> l.getItemId().equals(melon.getId())).findFirst().orElseThrow();
        assertEquals(0, new BigDecimal("252.00").compareTo(melonProduced.getTotalCost()));
        assertTrue(simulation.getEstimatedTotalCost().compareTo(new BigDecimal("252.00")) > 0);
    }

    // Test 10 (9.10): an item that was never bought has no price reference —
    // flagged, never shown as zero cost.
    @Test
    void itemNeverBoughtIsFlaggedWithoutPriceReference() {
        Item mystery = item("Mystery input", ItemType.INGREDIENT, UnitType.G);
        Item output = item("Mystery product", ItemType.FINISHED_PRODUCT, UnitType.UN);
        stockRepository.save(new Stock(mystery, new BigDecimal("1000")));

        Recipe recipe = recipeRepository.save(Recipe.create("Mystery recipe", output, new BigDecimal("10"),
                List.of(new ItemQuantityData(mystery, new BigDecimal("500"), BigDecimal.ONE))));

        ProductionSimulationResponse simulation = simulationService.simulate(recipe.getId(), new BigDecimal("10"));
        ProductionSimulationItemResponse mysteryLine = line(simulation, mystery);
        assertEquals(Boolean.TRUE, mysteryLine.getNoPriceReference());
        assertNull(mysteryLine.getUnitCost());
        assertEquals(Boolean.TRUE, simulation.getEstimateIncomplete());
    }

    // Test 8 (9.8): the simulation shows the estimated general-costs line
    // and does not change any recorded cost, lot or stock.
    @Test
    void simulationShowsEstimatedGeneralCostsAndPersistsNothing() {
        Partner payer = partnerRepository.save(new Partner(
                "Simulation Partner", true, new BigDecimal("25.00"),
                LocalDateTime.of(2026, 8, 1, 10, 0), Set.of(PartnerRole.ADMIN)));
        Item flour = item("Simulation flour", ItemType.INGREDIENT, UnitType.G);
        Item cake = item("Simulation cake", ItemType.FINISHED_PRODUCT, UnitType.UN);
        buy(flour, "10000", PurchaseItemRequest.UnitEnum.G, "100.00", LocalDate.now());

        Recipe recipe = recipeRepository.save(Recipe.create("Simulation recipe", cake, new BigDecimal("100"),
                List.of(new ItemQuantityData(flour, new BigDecimal("1000"), BigDecimal.ONE))));

        ProductionCreateRequest production = new ProductionCreateRequest();
        production.setRecipeId(recipe.getId());
        production.setProducedQuantity(new BigDecimal("100"));
        productionService.create(production);

        OperationalCostCreateRequest cost = new OperationalCostCreateRequest();
        cost.setCostDate(LocalDate.now());
        cost.setCategory(OperationalCostCreateRequest.CategoryEnum.FIXED);
        cost.setPaidByPartnerId(payer.getId());
        cost.setAmount(new BigDecimal("375.00"));
        cost.setDescription("Simulation general cost");
        OperationalCostSplitRequest split = new OperationalCostSplitRequest();
        split.setPartnerId(payer.getId());
        split.setAmount(new BigDecimal("375.00"));
        cost.setSplits(List.of(split));
        operationalCostService.create(cost);

        long lotsBefore = stockLotRepository.count();
        long productionsBefore = productionRepository.count();
        BigDecimal stockBefore = stockRepository.findByItemId(flour.getId()).orElseThrow().getQuantity();

        // The simulation must price the general-costs line at the current
        // estimated rate per pot (this month: R$ 375.00 of general costs over
        // the pots produced). The exact rate depends on the month's totals,
        // which the shared test database accumulates across classes, so the
        // expected value is read from the same rate the system would show.
        BigDecimal rate = overheadRateService.findEstimatedRate(LocalDate.now());
        assertTrue(rate.compareTo(BigDecimal.ZERO) > 0);
        ProductionSimulationResponse simulation = simulationService.simulate(recipe.getId(), new BigDecimal("10"));
        BigDecimal expectedOverhead = br.com.bratatouille.management.common.util.MoneyUtils
                .normalize(rate.multiply(new BigDecimal("10")));
        assertEquals(0, expectedOverhead.compareTo(simulation.getEstimatedOverheadCost()));

        assertEquals(lotsBefore, stockLotRepository.count());
        assertEquals(productionsBefore, productionRepository.count());
        assertEquals(0, stockBefore.compareTo(
                stockRepository.findByItemId(flour.getId()).orElseThrow().getQuantity()));
    }

    // Rule 3.5: with production history, the simulation plans by the worst
    // yield ever observed, not the nominal one.
    @Test
    void simulationUsesTheWorstYieldEverObserved() {
        Item melon = item("Yield melon", ItemType.INGREDIENT, UnitType.G);
        Item jam = item("Yield jam", ItemType.FINISHED_PRODUCT, UnitType.UN);
        buy(melon, "24000", PurchaseItemRequest.UnitEnum.G, "480.00", LocalDate.of(2026, 12, 1));

        Recipe recipe = recipeRepository.save(Recipe.create("Yield recipe", jam, new BigDecimal("100"),
                List.of(new ItemQuantityData(melon, new BigDecimal("12000"), BigDecimal.ONE))));

        // One real batch yielded only 80 pots instead of the nominal 100:
        // a full batch (12000 g) was consumed for 80 pots.
        ProductionCreateRequest production = new ProductionCreateRequest();
        production.setRecipeId(recipe.getId());
        production.setProducedQuantity(new BigDecimal("80"));
        br.com.bratatouille.management.generated.model.ProductionConsumedItemRequest consumed =
                new br.com.bratatouille.management.generated.model.ProductionConsumedItemRequest();
        consumed.setItemId(melon.getId());
        consumed.setQuantity(new BigDecimal("12000"));
        production.setItems(List.of(consumed));
        productionService.create(production);

        // Planning 80 pots must now consume a full batch (12000 g), not the
        // 9600 g the nominal yield would suggest.
        ProductionSimulationResponse simulation = simulationService.simulate(recipe.getId(), new BigDecimal("80"));
        assertEquals(0, new BigDecimal("12000").compareTo(line(simulation, melon).getRequiredQuantity()));
    }
}
