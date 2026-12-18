package br.com.bratatouille.management.companyAccount.service;

import br.com.bratatouille.management.common.util.MoneyUtils;
import br.com.bratatouille.management.companyAccount.domain.CompanyAccountSummaryData;
import br.com.bratatouille.management.companyAccount.entity.CompanyAccount;
import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovement;
import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovementDirection;
import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovementOrigin;
import br.com.bratatouille.management.companyAccount.mapper.CompanyAccountMapper;
import br.com.bratatouille.management.companyAccount.repository.CompanyAccountMovementRepository;
import br.com.bratatouille.management.companyAccount.repository.CompanyAccountRepository;
import br.com.bratatouille.management.generated.model.CompanyAccountAdjustmentRequest;
import br.com.bratatouille.management.generated.model.CompanyAccountMovementResponse;
import br.com.bratatouille.management.generated.model.CompanyAccountOpeningBalanceRequest;
import br.com.bratatouille.management.generated.model.CompanyAccountResponse;
import br.com.bratatouille.management.operationalCost.entity.OperationalCost;
import br.com.bratatouille.management.purchase.entity.Purchase;
import br.com.bratatouille.management.purchase.entity.PurchasePayerType;
import br.com.bratatouille.management.purchase.entity.PurchaseReimbursement;
import br.com.bratatouille.management.sales.entity.SalesOrder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * The company account ledger (cash basis). Every movement is posted by the
 * service that owns the originating event, inside that event's transaction,
 * so the ledger can never diverge from the operation that created it. The
 * balance is always derived from the movements; it is never stored as an
 * editable field.
 */
@Service
public class CompanyAccountService {

    private final CompanyAccountRepository companyAccountRepository;
    private final CompanyAccountMovementRepository movementRepository;
    private final CompanyAccountMapper companyAccountMapper;

    public CompanyAccountService(
            CompanyAccountRepository companyAccountRepository,
            CompanyAccountMovementRepository movementRepository,
            CompanyAccountMapper companyAccountMapper
    ) {
        this.companyAccountRepository = companyAccountRepository;
        this.movementRepository = movementRepository;
        this.companyAccountMapper = companyAccountMapper;
    }

    // ------------------------------------------------------------------
    // Hooks: called by the owning module inside its own transaction.
    // ------------------------------------------------------------------

    /** A purchase paid by the company itself leaves the company cash. */
    @Transactional
    public void recordCompanyPurchase(Purchase purchase) {
        post(
                purchase.getPurchaseDate(),
                CompanyAccountMovementDirection.EXIT,
                CompanyAccountMovementOrigin.COMPANY_PURCHASE,
                purchase.getTotalAmount(),
                "PURCHASE",
                purchase.getId(),
                "Purchase - " + purchase.getSupplier()
        );
    }

    /**
     * A payer correction on a purchase (Purchase.changePayer), posted in the
     * same transaction as the correction. When the company takes over a
     * purchase a partner had paid, the cash is deemed out at the purchase
     * date, exactly as if the company had paid it from the start. When a
     * partner takes over a company purchase, the original debit is reversed
     * by an ENTRY of the same amount on the same date — but only when that
     * debit actually exists in the ledger: a purchase that predates the
     * account (or whose debit is otherwise absent) has nothing to reverse.
     * A change between partners never touches the account.
     */
    @Transactional
    public void recordPurchasePayerChange(Purchase purchase, PurchasePayerType previousPayerType) {
        if (previousPayerType == PurchasePayerType.PARTNER
                && purchase.getPayerType() == PurchasePayerType.BRATATOUILLE) {
            recordCompanyPurchase(purchase);
            return;
        }

        if (previousPayerType == PurchasePayerType.BRATATOUILLE
                && purchase.getPayerType() == PurchasePayerType.PARTNER
                && movementRepository.existsByReferenceTypeAndReferenceIdAndOriginAndDirection(
                        "PURCHASE",
                        purchase.getId(),
                        CompanyAccountMovementOrigin.COMPANY_PURCHASE,
                        CompanyAccountMovementDirection.EXIT)) {
            post(
                    purchase.getPurchaseDate(),
                    CompanyAccountMovementDirection.ENTRY,
                    CompanyAccountMovementOrigin.COMPANY_PURCHASE,
                    purchase.getTotalAmount(),
                    "PURCHASE",
                    purchase.getId(),
                    "Purchase payer change reversal - " + purchase.getSupplier()
            );
        }
    }

    /** A reimbursement is company cash paid back to the partner who fronted a purchase. */
    @Transactional
    public void recordPartnerReimbursement(Purchase purchase, PurchaseReimbursement reimbursement) {
        post(
                reimbursement.getReimbursementDate(),
                CompanyAccountMovementDirection.EXIT,
                CompanyAccountMovementOrigin.PARTNER_REIMBURSEMENT,
                reimbursement.getAmount(),
                "PURCHASE",
                purchase.getId(),
                "Reimbursement - " + purchase.getSupplier()
        );
    }

    /**
     * An operational cost paid by the company itself leaves the company cash.
     * In the current model every operational cost is paid by a partner (the
     * payer is mandatory and the cost is born split between partners), so
     * this hook is the activation point for the company-paid variant: it is
     * called from OperationalCostService only when the payer is the company.
     */
    @Transactional
    public void recordCompanyOperationalCost(OperationalCost operationalCost) {
        post(
                operationalCost.getCostDate(),
                CompanyAccountMovementDirection.EXIT,
                CompanyAccountMovementOrigin.COMPANY_OPERATIONAL_COST,
                operationalCost.getAmount(),
                "OPERATIONAL_COST",
                operationalCost.getId(),
                operationalCost.getDescription() != null
                        ? operationalCost.getDescription()
                        : "Operational cost"
        );
    }

    /** A sale whose payment was confirmed enters the company cash on the payment date. */
    @Transactional
    public void recordSaleReceived(SalesOrder salesOrder) {
        LocalDate paymentDate = salesOrder.getPaidAt() != null
                ? salesOrder.getPaidAt().toLocalDate()
                : salesOrder.getSaleDate();

        post(
                paymentDate,
                CompanyAccountMovementDirection.ENTRY,
                CompanyAccountMovementOrigin.SALE_RECEIVED,
                salesOrder.getTotalAmount(),
                "SALES_ORDER",
                salesOrder.getId(),
                "Sale - " + salesOrder.getCustomerName()
        );
    }

    // ------------------------------------------------------------------
    // Account surface (API).
    // ------------------------------------------------------------------

    @Transactional(readOnly = true)
    public CompanyAccountResponse getSummary() {
        YearMonth currentMonth = YearMonth.now();

        BigDecimal entries = movementRepository.sumAmountByDirectionAndPeriod(
                CompanyAccountMovementDirection.ENTRY,
                currentMonth.atDay(1),
                currentMonth.atEndOfMonth());
        BigDecimal exits = movementRepository.sumAmountByDirectionAndPeriod(
                CompanyAccountMovementDirection.EXIT,
                currentMonth.atDay(1),
                currentMonth.atEndOfMonth());

        return companyAccountMapper.toSummaryResponse(new CompanyAccountSummaryData(
                currentBalance(),
                movementRepository.existsByOrigin(CompanyAccountMovementOrigin.OPENING_BALANCE),
                currentMonth,
                MoneyUtils.normalize(entries),
                MoneyUtils.normalize(exits)
        ));
    }

    @Transactional(readOnly = true)
    public List<CompanyAccountMovementResponse> findMovements(LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("from must not be after to");
        }

        return movementRepository.findStatement(from, to)
                .stream()
                .map(companyAccountMapper::toMovementResponse)
                .toList();
    }

    /**
     * Posts the single opening balance: the real cash the company holds,
     * informed by the owner. It is an ENTRY like any other movement; the
     * account simply starts at zero (flagged as not posted) until this runs.
     */
    @Transactional
    public CompanyAccountMovementResponse postOpeningBalance(CompanyAccountOpeningBalanceRequest request) {
        if (request == null || request.getMovementDate() == null) {
            throw new IllegalArgumentException("movementDate is required");
        }
        if (request.getAmount() == null || request.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("amount must be greater than zero");
        }
        if (movementRepository.existsByOrigin(CompanyAccountMovementOrigin.OPENING_BALANCE)) {
            throw new IllegalStateException("opening balance already posted");
        }

        CompanyAccountMovement movement = post(
                request.getMovementDate(),
                CompanyAccountMovementDirection.ENTRY,
                CompanyAccountMovementOrigin.OPENING_BALANCE,
                request.getAmount(),
                null,
                null,
                "Opening balance"
        );

        return companyAccountMapper.toMovementResponse(movement);
    }

    /**
     * Posts a manual adjustment (ADMIN surface). The reason is the movement
     * description: it is the audit trail of why the cash was corrected.
     */
    @Transactional
    public CompanyAccountMovementResponse createAdjustment(CompanyAccountAdjustmentRequest request) {
        if (request == null || request.getMovementDate() == null) {
            throw new IllegalArgumentException("movementDate is required");
        }
        if (request.getDirection() == null) {
            throw new IllegalArgumentException("direction is required");
        }
        if (request.getAmount() == null || request.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("amount must be greater than zero");
        }
        if (request.getReason() == null || request.getReason().isBlank()) {
            throw new IllegalArgumentException("reason is required");
        }

        CompanyAccountMovement movement = post(
                request.getMovementDate(),
                CompanyAccountMovementDirection.valueOf(request.getDirection().name()),
                CompanyAccountMovementOrigin.MANUAL_ADJUSTMENT,
                request.getAmount(),
                null,
                null,
                request.getReason().trim()
        );

        return companyAccountMapper.toMovementResponse(movement);
    }

    // ------------------------------------------------------------------
    // Ledger core.
    // ------------------------------------------------------------------

    private CompanyAccountMovement post(
            LocalDate movementDate,
            CompanyAccountMovementDirection direction,
            CompanyAccountMovementOrigin origin,
            BigDecimal amount,
            String referenceType,
            Long referenceId,
            String description
    ) {
        BigDecimal normalizedAmount = MoneyUtils.normalize(amount);
        BigDecimal signed = direction == CompanyAccountMovementDirection.ENTRY
                ? normalizedAmount
                : normalizedAmount.negate();
        BigDecimal balanceAfter = MoneyUtils.normalize(currentBalance().add(signed));

        CompanyAccountMovement movement = CompanyAccountMovement.create(
                getAccount(),
                movementDate,
                direction,
                origin,
                normalizedAmount,
                referenceType,
                referenceId,
                description,
                balanceAfter
        );

        return movementRepository.save(movement);
    }

    /** The balance is the sum of every movement ever posted — derived, never stored. */
    private BigDecimal currentBalance() {
        BigDecimal entries = movementRepository.sumAmountByDirection(CompanyAccountMovementDirection.ENTRY);
        BigDecimal exits = movementRepository.sumAmountByDirection(CompanyAccountMovementDirection.EXIT);

        return MoneyUtils.normalize(entries.subtract(exits));
    }

    private CompanyAccount getAccount() {
        return companyAccountRepository.findById(CompanyAccount.SINGLE_ACCOUNT_ID)
                .orElseThrow(() -> new NoSuchElementException("Company account not found"));
    }
}
