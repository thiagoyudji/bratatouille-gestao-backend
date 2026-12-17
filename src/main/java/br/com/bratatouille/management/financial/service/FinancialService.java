package br.com.bratatouille.management.financial.service;

import br.com.bratatouille.management.common.util.MoneyUtils;
import br.com.bratatouille.management.financial.domain.FinancialSettlementCalculator;
import br.com.bratatouille.management.financial.domain.PartnerBalance;
import br.com.bratatouille.management.financial.domain.PartnerBalanceAccumulator;
import br.com.bratatouille.management.financial.domain.PixTransfer;
import br.com.bratatouille.management.financial.mapper.FinancialMapper;
import br.com.bratatouille.management.generated.model.PartnerBalanceResponse;
import br.com.bratatouille.management.generated.model.PixSettlementResponse;
import br.com.bratatouille.management.financial.domain.PartnerFinancialSummaryAccumulator;
import br.com.bratatouille.management.generated.model.CashFlowEntryResponse;
import br.com.bratatouille.management.generated.model.CashFlowSummaryResponse;
import java.util.ArrayList;
import java.util.Comparator;
import br.com.bratatouille.management.generated.model.FinancialSummaryResponse;
import br.com.bratatouille.management.operationalCost.entity.OperationalCost;
import br.com.bratatouille.management.operationalCost.entity.OperationalCostSplit;
import br.com.bratatouille.management.operationalCost.repository.OperationalCostRepository;
import br.com.bratatouille.management.partner.entity.Partner;
import br.com.bratatouille.management.partner.repository.PartnerRepository;
import br.com.bratatouille.management.purchase.entity.Purchase;
import br.com.bratatouille.management.purchase.entity.PurchasePayerType;
import br.com.bratatouille.management.purchase.entity.PurchaseSplit;
import br.com.bratatouille.management.production.repository.ProductionRepository;
import br.com.bratatouille.management.purchase.repository.PurchaseRepository;
import br.com.bratatouille.management.sales.entity.SalesOrder;
import br.com.bratatouille.management.sales.entity.SalesPaymentStatus;
import br.com.bratatouille.management.sales.repository.SalesOrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class FinancialService {

    private final OperationalCostRepository operationalCostRepository;
    private final PurchaseRepository purchaseRepository;
    private final ProductionRepository productionRepository;
    private final PartnerRepository partnerRepository;
    private final FinancialMapper financialMapper;
    private final FinancialSettlementCalculator settlementCalculator;
    private final SalesOrderRepository salesOrderRepository;

    public FinancialService(
            PurchaseRepository purchaseRepository,
            OperationalCostRepository operationalCostRepository,
            ProductionRepository productionRepository,
            PartnerRepository partnerRepository,
            FinancialMapper financialMapper,
            FinancialSettlementCalculator settlementCalculator,
            SalesOrderRepository salesOrderRepository
    ) {
        this.purchaseRepository = purchaseRepository;
        this.operationalCostRepository = operationalCostRepository;
        this.productionRepository = productionRepository;
        this.partnerRepository = partnerRepository;
        this.financialMapper = financialMapper;
        this.settlementCalculator = settlementCalculator;
        this.salesOrderRepository = salesOrderRepository;
    }

    @Transactional(readOnly = true)
    public List<PartnerBalanceResponse> getBalances() {
        return calculateBalances(
                purchaseRepository.findAll(),
                operationalCostRepository.findAll()
        ).stream()
                .map(financialMapper::toBalanceResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<PixSettlementResponse> getPixSettlement() {
        List<PixTransfer> transfers = settlementCalculator.calculate(
                calculateBalances(
                        purchaseRepository.findAll(),
                        operationalCostRepository.findAll()
                )
        );

        return transfers.stream()
                .map(financialMapper::toPixSettlementResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<PartnerBalanceResponse> getBalancesByPeriod(LocalDate startDate, LocalDate endDate) {
        validatePeriod(startDate, endDate);

        return calculateBalances(
                purchaseRepository.findByPurchaseDateBetween(startDate, endDate),
                operationalCostRepository.findByCostDateBetween(startDate, endDate)
        ).stream()
                .map(financialMapper::toBalanceResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<PixSettlementResponse> getPixSettlementByPeriod(LocalDate startDate, LocalDate endDate) {
        validatePeriod(startDate, endDate);

        List<PixTransfer> transfers = settlementCalculator.calculate(
                calculateBalances(
                        purchaseRepository.findByPurchaseDateBetween(startDate, endDate),
                        operationalCostRepository.findByCostDateBetween(startDate, endDate)
                )
        );

        return transfers.stream()
                .map(financialMapper::toPixSettlementResponse)
                .toList();
    }

    private List<PartnerBalance> calculateBalances(
            List<Purchase> purchases,
            List<OperationalCost> operationalCosts
    ) {
        Map<Long, PartnerBalanceAccumulator> accumulators = new HashMap<>();

        // Every active partner shows in the balance view, even with no
        // movements in the period (balance 0.00). The Pix settlement
        // calculator ignores zero balances, so this does not change it.
        partnerRepository.findByActiveTrue().forEach(partner ->
                getOrCreateAccumulator(accumulators, partner)
        );

        purchases.forEach(purchase ->
                applyPurchaseToBalances(accumulators, purchase)
        );

        operationalCosts.forEach(operationalCost ->
                applyOperationalCostToBalances(accumulators, operationalCost)
        );

        return accumulators.values()
                .stream()
                .map(PartnerBalanceAccumulator::toBalance)
                .toList();
    }

    private void applyPurchaseToBalances(
            Map<Long, PartnerBalanceAccumulator> accumulators,
            Purchase purchase
    ) {
        // Company cash rule (Thiago, 2026-12-09): a purchase paid by
        // Bratatouille itself comes out of the company cash only. It never
        // generates partner debit/credit and never enters the settlement —
        // by design, not as an error. Splits sent in the payload are ignored
        // for balances (the company rule wins); the spend still counts in
        // totalPurchases/totalSpent, which are computed from all purchases.
        // This is also what scopes the settlement calculator's net-zero
        // assertion to partner-related balances only.
        if (purchase.getPayerType() == PurchasePayerType.BRATATOUILLE) {
            return;
        }

        // Reimbursement model (PR-B rule 5): the settlement only sees
        // purchases converted into a split. A pending purchase is a debt of
        // the company to the partner who paid — not a debt between partners —
        // and a reimbursed purchase is settled with the company. This is also
        // the input of the PR-A net-zero assertion: credits/debits are born
        // only from conversions, so the assertion keeps holding.
        if (!purchase.isSettledDivision()) {
            return;
        }

        if (purchase.getPaidBy() != null) {
            getOrCreateAccumulator(accumulators, purchase.getPaidBy())
                    .addCredit(purchase.getTotalAmount());
        }

        purchase.getSplits().forEach(split ->
                applySplitToBalances(accumulators, split)
        );
    }

    private void applySplitToBalances(
            Map<Long, PartnerBalanceAccumulator> accumulators,
            PurchaseSplit split
    ) {
        getOrCreateAccumulator(accumulators, split.getPartner())
                .addDebit(split.getOwedAmount());
    }

    private void applyOperationalCostToBalances(
            Map<Long, PartnerBalanceAccumulator> accumulators,
            OperationalCost operationalCost
    ) {
        // Company cash rule (same as purchases): a cost paid by
        // Bratatouille itself comes out of the company cash only. It never
        // generates partner credit and never enters the settlement.
        if (operationalCost.getPaidBy() == null) {
            return;
        }

        getOrCreateAccumulator(accumulators, operationalCost.getPaidBy())
                .addCredit(operationalCost.getAmount());

        operationalCost.getSplits().forEach(split ->
                applyOperationalCostSplitToBalances(accumulators, split)
        );
    }

    private void applyOperationalCostSplitToBalances(
            Map<Long, PartnerBalanceAccumulator> accumulators,
            OperationalCostSplit split
    ) {
        getOrCreateAccumulator(accumulators, split.getPartner())
                .addDebit(split.getOwedAmount());
    }

    private PartnerBalanceAccumulator getOrCreateAccumulator(
            Map<Long, PartnerBalanceAccumulator> accumulators,
            Partner partner
    ) {
        return accumulators.computeIfAbsent(
                partner.getId(),
                ignored -> new PartnerBalanceAccumulator(partner)
        );
    }

    private void validatePeriod(LocalDate startDate, LocalDate endDate) {
        if (startDate == null) {
            throw new IllegalArgumentException("startDate is required");
        }

        if (endDate == null) {
            throw new IllegalArgumentException("endDate is required");
        }

        if (startDate.isAfter(endDate)) {
            throw new IllegalArgumentException("startDate cannot be after endDate");
        }
    }

    @Transactional(readOnly = true)
    public FinancialSummaryResponse getFinancialSummaryByPeriod(LocalDate startDate, LocalDate endDate) {
        validatePeriod(startDate, endDate);

        List<Purchase> purchases = purchaseRepository.findByPurchaseDateBetween(startDate, endDate);
        List<OperationalCost> operationalCosts = operationalCostRepository.findByCostDateBetween(startDate, endDate);

        List<PartnerBalance> balances = calculateBalances(purchases, operationalCosts);

        List<PixTransfer> transfers = settlementCalculator.calculate(balances);

        BigDecimal totalPurchases = MoneyUtils.normalize(
                purchases.stream()
                        .map(Purchase::getTotalAmount)
                        .reduce(BigDecimal.ZERO, BigDecimal::add)
        );

        BigDecimal totalOperationalCosts = MoneyUtils.normalize(
                operationalCosts.stream()
                        .map(OperationalCost::getAmount)
                        .reduce(BigDecimal.ZERO, BigDecimal::add)
        );

        // Production cost is informational here: the inputs were already counted
        // as purchases when bought, so this total is NOT added to totalSpent
        // (that would double-count the same money). It exists so the cost of
        // what was produced in the period is visible in the Financeiro.
        BigDecimal totalProductionCosts = MoneyUtils.normalize(
                productionRepository.sumTotalCostByProductionDateBetween(startDate, endDate)
        );

        // Revenue (PR-B rule 4): approved sales of the period, from the same
        // source/query the sales report already uses. Pending sales never
        // count as revenue.
        BigDecimal totalRevenue = MoneyUtils.normalize(
                salesOrderRepository.sumTotalAmountBetween(startDate, endDate, SalesPaymentStatus.APPROVED)
        );

        BigDecimal totalSpent = MoneyUtils.normalize(totalPurchases.add(totalOperationalCosts));

        BigDecimal purchasesPaidByCompany = MoneyUtils.normalize(
                purchases.stream()
                        .filter(purchase -> purchase.getPayerType() == PurchasePayerType.BRATATOUILLE)
                        .map(Purchase::getTotalAmount)
                        .reduce(BigDecimal.ZERO, BigDecimal::add)
        );
        BigDecimal purchasesPaidByPartners = MoneyUtils.normalize(
                purchases.stream()
                        .filter(purchase -> purchase.getPayerType() == PurchasePayerType.PARTNER)
                        .map(Purchase::getTotalAmount)
                        .reduce(BigDecimal.ZERO, BigDecimal::add)
        );

        // What the company still owes partners at the end of the period:
        // every partner purchase up to endDate that is still pending, net of
        // the paybacks registered up to endDate.
        List<Purchase> pendingPurchases = purchaseRepository.findAll()
                .stream()
                .filter(purchase -> !purchase.getPurchaseDate().isAfter(endDate))
                .filter(Purchase::isPendingReimbursement)
                .filter(purchase -> purchase.getPendingReimbursementAmountAt(endDate)
                        .compareTo(BigDecimal.ZERO) > 0)
                .sorted(Comparator.comparing(Purchase::getPurchaseDate).thenComparing(Purchase::getId))
                .toList();
        BigDecimal totalPendingReimbursements = MoneyUtils.normalize(
                pendingPurchases.stream()
                        .map(purchase -> purchase.getPendingReimbursementAmountAt(endDate))
                        .reduce(BigDecimal.ZERO, BigDecimal::add)
        );

        FinancialSummaryResponse response = new FinancialSummaryResponse();

        response.setStartDate(startDate);
        response.setEndDate(endDate);
        response.setTotalRevenue(totalRevenue);
        response.setTotalPurchases(totalPurchases);
        response.setTotalOperationalCosts(totalOperationalCosts);
        response.setTotalSpent(totalSpent);
        // Result of the period: money in minus money out. Production costs
        // and the overhead allocation stay out of totalSpent on purpose —
        // the inputs were already counted when bought (no double count).
        // Reimbursements and conversions never change the result either:
        // the expense was the purchase, in its own month.
        response.setTotalResult(MoneyUtils.normalize(totalRevenue.subtract(totalSpent)));
        response.setTotalProductionCosts(totalProductionCosts);
        response.setPurchasesPaidByCompany(purchasesPaidByCompany);
        response.setPurchasesPaidByPartners(purchasesPaidByPartners);
        response.setTotalPendingReimbursements(totalPendingReimbursements);
        response.setPendingReimbursements(
                pendingPurchases.stream()
                        .map(purchase -> financialMapper.toPendingReimbursementResponse(purchase, endDate))
                        .toList()
        );

        response.setPartners(
                calculatePartnerSummaries(purchases, operationalCosts)
                        .stream()
                        .map(financialMapper::toPartnerSummaryResponse)
                        .toList()
        );

        response.setPixSettlement(
                transfers.stream()
                        .map(financialMapper::toPixSettlementResponse)
                        .toList()
        );

        return response;
    }

    private List<PartnerFinancialSummaryAccumulator> calculatePartnerSummaries(
            List<Purchase> purchases,
            List<OperationalCost> operationalCosts
    ) {
        Map<Long, PartnerFinancialSummaryAccumulator> accumulators = new HashMap<>();

        partnerRepository.findByActiveTrue().forEach(partner ->
                getOrCreateSummaryAccumulator(accumulators, partner)
        );

        purchases.forEach(purchase -> {
            // Company cash rule (Thiago, 2026-12-09): same as in
            // applyPurchaseToBalances — a Bratatouille-paid purchase moves no
            // partner's paid/owed totals; payload splits are ignored here too.
            if (purchase.getPayerType() == PurchasePayerType.BRATATOUILLE) {
                return;
            }
            // Same scoping as the balances: only converted divisions move a
            // partner's paid/owed totals (PR-B rule 5).
            if (!purchase.isSettledDivision()) {
                return;
            }
            if (purchase.getPaidBy() != null) {
                getOrCreateSummaryAccumulator(accumulators, purchase.getPaidBy())
                        .addPaid(purchase.getTotalAmount());
            }

            purchase.getSplits().forEach(split ->
                    getOrCreateSummaryAccumulator(accumulators, split.getPartner())
                            .addOwed(split.getOwedAmount())
            );
        });

        operationalCosts.forEach(operationalCost -> {
            // Company cash rule (same as purchases): a company-paid cost
            // moves no partner's paid/owed totals.
            if (operationalCost.getPaidBy() == null) {
                return;
            }

            getOrCreateSummaryAccumulator(accumulators, operationalCost.getPaidBy())
                    .addPaid(operationalCost.getAmount());

            operationalCost.getSplits().forEach(split ->
                    getOrCreateSummaryAccumulator(accumulators, split.getPartner())
                            .addOwed(split.getOwedAmount())
            );
        });

        return accumulators.values()
                .stream()
                .toList();
    }

    private PartnerFinancialSummaryAccumulator getOrCreateSummaryAccumulator(
            Map<Long, PartnerFinancialSummaryAccumulator> accumulators,
            Partner partner
    ) {
        return accumulators.computeIfAbsent(
                partner.getId(),
                ignored -> new PartnerFinancialSummaryAccumulator(partner)
        );
    }

    @Transactional(readOnly = true)
    public CashFlowSummaryResponse getCashFlowByPeriod(LocalDate startDate, LocalDate endDate) {
        validatePeriod(startDate, endDate);

        List<CashFlowEntryResponse> entries = new ArrayList<>();

        purchaseRepository.findByPurchaseDateBetween(startDate, endDate)
                .forEach(purchase -> entries.add(toPurchaseCashFlowEntry(purchase)));

        operationalCostRepository.findByCostDateBetween(startDate, endDate)
                .forEach(operationalCost -> entries.add(toOperationalCostCashFlowEntry(operationalCost)));

        salesOrderRepository.findBySaleDateBetweenAndPaymentStatus(startDate, endDate, SalesPaymentStatus.APPROVED)
                .forEach(salesOrder -> entries.add(toSaleCashFlowEntry(salesOrder)));

        entries.sort(
                Comparator.comparing(CashFlowEntryResponse::getDate)
                        .thenComparing(e -> e.getDirection() == CashFlowEntryResponse.DirectionEnum.OUT ? 0 : 1)
                        .thenComparing(CashFlowEntryResponse::getSourceId)
        );

        BigDecimal openingBalance = calculateOpeningBalance(startDate);
        BigDecimal runningBalance = openingBalance;
        BigDecimal totalOut = BigDecimal.ZERO;
        BigDecimal totalIn = BigDecimal.ZERO;

        for (CashFlowEntryResponse entry : entries) {
            if (entry.getDirection() == CashFlowEntryResponse.DirectionEnum.OUT) {
                totalOut = MoneyUtils.normalize(totalOut.add(entry.getAmount()));
                runningBalance = MoneyUtils.normalize(runningBalance.subtract(entry.getAmount()));
            } else {
                totalIn = MoneyUtils.normalize(totalIn.add(entry.getAmount()));
                runningBalance = MoneyUtils.normalize(runningBalance.add(entry.getAmount()));
            }

            entry.setBalanceAfter(runningBalance);
        }

        CashFlowSummaryResponse response = new CashFlowSummaryResponse();

        response.setStartDate(startDate);
        response.setEndDate(endDate);
        response.setOpeningBalance(openingBalance);
        response.setTotalIn(totalIn);
        response.setTotalOut(totalOut);
        response.setClosingBalance(runningBalance);
        response.setEntries(entries);

        return response;
    }

    private BigDecimal calculateOpeningBalance(LocalDate startDate) {
        BigDecimal purchaseBefore = purchaseRepository.sumTotalAmountBefore(startDate);
        BigDecimal operationalBefore = operationalCostRepository.sumAmountBefore(startDate);
        // Past approved sales are money in, so they are part of the opening
        // balance by the same account (PR-B rule 4).
        BigDecimal salesBefore = salesOrderRepository.sumTotalAmountBefore(startDate, SalesPaymentStatus.APPROVED);

        BigDecimal totalOut = MoneyUtils.normalize(purchaseBefore.add(operationalBefore));

        return MoneyUtils.normalize(salesBefore.subtract(totalOut));
    }

    private CashFlowEntryResponse toSaleCashFlowEntry(SalesOrder salesOrder) {
        CashFlowEntryResponse response = new CashFlowEntryResponse();

        response.setDate(salesOrder.getSaleDate());
        response.setType(CashFlowEntryResponse.TypeEnum.SALE);
        response.setSourceId(salesOrder.getId());
        response.setDescription("Sale - " + salesOrder.getCustomerName());
        response.setAmount(MoneyUtils.normalize(salesOrder.getTotalAmount()));
        response.setDirection(CashFlowEntryResponse.DirectionEnum.IN);

        return response;
    }

    private CashFlowEntryResponse toPurchaseCashFlowEntry(Purchase purchase) {
        CashFlowEntryResponse response = new CashFlowEntryResponse();

        response.setDate(purchase.getPurchaseDate());
        response.setType(CashFlowEntryResponse.TypeEnum.PURCHASE);
        response.setSourceId(purchase.getId());
        response.setDescription("Purchase - " + purchase.getSupplier()
                + (purchase.getPaidBy() == null ? " (Bratatouille)" : ""));
        if (purchase.getPaidBy() != null) {
            response.setPartnerId(purchase.getPaidBy().getId());
            response.setPartnerName(purchase.getPaidBy().getName());
        }
        response.setAmount(MoneyUtils.normalize(purchase.getTotalAmount()));
        response.setDirection(CashFlowEntryResponse.DirectionEnum.OUT);

        return response;
    }

    private CashFlowEntryResponse toOperationalCostCashFlowEntry(OperationalCost operationalCost) {
        CashFlowEntryResponse response = new CashFlowEntryResponse();

        response.setDate(operationalCost.getCostDate());
        response.setType(CashFlowEntryResponse.TypeEnum.OPERATIONAL_COST);
        response.setSourceId(operationalCost.getId());
        response.setDescription(operationalCost.getDescription());
        if (operationalCost.getPaidBy() != null) {
            response.setPartnerId(operationalCost.getPaidBy().getId());
            response.setPartnerName(operationalCost.getPaidBy().getName());
        }
        response.setAmount(MoneyUtils.normalize(operationalCost.getAmount()));
        response.setDirection(CashFlowEntryResponse.DirectionEnum.OUT);

        return response;
    }
}
