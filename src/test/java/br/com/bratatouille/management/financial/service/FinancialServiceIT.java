package br.com.bratatouille.management.financial.service;

import br.com.bratatouille.management.auth.entity.AuthUser;
import br.com.bratatouille.management.auth.entity.UserRole;
import br.com.bratatouille.management.auth.repository.AuthUserRepository;
import br.com.bratatouille.management.generated.model.CashFlowEntryResponse;
import br.com.bratatouille.management.generated.model.CashFlowSummaryResponse;
import br.com.bratatouille.management.generated.model.OperationalCostCreateRequest;
import br.com.bratatouille.management.generated.model.OperationalCostSplitRequest;
import br.com.bratatouille.management.generated.model.PurchaseCreateRequest;
import br.com.bratatouille.management.generated.model.PurchaseItemRequest;
import br.com.bratatouille.management.generated.model.PurchaseConvertRequest;
import br.com.bratatouille.management.generated.model.PurchaseResponse;
import br.com.bratatouille.management.generated.model.PurchaseSplitRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.operationalCost.repository.OperationalCostRepository;
import br.com.bratatouille.management.operationalCost.service.OperationalCostService;
import br.com.bratatouille.management.partner.entity.Partner;
import br.com.bratatouille.management.partner.entity.PartnerRole;
import br.com.bratatouille.management.partner.repository.PartnerRepository;
import br.com.bratatouille.management.generated.model.FinancialSummaryResponse;
import br.com.bratatouille.management.generated.model.ProductionCreateRequest;
import br.com.bratatouille.management.production.service.ProductionService;
import br.com.bratatouille.management.purchase.repository.PurchaseRepository;
import br.com.bratatouille.management.purchase.service.PurchaseService;
import br.com.bratatouille.management.recipe.domain.ItemQuantityData;
import br.com.bratatouille.management.recipe.entity.Recipe;
import br.com.bratatouille.management.recipe.repository.RecipeRepository;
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
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class FinancialServiceIT {

    @Autowired
    private FinancialService financialService;

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private OperationalCostService operationalCostService;

    @Autowired
    private PartnerRepository partnerRepository;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private PurchaseRepository purchaseRepository;

    @Autowired
    private OperationalCostRepository operationalCostRepository;

    @Autowired
    private ProductionService productionService;

    @Autowired
    private RecipeRepository recipeRepository;

    @Autowired
    private AuthUserRepository authUserRepository;

    @Test
    void getCashFlowByPeriodReturnsOpeningBalanceEntriesAndClosingBalance() {
        LocalDate startDate = LocalDate.of(2026, 8, 1);
        LocalDate endDate = LocalDate.of(2026, 8, 31);

        Partner payer = savePartner("Cash Flow Partner");
        Item flour = saveItem("Flour");

        seedPurchase(LocalDate.of(2026, 7, 28), payer, flour, new BigDecimal("40.00"));
        seedPurchase(startDate.plusDays(1), payer, flour, new BigDecimal("120.00"));
        seedOperationalCost(startDate.plusDays(1), payer, new BigDecimal("35.00"));

        CashFlowSummaryResponse summary = financialService.getCashFlowByPeriod(startDate, endDate);

        assertEquals(startDate, summary.getStartDate());
        assertEquals(endDate, summary.getEndDate());
        assertEquals(new BigDecimal("-40.00"), summary.getOpeningBalance());
        assertEquals(0, new BigDecimal("0.00").compareTo(summary.getTotalIn()));
        assertEquals(new BigDecimal("155.00"), summary.getTotalOut());
        assertEquals(new BigDecimal("-195.00"), summary.getClosingBalance());

        assertEquals(2, summary.getEntries().size());
        assertEquals(1, summary.getEntries().stream().filter(entry -> entry.getType() == CashFlowEntryResponse.TypeEnum.PURCHASE).count());
        assertEquals(1, summary.getEntries().stream().filter(entry -> entry.getType() == CashFlowEntryResponse.TypeEnum.OPERATIONAL_COST).count());

        CashFlowEntryResponse firstEntry = summary.getEntries().get(0);
        CashFlowEntryResponse secondEntry = summary.getEntries().get(1);

        assertEquals(0, new BigDecimal("-40.00").subtract(firstEntry.getAmount()).compareTo(firstEntry.getBalanceAfter()));
        assertEquals(0, firstEntry.getBalanceAfter().subtract(secondEntry.getAmount()).compareTo(secondEntry.getBalanceAfter()));

        CashFlowEntryResponse purchaseEntry = summary.getEntries().stream()
                .filter(entry -> entry.getType() == CashFlowEntryResponse.TypeEnum.PURCHASE)
                .findFirst()
                .orElseThrow();
        CashFlowEntryResponse costEntry = summary.getEntries().stream()
                .filter(entry -> entry.getType() == CashFlowEntryResponse.TypeEnum.OPERATIONAL_COST)
                .findFirst()
                .orElseThrow();

        assertEquals(new BigDecimal("120.00"), purchaseEntry.getAmount());
        assertEquals(new BigDecimal("35.00"), costEntry.getAmount());
    }

    @Test
    void getFinancialSummaryByPeriodIncludesProductionCostsWithoutDoubleCounting() {
        LocalDate startDate = LocalDate.of(2026, 1, 1);
        LocalDate endDate = LocalDate.of(2027, 12, 31);

        FinancialSummaryResponse before = financialService.getFinancialSummaryByPeriod(startDate, endDate);

        AuthUser productionAdmin = authUserRepository.save(
                new AuthUser("production-cost-admin", "hash", UserRole.ADMIN));
        Partner payer = new Partner(
                "Production Cost Partner",
                true,
                new BigDecimal("0.00"),
                LocalDateTime.of(2026, 8, 4, 10, 0),
                Set.of(PartnerRole.ADMIN)
        );
        payer.associateAuthUser(productionAdmin);
        payer = partnerRepository.save(payer);
        Item flour = saveItem("Production Flour");
        Item cake = itemRepository.save(new Item(
                "Production Cake",
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        // 10.000 g for R$ 20.00 -> unit cost R$ 2.00/g.
        seedPurchaseWithQuantity(LocalDate.of(2026, 8, 4), payer, flour, new BigDecimal("10.000"), new BigDecimal("20.00"));

        Recipe recipe = recipeRepository.save(Recipe.create(
                "Production cost recipe",
                cake,
                List.of(new ItemQuantityData(flour, new BigDecimal("2.000"), BigDecimal.ONE))
        ));

        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(recipe.getId());
        request.setProducedQuantity(new BigDecimal("2.000"));

        // Consumes 4.000 g -> production total cost R$ 8.00.
        productionService.create(request);

        FinancialSummaryResponse after = financialService.getFinancialSummaryByPeriod(startDate, endDate);

        BigDecimal productionDelta = after.getTotalProductionCosts().subtract(before.getTotalProductionCosts());
        assertEquals(0, new BigDecimal("8.00").compareTo(productionDelta));

        // The purchase counts once in totalSpent; the production cost must not
        // be added on top of it (the inputs were already counted when bought).
        BigDecimal spentDelta = after.getTotalSpent().subtract(before.getTotalSpent());
        assertEquals(0, new BigDecimal("20.00").compareTo(spentDelta));
    }

    @Test
    void getBalancesIncludesActivePartnerWithoutMovementsAtZero() {
        // PurchaseService only accepts a payer partner associated with an
        // active ADMIN dashboard user, so the payer needs the association.
        AuthUser payerAdmin = authUserRepository.save(
                new AuthUser("balance-payer-admin", "hash", UserRole.ADMIN));
        Partner payer = new Partner(
                "Balance Payer",
                true,
                new BigDecimal("0.00"),
                LocalDateTime.of(2026, 8, 4, 10, 0),
                Set.of(PartnerRole.ADMIN)
        );
        payer.associateAuthUser(payerAdmin);
        final Partner savedPayer = partnerRepository.save(payer);
        // Split partners are validated by PurchaseService too.
        AuthUser splitAdmin = authUserRepository.save(
                new AuthUser("balance-split-admin", "hash", UserRole.ADMIN));
        Partner splitPartnerEntity = new Partner(
                "Balance Split Partner",
                true,
                new BigDecimal("0.00"),
                LocalDateTime.of(2026, 8, 4, 10, 0),
                Set.of(PartnerRole.ADMIN)
        );
        splitPartnerEntity.associateAuthUser(splitAdmin);
        final Partner splitPartner = partnerRepository.save(splitPartnerEntity);
        Partner idlePartner = savePartner("Balance Idle Partner");
        Item flour = saveItem("Balance Flour");

        // Payer pays 100.00; the split partner owes 100% of it.
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.PARTNER);
        request.setPaidByPartnerId(savedPayer.getId());
        request.setPurchaseDate(LocalDate.of(2026, 8, 4));
        request.setSupplier("Balance supplier");

        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(flour.getId());
        purchaseItem.setQuantity(new BigDecimal("3.000"));
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(new BigDecimal("100.00"));
        request.setItems(List.of(purchaseItem));

        PurchaseSplitRequest split = new PurchaseSplitRequest();
        split.setPartnerId(splitPartner.getId());
        split.setPercentage(new BigDecimal("100.00"));

        PurchaseResponse created = purchaseService.create(request);
        convertToSplit(created.getId(), savedPayer.getId(), List.of(split));

        var balances = financialService.getBalances();
        var payerBalance = balances.stream().filter(b -> b.getPartnerId().equals(savedPayer.getId())).findFirst().orElseThrow();
        var splitBalance = balances.stream().filter(b -> b.getPartnerId().equals(splitPartner.getId())).findFirst().orElseThrow();
        var idleBalance = balances.stream().filter(b -> b.getPartnerId().equals(idlePartner.getId())).findFirst().orElseThrow();

        assertEquals(new BigDecimal("100.00"), payerBalance.getBalance());
        assertEquals(new BigDecimal("-100.00"), splitBalance.getBalance());
        assertEquals(0, BigDecimal.ZERO.compareTo(idleBalance.getBalance()));

        // Pix settlement is unaffected by zero balances: only the real debtor pays.
        var settlement = financialService.getPixSettlement();
        assertEquals(1, settlement.stream()
                .filter(t -> t.getFromPartnerId().equals(splitPartner.getId())
                        && t.getToPartnerId().equals(savedPayer.getId()))
                .count());
        assertEquals(0, settlement.stream()
                .filter(t -> t.getFromPartnerId().equals(idlePartner.getId())
                        || t.getToPartnerId().equals(idlePartner.getId()))
                .count());

        // The period summary also lists the idle partner, with zeroes.
        FinancialSummaryResponse summary = financialService.getFinancialSummaryByPeriod(
                LocalDate.of(2026, 1, 1), LocalDate.of(2027, 12, 31));
        var idleSummary = summary.getPartners().stream()
                .filter(p -> p.getPartnerId().equals(idlePartner.getId()))
                .findFirst().orElseThrow();
        assertEquals(0, BigDecimal.ZERO.compareTo(idleSummary.getTotalPaid()));
        assertEquals(0, BigDecimal.ZERO.compareTo(idleSummary.getTotalOwed()));
    }

    @Test
    void companyPaidPurchaseMovesNoPartnerBalanceButCountsInTotals() {
        LocalDate startDate = LocalDate.of(2026, 9, 1);
        LocalDate endDate = LocalDate.of(2026, 9, 30);

        // PurchaseService validates payer and split partners: both need an
        // associated active ADMIN dashboard user.
        Partner partnerA = saveEligiblePartner("Company Rule Partner A", "company-rule-a-admin");
        Partner partnerB = saveEligiblePartner("Company Rule Partner B", "company-rule-b-admin");
        Item flour = saveItem("Company Rule Flour");

        FinancialSummaryResponse before = financialService.getFinancialSummaryByPeriod(startDate, endDate);

        // Company purchase: R$ 90.00 paid by Bratatouille itself. The payload
        // carries a split naming partner A — the company cash rule (Thiago,
        // 2026-12-09) ignores it for balances: company money never enters the
        // partner settlement, by design.
        seedCompanyPurchase(LocalDate.of(2026, 9, 10), partnerA, flour, new BigDecimal("90.00"));
        // Partner purchase: B pays R$ 50.00, split 100% to A.
        seedPartnerPurchaseSplittingTo(LocalDate.of(2026, 9, 11), partnerB, partnerA, flour, new BigDecimal("50.00"));

        // Must not throw: with the company purchase excluded from balances,
        // the settlement assertion (credits == debits) holds.
        FinancialSummaryResponse after = financialService.getFinancialSummaryByPeriod(startDate, endDate);

        // The company spend stays visible in the totals.
        assertEquals(0, new BigDecimal("140.00").compareTo(
                after.getTotalPurchases().subtract(before.getTotalPurchases())));
        assertEquals(0, new BigDecimal("140.00").compareTo(
                after.getTotalSpent().subtract(before.getTotalSpent())));

        var summaryA = after.getPartners().stream()
                .filter(p -> p.getPartnerId().equals(partnerA.getId()))
                .findFirst().orElseThrow();
        var summaryB = after.getPartners().stream()
                .filter(p -> p.getPartnerId().equals(partnerB.getId()))
                .findFirst().orElseThrow();

        // A owes only the partner purchase's R$ 50.00 — the company purchase's
        // split added no debit; B is creditor of exactly R$ 50.00.
        assertEquals(new BigDecimal("50.00"), summaryA.getTotalOwed());
        assertEquals(0, BigDecimal.ZERO.compareTo(summaryA.getTotalPaid()));
        assertEquals(new BigDecimal("-50.00"), summaryA.getBalance());
        assertEquals(new BigDecimal("50.00"), summaryB.getTotalPaid());
        assertEquals(0, BigDecimal.ZERO.compareTo(summaryB.getTotalOwed()));
        assertEquals(new BigDecimal("50.00"), summaryB.getBalance());

        // Settlement between A and B contains only the partner purchase.
        var transfers = after.getPixSettlement().stream()
                .filter(t -> t.getFromPartnerId().equals(partnerA.getId())
                        || t.getToPartnerId().equals(partnerA.getId())
                        || t.getFromPartnerId().equals(partnerB.getId())
                        || t.getToPartnerId().equals(partnerB.getId()))
                .toList();
        assertEquals(1, transfers.size());
        assertEquals(partnerA.getId(), transfers.get(0).getFromPartnerId());
        assertEquals(partnerB.getId(), transfers.get(0).getToPartnerId());
        assertEquals(new BigDecimal("50.00"), transfers.get(0).getAmount());
    }

    @Test
    void getCashFlowByPeriodRejectsInvalidPeriod() {
        LocalDate startDate = LocalDate.of(2026, 8, 31);
        LocalDate endDate = LocalDate.of(2026, 8, 1);

        assertThrows(IllegalArgumentException.class, () -> financialService.getCashFlowByPeriod(startDate, endDate));
    }

    private Partner savePartner(String name) {
        return partnerRepository.save(new Partner(
                name,
                true,
                new BigDecimal("0.00"),
                LocalDateTime.of(2026, 8, 4, 10, 0),
                Set.of(PartnerRole.ADMIN)
        ));
    }

    private Item saveItem(String name) {
        return itemRepository.save(new Item(
                name,
                ItemType.INGREDIENT,
                UnitType.G,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));
    }

    private void seedPurchase(LocalDate purchaseDate, Partner paidBy, Item item, BigDecimal totalValue) {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPaidByPartnerId(paidBy.getId());
        request.setPurchaseDate(purchaseDate);
        request.setSupplier("Cash flow supplier");
        request.setNote("cash flow seed");

        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(new BigDecimal("3.000"));
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(totalValue);
        request.setItems(List.of(purchaseItem));

        PurchaseSplitRequest split = new PurchaseSplitRequest();
        split.setPartnerId(paidBy.getId());
        split.setPercentage(new BigDecimal("100.00"));

        PurchaseResponse created = purchaseService.create(request);
        convertToSplit(created.getId(), paidBy.getId(), List.of(split));
    }

    private void seedPurchaseWithQuantity(LocalDate purchaseDate, Partner paidBy, Item item, BigDecimal quantity, BigDecimal totalValue) {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.PARTNER);
        request.setPaidByPartnerId(paidBy.getId());
        request.setPurchaseDate(purchaseDate);
        request.setSupplier("Production cost supplier");

        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(quantity);
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(totalValue);
        request.setItems(List.of(purchaseItem));

        PurchaseSplitRequest split = new PurchaseSplitRequest();
        split.setPartnerId(paidBy.getId());
        split.setPercentage(new BigDecimal("100.00"));

        PurchaseResponse created = purchaseService.create(request);
        convertToSplit(created.getId(), paidBy.getId(), List.of(split));
    }

    private Partner saveEligiblePartner(String name, String username) {
        AuthUser admin = authUserRepository.save(new AuthUser(username, "hash", UserRole.ADMIN));
        Partner partner = new Partner(
                name,
                true,
                new BigDecimal("0.00"),
                LocalDateTime.of(2026, 8, 4, 10, 0),
                Set.of(PartnerRole.ADMIN)
        );
        partner.associateAuthUser(admin);
        return partnerRepository.save(partner);
    }

    private void seedCompanyPurchase(LocalDate purchaseDate, Partner splitPartner, Item item, BigDecimal totalValue) {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE);
        request.setPurchaseDate(purchaseDate);
        request.setSupplier("Company rule supplier");

        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(new BigDecimal("3.000"));
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(totalValue);
        request.setItems(List.of(purchaseItem));

        // PR-B: a company purchase never has splits — it is born settled by
        // the company itself and never enters the partner settlement.
        purchaseService.create(request);
    }

    private void seedPartnerPurchaseSplittingTo(LocalDate purchaseDate, Partner payer, Partner splitPartner, Item item, BigDecimal totalValue) {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.PARTNER);
        request.setPaidByPartnerId(payer.getId());
        request.setPurchaseDate(purchaseDate);
        request.setSupplier("Company rule supplier");

        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(new BigDecimal("3.000"));
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(totalValue);
        request.setItems(List.of(purchaseItem));

        PurchaseSplitRequest split = new PurchaseSplitRequest();
        split.setPartnerId(splitPartner.getId());
        split.setPercentage(new BigDecimal("100.00"));

        PurchaseResponse created = purchaseService.create(request);
        convertToSplit(created.getId(), payer.getId(), List.of(split));
    }

    // PR-B: a partner purchase is born as a pending reimbursement; the
    // settled state these seeds need is reached through the conversion,
    // exactly like the real flow.
    private void convertToSplit(Long purchaseId, Long convertedByPartnerId, List<PurchaseSplitRequest> splits) {
        PurchaseConvertRequest convert = new PurchaseConvertRequest();
        convert.setConvertedByPartnerId(convertedByPartnerId);
        convert.setSplits(splits);
        purchaseService.convertToSplit(purchaseId, convert);
    }

    private void seedOperationalCost(LocalDate costDate, Partner paidBy, BigDecimal amount) {
        OperationalCostCreateRequest request = new OperationalCostCreateRequest();
        request.setCostDate(costDate);
        request.setCategory(OperationalCostCreateRequest.CategoryEnum.FIXED);
        request.setPaidByPartnerId(paidBy.getId());
        request.setAmount(amount);
        request.setDescription("cash flow seed");

        OperationalCostSplitRequest split = new OperationalCostSplitRequest();
        split.setPartnerId(paidBy.getId());
        split.setAmount(amount);
        request.setSplits(List.of(split));

        operationalCostService.create(request);
    }
}
