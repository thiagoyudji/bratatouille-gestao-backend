package br.com.bratatouille.management.financial.service;

import br.com.bratatouille.management.auth.entity.AuthUser;
import br.com.bratatouille.management.auth.entity.UserRole;
import br.com.bratatouille.management.auth.repository.AuthUserRepository;
import br.com.bratatouille.management.generated.model.CashFlowEntryResponse;
import br.com.bratatouille.management.generated.model.CashFlowSummaryResponse;
import br.com.bratatouille.management.generated.model.FinancialSummaryResponse;
import br.com.bratatouille.management.generated.model.OperationalCostCreateRequest;
import br.com.bratatouille.management.generated.model.OperationalCostSplitRequest;
import br.com.bratatouille.management.generated.model.ProductionCreateRequest;
import br.com.bratatouille.management.generated.model.PurchaseConvertRequest;
import br.com.bratatouille.management.generated.model.PurchaseCreateRequest;
import br.com.bratatouille.management.generated.model.PurchaseItemRequest;
import br.com.bratatouille.management.generated.model.PurchaseReimbursementRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.operationalCost.service.OperationalCostService;
import br.com.bratatouille.management.partner.entity.Partner;
import br.com.bratatouille.management.partner.entity.PartnerRole;
import br.com.bratatouille.management.partner.repository.PartnerRepository;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PR-B rule 5 (package section 9, tests 11, 13, 14, 15, 20): the month's
 * result is money in minus money out; pending reimbursements are shown as
 * information and never enter the settlement; the production cost never
 * counts twice.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class FinancialPrbIT {

    @Autowired
    private FinancialService financialService;

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private OperationalCostService operationalCostService;

    @Autowired
    private ProductionService productionService;

    @Autowired
    private PartnerRepository partnerRepository;

    @Autowired
    private AuthUserRepository authUserRepository;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private RecipeRepository recipeRepository;

    @Autowired
    private SalesOrderRepository salesOrderRepository;

    private Partner eligiblePartner(String name, String username) {
        AuthUser admin = authUserRepository.save(new AuthUser(username, "hash", UserRole.ADMIN));
        Partner partner = new Partner(
                name, true, new BigDecimal("25.00"),
                LocalDateTime.of(2026, 8, 1, 10, 0), Set.of(PartnerRole.ADMIN));
        partner.associateAuthUser(admin);
        return partnerRepository.save(partner);
    }

    private Item item(String name, ItemType type, UnitType unit) {
        return itemRepository.save(new Item(
                name, type, unit,
                new BigDecimal("1.000"), new BigDecimal("1.000"),
                new BigDecimal("18.50"), new BigDecimal("24.90")));
    }

    private void buy(Partner payer, Item item, String totalValue, LocalDate date) {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(payer == null
                ? PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE
                : PurchaseCreateRequest.PayerTypeEnum.PARTNER);
        if (payer != null) {
            request.setPaidByPartnerId(payer.getId());
        }
        request.setPurchaseDate(date);
        request.setSupplier("Financial PR-B supplier");
        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(new BigDecimal("1000"));
        purchaseItem.setUnit(item.getBaseUnit() == UnitType.UN
                ? PurchaseItemRequest.UnitEnum.UN : PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(new BigDecimal(totalValue));
        request.setItems(List.of(purchaseItem));
        purchaseService.create(request);
    }

    private Long buyReturningId(Partner payer, Item item, String totalValue, LocalDate date) {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(payer == null
                ? PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE
                : PurchaseCreateRequest.PayerTypeEnum.PARTNER);
        if (payer != null) {
            request.setPaidByPartnerId(payer.getId());
        }
        request.setPurchaseDate(date);
        request.setSupplier("Financial PR-B supplier");
        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(new BigDecimal("1000"));
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(new BigDecimal(totalValue));
        request.setItems(List.of(purchaseItem));
        return purchaseService.create(request).getId();
    }

    private void operationalCost(Partner payer, String amount, LocalDate date) {
        OperationalCostCreateRequest request = new OperationalCostCreateRequest();
        request.setCostDate(date);
        request.setCategory(OperationalCostCreateRequest.CategoryEnum.FIXED);
        request.setPaidByPartnerId(payer.getId());
        request.setAmount(new BigDecimal(amount));
        request.setDescription("PR-B general cost");
        OperationalCostSplitRequest split = new OperationalCostSplitRequest();
        split.setPartnerId(payer.getId());
        split.setAmount(new BigDecimal(amount));
        request.setSplits(List.of(split));
        operationalCostService.create(request);
    }

    private void sale(Item item, String unitPrice, String quantity, LocalDate date, boolean paid) {
        SalesOrder order = SalesOrder.create(
                date, SalesCustomerType.PJ, "Client", "client@example.com", "11999999999",
                "01001000", "Street", "1", "Center", "SP", "Sao Paulo", null, null,
                List.of(new SalesOrderItemData(item, new BigDecimal(quantity),
                        new BigDecimal(unitPrice), new BigDecimal(unitPrice), new BigDecimal(unitPrice),
                        BigDecimal.ZERO, false)));
        if (paid) {
            order.updatePayment(SalesPaymentStatus.APPROVED, null, null, null, null, null, null,
                    LocalDateTime.of(2026, 9, 10, 12, 0));
        }
        salesOrderRepository.save(order);
    }

    // Test 11 (9.11) + test 20 (9.20): the worked month example, and a month
    // with only pending purchases settles at zero without breaking.
    @Test
    void monthSummaryShowsResultAndPendingReimbursementsAsInformation() {
        LocalDate start = LocalDate.of(2026, 9, 1);
        LocalDate end = LocalDate.of(2026, 9, 30);
        Partner partnerA = eligiblePartner("Month Partner A", "prb-month-a");
        Item product = item("Month product", ItemType.FINISHED_PRODUCT, UnitType.UN);
        Item input = item("Month input", ItemType.INGREDIENT, UnitType.G);

        sale(product, "21.00", "100", LocalDate.of(2026, 9, 10), true);
        sale(product, "25.00", "20", LocalDate.of(2026, 9, 11), false);
        buy(partnerA, input, "700.00", LocalDate.of(2026, 9, 5));
        buy(null, input, "300.00", LocalDate.of(2026, 9, 6));
        operationalCost(partnerA, "150.00", LocalDate.of(2026, 9, 7));

        FinancialSummaryResponse summary = financialService.getFinancialSummaryByPeriod(start, end);

        assertEquals(0, new BigDecimal("2100.00").compareTo(summary.getTotalRevenue()));
        assertEquals(0, new BigDecimal("1000.00").compareTo(summary.getTotalPurchases()));
        assertEquals(0, new BigDecimal("300.00").compareTo(summary.getPurchasesPaidByCompany()));
        assertEquals(0, new BigDecimal("700.00").compareTo(summary.getPurchasesPaidByPartners()));
        assertEquals(0, new BigDecimal("150.00").compareTo(summary.getTotalOperationalCosts()));
        assertEquals(0, new BigDecimal("1150.00").compareTo(summary.getTotalSpent()));
        assertEquals(0, new BigDecimal("950.00").compareTo(summary.getTotalResult()));
        assertEquals(0, new BigDecimal("700.00").compareTo(summary.getTotalPendingReimbursements()));
        assertEquals(1, summary.getPendingReimbursements().size());

        // Settlement ignores the pending purchase: every balance is zero
        // and no Pix transfer is generated (test 20).
        var balances = financialService.getBalancesByPeriod(start, end);
        assertTrue(balances.stream().allMatch(b -> b.getBalance().compareTo(BigDecimal.ZERO) == 0));
        assertTrue(financialService.getPixSettlementByPeriod(start, end).isEmpty());
    }

    // Test 15 (9.15): a company purchase counts in the totals, never in the
    // balances, and never appears as a pending reimbursement.
    @Test
    void companyPurchaseCountsInTotalsButNeverInBalancesOrPending() {
        LocalDate start = LocalDate.of(2026, 8, 1);
        LocalDate end = LocalDate.of(2026, 8, 31);
        eligiblePartner("Company Totals Partner", "prb-company-totals");
        Item input = item("Company totals input", ItemType.INGREDIENT, UnitType.G);

        buy(null, input, "300.00", LocalDate.of(2026, 8, 10));

        FinancialSummaryResponse summary = financialService.getFinancialSummaryByPeriod(start, end);
        assertEquals(0, new BigDecimal("300.00").compareTo(summary.getPurchasesPaidByCompany()));
        assertEquals(0, new BigDecimal("0.00").compareTo(summary.getPurchasesPaidByPartners()));
        assertEquals(0, BigDecimal.ZERO.compareTo(summary.getTotalPendingReimbursements()));
        assertTrue(summary.getPendingReimbursements().isEmpty());
        assertTrue(financialService.getBalancesByPeriod(start, end).stream()
                .allMatch(b -> b.getBalance().compareTo(BigDecimal.ZERO) == 0));
    }

    // Test 13 (9.13): buying the inputs and producing in the same month
    // counts the money once. The production is recorded on today's date by
    // the system, so the month under analysis is the current one.
    @Test
    void productionCostIsNotCountedTwiceInTheMonthResult() {
        java.time.YearMonth month = java.time.YearMonth.now();
        LocalDate start = month.atDay(1);
        LocalDate end = month.atEndOfMonth();
        Item flour = item("Nouble flour", ItemType.INGREDIENT, UnitType.G);
        Item cake = item("Nouble cake", ItemType.FINISHED_PRODUCT, UnitType.UN);

        // 1000 g for R$ 562.00, all consumed by the production below.
        buy(null, flour, "562.00", start);
        Recipe recipe = recipeRepository.save(Recipe.create("Nouble recipe", cake, new BigDecimal("10"),
                List.of(new ItemQuantityData(flour, new BigDecimal("1000"), BigDecimal.ONE))));
        ProductionCreateRequest production = new ProductionCreateRequest();
        production.setRecipeId(recipe.getId());
        production.setProducedQuantity(new BigDecimal("10"));
        productionService.create(production);

        sale(cake, "100.00", "10", start, true);

        FinancialSummaryResponse summary = financialService.getFinancialSummaryByPeriod(start, end);
        assertEquals(0, new BigDecimal("562.00").compareTo(summary.getTotalProductionCosts()));
        assertEquals(0, new BigDecimal("562.00").compareTo(summary.getTotalSpent()));
        assertEquals(0, new BigDecimal("1000.00").compareTo(summary.getTotalRevenue()));
        assertEquals(0, new BigDecimal("438.00").compareTo(summary.getTotalResult()));
    }

    // Test 14 (9.14): repaying or converting a purchase does not change the
    // month's result — the money already left when the purchase happened.
    @Test
    void reimbursementAndConversionDoNotChangeTheMonthResult() {
        LocalDate start = LocalDate.of(2026, 11, 1);
        LocalDate end = LocalDate.of(2026, 11, 30);
        Partner partnerA = eligiblePartner("Result Partner A", "prb-result-a");
        Partner partnerB = eligiblePartner("Result Partner B", "prb-result-b");
        Item product = item("Result product", ItemType.FINISHED_PRODUCT, UnitType.UN);
        Item input = item("Result input", ItemType.INGREDIENT, UnitType.G);

        sale(product, "21.00", "100", LocalDate.of(2026, 11, 10), true);
        Long firstPurchase = buyReturningId(partnerA, input, "700.00", LocalDate.of(2026, 11, 5));
        Long secondPurchase = buyReturningId(partnerB, input, "400.00", LocalDate.of(2026, 11, 6));

        FinancialSummaryResponse before = financialService.getFinancialSummaryByPeriod(start, end);
        assertEquals(0, new BigDecimal("1000.00").compareTo(before.getTotalResult()));
        assertEquals(0, new BigDecimal("1100.00").compareTo(before.getTotalPendingReimbursements()));

        PurchaseReimbursementRequest reimbursement = new PurchaseReimbursementRequest();
        reimbursement.setAmount(new BigDecimal("700.00"));
        reimbursement.setReimbursementDate(LocalDate.of(2026, 11, 12));
        purchaseService.registerReimbursement(firstPurchase, reimbursement);

        PurchaseConvertRequest convert = new PurchaseConvertRequest();
        convert.setConvertedByPartnerId(partnerB.getId());
        br.com.bratatouille.management.generated.model.PurchaseSplitRequest splitA =
                new br.com.bratatouille.management.generated.model.PurchaseSplitRequest();
        splitA.setPartnerId(partnerA.getId());
        splitA.setPercentage(new BigDecimal("50.00"));
        br.com.bratatouille.management.generated.model.PurchaseSplitRequest splitB =
                new br.com.bratatouille.management.generated.model.PurchaseSplitRequest();
        splitB.setPartnerId(partnerB.getId());
        splitB.setPercentage(new BigDecimal("50.00"));
        convert.setSplits(List.of(splitA, splitB));
        purchaseService.convertToSplit(secondPurchase, convert);

        FinancialSummaryResponse after = financialService.getFinancialSummaryByPeriod(start, end);
        assertEquals(0, new BigDecimal("1000.00").compareTo(after.getTotalResult()));
        assertEquals(0, new BigDecimal("2100.00").compareTo(after.getTotalRevenue()));
        assertEquals(0, BigDecimal.ZERO.compareTo(after.getTotalPendingReimbursements()));
    }

    // Cash flow (rule 5.3): approved sales appear as money in, and the
    // opening balance carries them across months.
    @Test
    void cashFlowIncludesApprovedSalesAsMoneyIn() {
        LocalDate start = LocalDate.of(2026, 9, 1);
        LocalDate end = LocalDate.of(2026, 9, 30);
        Item product = item("Cash product", ItemType.FINISHED_PRODUCT, UnitType.UN);
        Item input = item("Cash input", ItemType.INGREDIENT, UnitType.G);

        sale(product, "10.00", "10", LocalDate.of(2026, 8, 15), true);
        sale(product, "21.00", "100", LocalDate.of(2026, 9, 10), true);
        buy(null, input, "300.00", LocalDate.of(2026, 9, 5));

        CashFlowSummaryResponse cashFlow = financialService.getCashFlowByPeriod(start, end);

        assertEquals(0, new BigDecimal("100.00").compareTo(cashFlow.getOpeningBalance()));
        assertTrue(cashFlow.getEntries().stream().anyMatch(e ->
                e.getType() == CashFlowEntryResponse.TypeEnum.SALE
                        && e.getDirection() == CashFlowEntryResponse.DirectionEnum.IN
                        && e.getAmount().compareTo(new BigDecimal("2100.00")) == 0));
        assertEquals(0, new BigDecimal("1900.00").compareTo(cashFlow.getClosingBalance()));
    }
}
