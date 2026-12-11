package br.com.bratatouille.management.financialClosing.service;

import br.com.bratatouille.management.cost.service.OverheadRateService;
import br.com.bratatouille.management.generated.model.FinancialSummaryResponse;
import br.com.bratatouille.management.generated.model.OperationalCostCreateRequest;
import br.com.bratatouille.management.generated.model.OperationalCostSplitRequest;
import br.com.bratatouille.management.generated.model.ProductionCreateRequest;
import br.com.bratatouille.management.generated.model.PurchaseCreateRequest;
import br.com.bratatouille.management.generated.model.PurchaseItemRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.operationalCost.service.OperationalCostService;
import br.com.bratatouille.management.partner.entity.Partner;
import br.com.bratatouille.management.partner.entity.PartnerRole;
import br.com.bratatouille.management.partner.repository.PartnerRepository;
import br.com.bratatouille.management.production.entity.Production;
import br.com.bratatouille.management.production.repository.ProductionRepository;
import br.com.bratatouille.management.production.service.ProductionService;
import br.com.bratatouille.management.purchase.service.PurchaseService;
import br.com.bratatouille.management.recipe.domain.ItemQuantityData;
import br.com.bratatouille.management.recipe.entity.Recipe;
import br.com.bratatouille.management.recipe.repository.RecipeRepository;
import br.com.bratatouille.management.sales.domain.SalesOrderItemData;
import br.com.bratatouille.management.sales.entity.SalesCustomerType;
import br.com.bratatouille.management.sales.entity.SalesOrder;
import br.com.bratatouille.management.sales.entity.SalesPaymentStatus;
import br.com.bratatouille.management.sales.repository.SalesOrderRepository;
import br.com.bratatouille.management.financialClosing.entity.FinancialClosing;
import br.com.bratatouille.management.financialClosing.repository.FinancialClosingRepository;
import br.com.bratatouille.management.stockLot.entity.StockLot;
import br.com.bratatouille.management.stockLot.repository.StockLotRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PR-B rules 2 and 5 (package section 9, tests 6, 7, 12) plus the ADENDO
 * item 1: at closing, the month's general costs are spread over the pots
 * produced; a month without production allocates nothing and pushes
 * nothing forward; snapshots carry the new fields and old snapshots stay
 * readable; the automatic monthly closing fires once per month.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class FinancialClosingPrbIT {

    @Autowired
    private FinancialClosingService financialClosingService;

    @Autowired
    private MonthlyClosingScheduler monthlyClosingScheduler;

    @Autowired
    private OverheadRateService overheadRateService;

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private ProductionService productionService;

    @Autowired
    private OperationalCostService operationalCostService;

    @Autowired
    private PartnerRepository partnerRepository;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private RecipeRepository recipeRepository;

    @Autowired
    private ProductionRepository productionRepository;

    @Autowired
    private SalesOrderRepository salesOrderRepository;

    @Autowired
    private FinancialClosingRepository financialClosingRepository;

    @Autowired
    private StockLotRepository stockLotRepository;

    private Partner partner(String name) {
        return partnerRepository.save(new Partner(
                name, true, new BigDecimal("25.00"),
                LocalDateTime.of(2026, 8, 1, 10, 0), Set.of(PartnerRole.ADMIN)));
    }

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
        request.setSupplier("Closing PR-B supplier");
        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(new BigDecimal(quantity));
        purchaseItem.setUnit(unit);
        purchaseItem.setTotalValue(new BigDecimal(totalValue));
        request.setItems(List.of(purchaseItem));
        purchaseService.create(request);
    }

    private void operationalCost(Partner payer, String amount, LocalDate date) {
        OperationalCostCreateRequest request = new OperationalCostCreateRequest();
        request.setCostDate(date);
        request.setCategory(OperationalCostCreateRequest.CategoryEnum.FIXED);
        request.setPaidByPartnerId(payer.getId());
        request.setAmount(new BigDecimal(amount));
        request.setDescription("Closing PR-B general cost");
        OperationalCostSplitRequest split = new OperationalCostSplitRequest();
        split.setPartnerId(payer.getId());
        split.setAmount(new BigDecimal(amount));
        request.setSplits(List.of(split));
        operationalCostService.create(request);
    }

    private Long produce(Recipe recipe, String quantity) {
        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(recipe.getId());
        request.setProducedQuantity(new BigDecimal(quantity));
        return productionService.create(request).getId();
    }

    // Test 6 (9.6): R$ 375.00 of general costs over 500 pots = R$ 0.75 per
    // pot; the jam pot goes from R$ 5.62 to R$ 6.37, lot included.
    @Test
    void closingAllocatesGeneralCostsOverThePotsProduced() {
        YearMonth month = YearMonth.now();
        LocalDate first = month.atDay(1);
        Partner payer = partner("Closing Partner");

        Item melon = item("Closing melon", ItemType.INGREDIENT, UnitType.G);
        Item sugar = item("Closing sugar", ItemType.INGREDIENT, UnitType.G);
        Item potAndLid = item("Closing pot", ItemType.PACKAGING, UnitType.UN);
        Item label = item("Closing label", ItemType.PACKAGING, UnitType.UN);
        Item seal = item("Closing seal", ItemType.PACKAGING, UnitType.UN);
        Item jam = item("Closing jam", ItemType.FINISHED_PRODUCT, UnitType.UN);
        Item flour = item("Closing flour", ItemType.INGREDIENT, UnitType.G);
        Item bread = item("Closing bread", ItemType.FINISHED_PRODUCT, UnitType.UN);

        buy(melon, "10000", PurchaseItemRequest.UnitEnum.G, "200.00", first);
        buy(melon, "10000", PurchaseItemRequest.UnitEnum.G, "260.00", first);
        buy(sugar, "8000", PurchaseItemRequest.UnitEnum.G, "40.00", first);
        buy(potAndLid, "100", PurchaseItemRequest.UnitEnum.UN, "210.00", first);
        buy(label, "100", PurchaseItemRequest.UnitEnum.UN, "35.00", first);
        buy(seal, "100", PurchaseItemRequest.UnitEnum.UN, "25.00", first);
        buy(flour, "4000", PurchaseItemRequest.UnitEnum.G, "4.00", first);

        Recipe jamRecipe = recipeRepository.save(Recipe.create("Closing jam recipe", jam, new BigDecimal("100"),
                List.of(
                        new ItemQuantityData(melon, new BigDecimal("12000"), BigDecimal.ONE),
                        new ItemQuantityData(sugar, new BigDecimal("8000"), BigDecimal.ONE),
                        new ItemQuantityData(potAndLid, BigDecimal.ONE, BigDecimal.ONE),
                        new ItemQuantityData(label, BigDecimal.ONE, BigDecimal.ONE),
                        new ItemQuantityData(seal, BigDecimal.ONE, BigDecimal.ONE))));
        Recipe breadRecipe = recipeRepository.save(Recipe.create("Closing bread recipe", bread, new BigDecimal("1"),
                List.of(new ItemQuantityData(flour, new BigDecimal("10"), BigDecimal.ONE))));

        Long jamProduction = produce(jamRecipe, "100");
        produce(breadRecipe, "400");
        operationalCost(payer, "375.00", first.plusDays(2));

        financialClosingService.closePeriod(first, month.atEndOfMonth());

        Production jamEntity = productionRepository.findById(jamProduction).orElseThrow();
        assertEquals(0, new BigDecimal("75.00").compareTo(jamEntity.getAllocatedOverheadCost()));
        assertEquals(0, new BigDecimal("6.37").compareTo(jamEntity.getRealUnitCost()));
        assertEquals(0, new BigDecimal("562.00").compareTo(jamEntity.getTotalCost()));

        StockLot jamLot = stockLotRepository.findByProductionId(jamProduction).orElseThrow();
        assertEquals(0, new BigDecimal("6.370000").compareTo(jamLot.getUnitPrice()));
        assertEquals(0, new BigDecimal("637.00").compareTo(jamLot.remainingValue()));
    }

    // Test 7 (9.7): a month without production allocates nothing and the
    // general costs do not leak into the next month's rate.
    @Test
    void monthWithoutProductionAllocatesNothingAndPushesNothingForward() {
        Partner payer = partner("Empty Month Partner");
        operationalCost(payer, "150.00", LocalDate.of(2026, 8, 10));

        Long closingId = financialClosingService.closePeriod(
                LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 31));

        FinancialSummaryResponse closed = financialClosingService.getClosedSummary(closingId);
        assertEquals(0, new BigDecimal("-150.00").compareTo(closed.getTotalResult()));
        assertEquals(0, BigDecimal.ZERO.compareTo(overheadRateService.findMonthlyRate(
                LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30))));
        assertTrue(productionRepository.findAll().stream()
                .allMatch(p -> p.getAllocatedOverheadCost() == null));
    }

    // Test 12 (9.12): the snapshot carries the new fields, and a snapshot
    // written before them still reads back.
    @Test
    void snapshotCarriesNewFieldsAndOldSnapshotsStayReadable() {
        Item product = item("Snapshot product", ItemType.FINISHED_PRODUCT, UnitType.UN);
        Item input = item("Snapshot input", ItemType.INGREDIENT, UnitType.G);
        SalesOrder order = SalesOrder.create(
                LocalDate.of(2026, 7, 10), SalesCustomerType.PJ, "Client", "c@example.com",
                "11999999999", "01001000", "Street", "1", "Center", "SP", "Sao Paulo", null, null,
                List.of(new SalesOrderItemData(product, new BigDecimal("10"),
                        new BigDecimal("50.00"), new BigDecimal("50.00"), new BigDecimal("50.00"),
                        BigDecimal.ZERO, false)));
        order.updatePayment(SalesPaymentStatus.APPROVED, null, null, null, null, null, null,
                LocalDateTime.of(2026, 7, 10, 12, 0));
        salesOrderRepository.save(order);
        buy(input, "1000", PurchaseItemRequest.UnitEnum.G, "200.00", LocalDate.of(2026, 7, 5));

        Long closingId = financialClosingService.closePeriod(
                LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31));
        FinancialSummaryResponse closed = financialClosingService.getClosedSummary(closingId);
        assertEquals(0, new BigDecimal("500.00").compareTo(closed.getTotalRevenue()));
        assertEquals(0, new BigDecimal("300.00").compareTo(closed.getTotalResult()));

        String oldJson = "{\"startDate\":\"2026-06-01\",\"endDate\":\"2026-06-30\","
                + "\"totalPurchases\":10.00,\"totalOperationalCosts\":0,\"totalSpent\":10.00,"
                + "\"totalProductionCosts\":0,\"partners\":[]}";
        FinancialClosing oldClosing = financialClosingRepository.save(new FinancialClosing(
                LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30), oldJson));
        FinancialSummaryResponse old = financialClosingService.getClosedSummary(oldClosing.getId());
        assertEquals(0, new BigDecimal("10.00").compareTo(old.getTotalPurchases()));
        assertNull(old.getTotalRevenue());
    }

    // ADENDO item 1: the automatic closing closes the previous month once,
    // with no manual step, and never duplicates it.
    @Test
    void automaticClosingClosesPreviousMonthOnce() {
        assertTrue(monthlyClosingScheduler.closeMonthIfOpen(YearMonth.of(2026, 5)));
        assertTrue(financialClosingRepository
                .existsOverlapping(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 31)));
        assertFalse(monthlyClosingScheduler.closeMonthIfOpen(YearMonth.of(2026, 5)));
    }
}
