package br.com.bratatouille.management.stockLot.service;

import br.com.bratatouille.management.generated.model.ProductionResponse;
import br.com.bratatouille.management.generated.model.PurchaseCreateRequest;
import br.com.bratatouille.management.generated.model.PurchaseItemRequest;
import br.com.bratatouille.management.generated.model.ZeroCostEntryCreateRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.production.entity.Production;
import br.com.bratatouille.management.production.repository.ProductionRepository;
import br.com.bratatouille.management.generated.model.ProductionCreateRequest;
import br.com.bratatouille.management.production.service.ProductionService;
import br.com.bratatouille.management.purchase.service.PurchaseService;
import br.com.bratatouille.management.recipe.domain.ItemQuantityData;
import br.com.bratatouille.management.recipe.entity.Recipe;
import br.com.bratatouille.management.recipe.repository.RecipeRepository;
import br.com.bratatouille.management.stock.entity.Stock;
import br.com.bratatouille.management.stock.entry.service.ZeroCostEntryService;
import br.com.bratatouille.management.stock.repository.StockRepository;
import br.com.bratatouille.management.stock.service.StockService;
import br.com.bratatouille.management.stockLot.entity.StockLot;
import br.com.bratatouille.management.stockLot.entity.StockLotConsumption;
import br.com.bratatouille.management.stockLot.repository.StockLotConsumptionRepository;
import br.com.bratatouille.management.stockLot.repository.StockLotRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PR-B rules 1 and 2: stock is controlled in lots, consumption drains the
 * oldest lot first, and a production costs the sum of what it really drained.
 * Test numbers follow the approved worked examples of the instruction
 * package (section 9).
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class StockLotServiceIT {

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private ProductionService productionService;

    @Autowired
    private ZeroCostEntryService zeroCostEntryService;

    @Autowired
    private StockService stockService;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private RecipeRepository recipeRepository;

    @Autowired
    private StockRepository stockRepository;

    @Autowired
    private StockLotRepository stockLotRepository;

    @Autowired
    private StockLotConsumptionRepository consumptionRepository;

    @Autowired
    private ProductionRepository productionRepository;

    private Item item(String name, ItemType type, UnitType unit) {
        return itemRepository.save(new Item(
                name, type, unit,
                new BigDecimal("1.000"), new BigDecimal("1.000"),
                new BigDecimal("18.50"), new BigDecimal("24.90")));
    }

    private void buyCompany(Item item, String quantity, PurchaseItemRequest.UnitEnum unit,
                            String totalValue, LocalDate date) {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE);
        request.setPurchaseDate(date);
        request.setSupplier("PR-B supplier");
        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(new BigDecimal(quantity));
        purchaseItem.setUnit(unit);
        purchaseItem.setTotalValue(new BigDecimal(totalValue));
        request.setItems(List.of(purchaseItem));
        purchaseService.create(request);
    }

    private ProductionResponse produce(Recipe recipe, String quantity) {
        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(recipe.getId());
        request.setProducedQuantity(new BigDecimal(quantity));
        return productionService.create(request);
    }

    // Test 1 (package section 9.1): two melon lots, oldest drained first.
    @Test
    void productionDrainsOldestLotFirstAndCostsWhatItDrained() {
        Item melon = item("Melon", ItemType.INGREDIENT, UnitType.G);
        Item sugar = item("Sugar", ItemType.INGREDIENT, UnitType.G);
        Item potAndLid = item("Pot and lid", ItemType.PACKAGING, UnitType.UN);
        Item label = item("Label", ItemType.PACKAGING, UnitType.UN);
        Item seal = item("Seal", ItemType.PACKAGING, UnitType.UN);
        Item jam = item("Melon jam", ItemType.FINISHED_PRODUCT, UnitType.UN);

        LocalDate date = LocalDate.of(2026, 12, 1);
        buyCompany(melon, "10000", PurchaseItemRequest.UnitEnum.G, "200.00", date);
        buyCompany(melon, "10000", PurchaseItemRequest.UnitEnum.G, "260.00", date);
        buyCompany(sugar, "8000", PurchaseItemRequest.UnitEnum.G, "40.00", date);
        buyCompany(potAndLid, "100", PurchaseItemRequest.UnitEnum.UN, "210.00", date);
        buyCompany(label, "100", PurchaseItemRequest.UnitEnum.UN, "35.00", date);
        buyCompany(seal, "100", PurchaseItemRequest.UnitEnum.UN, "25.00", date);

        Recipe recipe = recipeRepository.save(Recipe.create("Melon jam recipe", jam, new BigDecimal("100"), List.of(
                new ItemQuantityData(melon, new BigDecimal("12000"), BigDecimal.ONE),
                new ItemQuantityData(sugar, new BigDecimal("8000"), BigDecimal.ONE),
                new ItemQuantityData(potAndLid, BigDecimal.ONE, BigDecimal.ONE),
                new ItemQuantityData(label, BigDecimal.ONE, BigDecimal.ONE),
                new ItemQuantityData(seal, BigDecimal.ONE, BigDecimal.ONE)
        )));

        ProductionResponse production = produce(recipe, "100");

        // Direct cost: 252.00 melon + 40.00 sugar + 210.00 + 35.00 + 25.00.
        assertEquals(0, new BigDecimal("562.00").compareTo(production.getTotalCost()));
        assertEquals(0, new BigDecimal("5.62").compareTo(production.getUnitCost()));
        assertEquals(Boolean.FALSE, production.getCostIncomplete());

        // 8 kg of the second melon lot remain.
        List<StockLot> melonLots = stockLotRepository
                .findByItemIdAndRemainingQuantityGreaterThanOrderByLotDateAscIdAsc(melon.getId(), BigDecimal.ZERO);
        assertEquals(1, melonLots.size());
        assertEquals(0, new BigDecimal("8000").compareTo(melonLots.get(0).getRemainingQuantity()));
        assertEquals(0, new BigDecimal("208.00").compareTo(melonLots.get(0).remainingValue()));

        // The melon consumption records carry exactly the drained value.
        BigDecimal melonDrained = consumptionRepository.findAll().stream()
                .filter(c -> c.getStockLot().getItem().getId().equals(melon.getId()))
                .map(StockLotConsumption::getTotalValue)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, new BigDecimal("252.00").compareTo(melonDrained));
    }

    // Test 2 (9.2): after the cheap lot ends, the next production pays the new price.
    @Test
    void productionAfterLotTurnoverPaysTheNewLotPrice() {
        Item milk = item("Milk powder", ItemType.INGREDIENT, UnitType.G);
        Item output = item("Milk sweet", ItemType.FINISHED_PRODUCT, UnitType.UN);
        LocalDate date = LocalDate.of(2026, 12, 1);

        buyCompany(milk, "1000", PurchaseItemRequest.UnitEnum.G, "10.00", date);
        Recipe recipe = recipeRepository.save(Recipe.create("Milk recipe", output, new BigDecimal("10"), List.of(
                new ItemQuantityData(milk, new BigDecimal("1000"), BigDecimal.ONE))));

        ProductionResponse first = produce(recipe, "10");
        assertEquals(0, new BigDecimal("10.00").compareTo(first.getTotalCost()));

        buyCompany(milk, "1000", PurchaseItemRequest.UnitEnum.G, "30.00", date.plusDays(1));
        ProductionResponse second = produce(recipe, "10");
        assertEquals(0, new BigDecimal("30.00").compareTo(second.getTotalCost()));
    }

    // Test 3 (9.3): two productions keep their own costs; a sale drains the
    // oldest production lot first.
    @Test
    void productionsKeepSeparateCostsAndSaleDrainsOldestProductionFirst() {
        Item base = item("Base input", ItemType.INGREDIENT, UnitType.G);
        Item output = item("Base product", ItemType.FINISHED_PRODUCT, UnitType.UN);
        LocalDate date = LocalDate.of(2026, 12, 1);

        buyCompany(base, "1000", PurchaseItemRequest.UnitEnum.G, "10.00", date);
        Recipe recipe = recipeRepository.save(Recipe.create("Base recipe", output, new BigDecimal("10"), List.of(
                new ItemQuantityData(base, new BigDecimal("1000"), BigDecimal.ONE))));

        ProductionResponse first = produce(recipe, "10");
        buyCompany(base, "1000", PurchaseItemRequest.UnitEnum.G, "30.00", date.plusDays(1));
        ProductionResponse second = produce(recipe, "10");

        Production firstEntity = productionRepository.findById(first.getId()).orElseThrow();
        Production secondEntity = productionRepository.findById(second.getId()).orElseThrow();
        assertEquals(0, new BigDecimal("10.00").compareTo(firstEntity.getTotalCost()));
        assertEquals(0, new BigDecimal("30.00").compareTo(secondEntity.getTotalCost()));

        stockService.removeForSale(output, new BigDecimal("10"), 4242L);

        StockLot firstLot = stockLotRepository.findByProductionId(first.getId()).orElseThrow();
        StockLot secondLot = stockLotRepository.findByProductionId(second.getId()).orElseThrow();
        assertEquals(0, BigDecimal.ZERO.compareTo(firstLot.getRemainingQuantity()));
        assertEquals(0, new BigDecimal("10").compareTo(secondLot.getRemainingQuantity()));
    }

    // Test 4 (9.4): a zero-cost lot drains at zero, in its turn.
    @Test
    void zeroCostLotDrainsAtZeroInItsTurn() {
        Item honey = item("Donated honey", ItemType.INGREDIENT, UnitType.G);
        Item output = item("Honey product", ItemType.FINISHED_PRODUCT, UnitType.UN);

        buyCompany(honey, "500", PurchaseItemRequest.UnitEnum.G, "10.00", LocalDate.of(2026, 1, 5));

        ZeroCostEntryCreateRequest entry = new ZeroCostEntryCreateRequest();
        entry.setItemId(honey.getId());
        entry.setQuantity(new BigDecimal("500"));
        entry.setReason(ZeroCostEntryCreateRequest.ReasonEnum.DONATION);
        zeroCostEntryService.create(entry);

        Recipe recipe = recipeRepository.save(Recipe.create("Honey recipe", output, new BigDecimal("5"), List.of(
                new ItemQuantityData(honey, new BigDecimal("500"), BigDecimal.ONE))));

        ProductionResponse first = produce(recipe, "5");
        assertEquals(0, new BigDecimal("10.00").compareTo(first.getTotalCost()));

        ProductionResponse second = produce(recipe, "5");
        assertEquals(0, new BigDecimal("0.00").compareTo(second.getTotalCost()));
        assertEquals(Boolean.FALSE, second.getCostIncomplete());

        StockLot zeroLot = stockLotRepository.findAll().stream()
                .filter(lot -> lot.getItem().getId().equals(honey.getId())
                        && lot.getUnitPrice().compareTo(BigDecimal.ZERO) == 0)
                .findFirst().orElseThrow();
        assertEquals(0, BigDecimal.ZERO.compareTo(zeroLot.getRemainingQuantity()));
    }

    // Test 5, production side (9.5): stock without lots is flagged, never
    // silently priced at zero.
    @Test
    void productionWithoutLotCoverageIsFlaggedCostIncomplete() {
        Item orphan = item("Orphan input", ItemType.INGREDIENT, UnitType.G);
        Item output = item("Orphan product", ItemType.FINISHED_PRODUCT, UnitType.UN);
        stockRepository.save(new Stock(orphan, new BigDecimal("1000")));

        Recipe recipe = recipeRepository.save(Recipe.create("Orphan recipe", output, new BigDecimal("5"), List.of(
                new ItemQuantityData(orphan, new BigDecimal("500"), BigDecimal.ONE))));

        ProductionResponse production = produce(recipe, "5");

        assertEquals(Boolean.TRUE, production.getCostIncomplete());
        assertTrue(production.getItems().stream()
                .anyMatch(line -> Boolean.TRUE.equals(line.getCostIncomplete())));
    }
}
