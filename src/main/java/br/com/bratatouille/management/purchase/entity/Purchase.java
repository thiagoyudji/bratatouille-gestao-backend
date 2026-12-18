package br.com.bratatouille.management.purchase.entity;

import br.com.bratatouille.management.common.util.MoneyUtils;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.partner.entity.Partner;
import br.com.bratatouille.management.purchase.domain.PurchaseItemData;
import br.com.bratatouille.management.purchase.domain.PurchaseSplitData;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Entity
@Table(name = "purchases")
public class Purchase {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private LocalDate purchaseDate;

    // Optional at the JPA level since V6: company purchases (BRATATOUILLE)
    // have no payer partner. The domain invariant lives in validateHeader —
    // PARTNER requires a payer, BRATATOUILLE requires none. Declaring this
    // association optional=false made Hibernate's by-id load miss every
    // company purchase (404 on the detail while the list returned it).
    @ManyToOne
    @JoinColumn(name = "paid_by_partner_id")
    private Partner paidBy;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PurchasePayerType payerType;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal totalAmount;

    private String note;

    @CreationTimestamp
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private String supplier;

    @OneToMany(mappedBy = "purchase", cascade = CascadeType.ALL, orphanRemoval = true)
    private final List<PurchaseItem> items = new ArrayList<>();

    @OneToMany(mappedBy = "purchase", cascade = CascadeType.ALL, orphanRemoval = true)
    private final List<PurchaseSplit> splits = new ArrayList<>();

    // Reimbursement model (PR-B rule 5): only partner purchases have a status.
    @Enumerated(EnumType.STRING)
    @Column(name = "reimbursement_status")
    private ReimbursementStatus reimbursementStatus;

    @Column(name = "converted_at")
    private LocalDateTime convertedAt;

    @ManyToOne
    @JoinColumn(name = "converted_by_partner_id")
    private Partner convertedBy;

    @OneToMany(mappedBy = "purchase", cascade = CascadeType.ALL, orphanRemoval = true)
    private final List<PurchaseReimbursement> reimbursements = new ArrayList<>();

    protected Purchase() {
    }

    private Purchase(LocalDate purchaseDate, PurchasePayerType payerType, Partner paidBy, String supplier, String note) {
        validateHeader(purchaseDate, payerType, paidBy, supplier);

        this.purchaseDate = purchaseDate;
        this.payerType = payerType;
        this.paidBy = paidBy;
        this.supplier = supplier;
        this.note = note;
    }

    public static Purchase create(
            LocalDate purchaseDate,
            Partner paidBy,
            String supplier,
            String note,
            List<PurchaseItemData> itemsData,
            List<PurchaseSplitData> splitsData
    ) {
        return create(purchaseDate, PurchasePayerType.PARTNER, paidBy, supplier, note, itemsData, splitsData);
    }

    public static Purchase create(
            LocalDate purchaseDate,
            PurchasePayerType payerType,
            Partner paidBy,
            String supplier,
            String note,
            List<PurchaseItemData> itemsData,
            List<PurchaseSplitData> splitsData
    ) {
        validateItemsData(itemsData);
        validateDuplicatedItems(itemsData);
        if (payerType == PurchasePayerType.BRATATOUILLE
                && splitsData != null && !splitsData.isEmpty()) {
            // Company cash rule (Thiago, 2026-12-09): a Bratatouille-paid
            // purchase never carries partner splits; accepting them would
            // create a debit with no credit and silently unbalance the
            // settlement (audit finding S4).
            throw new IllegalArgumentException(
                    "splits are not allowed for purchases paid by Bratatouille");
        }
        List<PurchaseSplitData> normalizedSplits = splitsData == null ? List.of() : splitsData;
        validateSplitsData(normalizedSplits);
        validateDuplicatedSplitPartners(normalizedSplits);

        Purchase purchase = new Purchase(purchaseDate, payerType, paidBy, supplier, note);

        purchase.addItems(itemsData);
        purchase.defineTotalFromItems();
        purchase.addSplits(normalizedSplits);
        purchase.validateSplitTotal();

        // A partner purchase is born as a pending reimbursement; splits only
        // exist when it is (or already was, for historical data) converted
        // into a split between the partners.
        if (payerType == PurchasePayerType.PARTNER) {
            purchase.reimbursementStatus = normalizedSplits.isEmpty()
                    ? ReimbursementStatus.PENDING
                    : ReimbursementStatus.CONVERTED_TO_SPLIT;
        }

        return purchase;
    }

    private static void validateDuplicatedSplitPartners(List<PurchaseSplitData> splitsData) {
        long distinctPartners = splitsData.stream()
                .map(split -> split.partner().getId())
                .distinct()
                .count();

        if (distinctPartners != splitsData.size()) {
            throw new IllegalArgumentException("purchase split cannot have duplicated partners");
        }
    }

    private static void validateDuplicatedItems(List<PurchaseItemData> itemsData) {
        long distinctItems = itemsData.stream()
                .map(item -> item.item().getId())
                .distinct()
                .count();

        if (distinctItems != itemsData.size()) {
            throw new IllegalArgumentException("purchase cannot have duplicated items");
        }
    }

    private void addItems(List<PurchaseItemData> itemsData) {
        itemsData.forEach(itemData -> {
            PurchaseItem item = PurchaseItem.create(
                    this,
                    itemData.item(),
                    itemData.quantity(),
                    UnitType.valueOf(itemData.unit()),
                    itemData.totalValue()
            );

            this.items.add(item);
        });
    }

    private void addSplits(List<PurchaseSplitData> splitsData) {
        splitsData.forEach(splitData -> {
            PurchaseSplit split = PurchaseSplit.create(
                    this,
                    splitData.partner(),
                    splitData.percentage(),
                    splitData.owedAmount()
            );

            this.splits.add(split);
        });
    }

    private void defineTotalFromItems() {
        this.totalAmount = MoneyUtils.normalize(
                this.items.stream()
                        .map(PurchaseItem::getTotalValue)
                        .reduce(BigDecimal.ZERO, BigDecimal::add)
        );
    }

    private void validateSplitTotal() {
        if (this.splits.isEmpty()) {
            return;
        }

        BigDecimal splitTotal = MoneyUtils.normalize(
                this.splits.stream()
                        .map(PurchaseSplit::getOwedAmount)
                        .reduce(BigDecimal.ZERO, BigDecimal::add)
        );

        if (!MoneyUtils.equals(this.totalAmount, splitTotal)) {
            throw new IllegalArgumentException("split total must be equal to purchase total");
        }
    }

    private static void validateHeader(
            LocalDate purchaseDate,
            PurchasePayerType payerType,
            Partner paidBy,
            String supplier
    ) {
        if (purchaseDate == null) {
            throw new IllegalArgumentException("purchaseDate is required");
        }

        if (payerType == null) {
            throw new IllegalArgumentException("payerType is required");
        }

        if (payerType == PurchasePayerType.PARTNER && paidBy == null) {
            throw new IllegalArgumentException("paidBy is required for partner payer");
        }

        if (payerType == PurchasePayerType.BRATATOUILLE && paidBy != null) {
            throw new IllegalArgumentException("paidBy must be empty for Bratatouille payer");
        }

        if (supplier == null || supplier.isBlank()) {
            throw new IllegalArgumentException("supplier is required");
        }
    }

    private static void validateItemsData(List<PurchaseItemData> itemsData) {
        if (itemsData == null || itemsData.isEmpty()) {
            throw new IllegalArgumentException("purchase must have at least one item");
        }
    }

    private static void validateSplitsData(List<PurchaseSplitData> splitsData) {
        // Kept for the conversion path: splits are validated when they are born.
    }

    public Long getId() {
        return id;
    }

    public LocalDate getPurchaseDate() {
        return purchaseDate;
    }

    public Partner getPaidBy() {
        return paidBy;
    }

    public PurchasePayerType getPayerType() {
        return payerType;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public String getNote() {
        return note;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public List<PurchaseItem> getItems() {
        return Collections.unmodifiableList(items);
    }

    public List<PurchaseSplit> getSplits() {
        return Collections.unmodifiableList(splits);
    }

    public ReimbursementStatus getReimbursementStatus() {
        return reimbursementStatus;
    }

    public LocalDateTime getConvertedAt() {
        return convertedAt;
    }

    public Partner getConvertedBy() {
        return convertedBy;
    }

    public List<PurchaseReimbursement> getReimbursements() {
        return Collections.unmodifiableList(reimbursements);
    }

    public BigDecimal getReimbursedAmount() {
        return MoneyUtils.normalize(
                this.reimbursements.stream()
                        .map(PurchaseReimbursement::getAmount)
                        .reduce(BigDecimal.ZERO, BigDecimal::add)
        );
    }

    /**
     * True while the company still owes the partner who paid. Purchases
     * created before the reimbursement model existed (no status recorded)
     * count as pending when they were paid by a partner and have no splits.
     */
    public boolean isPendingReimbursement() {
        return reimbursementStatus == ReimbursementStatus.PENDING
                || (reimbursementStatus == null
                    && payerType == PurchasePayerType.PARTNER
                    && splits.isEmpty());
    }

    /** How much the company still owes the partner who paid (zero when not pending). */
    public BigDecimal getPendingReimbursementAmount() {
        if (!isPendingReimbursement()) {
            return BigDecimal.ZERO;
        }
        return MoneyUtils.normalize(totalAmount.subtract(getReimbursedAmount()));
    }

    /** Pending amount considering only paybacks registered up to {@code date}. */
    public BigDecimal getPendingReimbursementAmountAt(LocalDate date) {
        if (!isPendingReimbursement()) {
            return BigDecimal.ZERO;
        }
        BigDecimal reimbursedUntil = this.reimbursements.stream()
                .filter(r -> !r.getReimbursementDate().isAfter(date))
                .map(PurchaseReimbursement::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return MoneyUtils.normalize(totalAmount.subtract(reimbursedUntil));
    }

    /**
     * True when this purchase already behaves as a split between partners:
     * converted in the new model, or a historical purchase that was created
     * with splits before the reimbursement model existed.
     */
    public boolean isSettledDivision() {
        return reimbursementStatus == ReimbursementStatus.CONVERTED_TO_SPLIT
                || (reimbursementStatus == null && !splits.isEmpty());
    }

    /**
     * Registers one payback (partial paybacks are allowed). The purchase
     * becomes REIMBURSED when the paybacks reach its total. A payback is a
     * cash movement that settles the company's debt, never a new expense.
     */
    public PurchaseReimbursement registerReimbursement(LocalDate reimbursementDate, BigDecimal amount) {
        if (!isPendingReimbursement()) {
            throw new IllegalStateException("only a pending purchase can receive a reimbursement");
        }
        PurchaseReimbursement reimbursement = PurchaseReimbursement.create(this, reimbursementDate, amount);
        BigDecimal newTotal = getReimbursedAmount().add(reimbursement.getAmount());
        if (newTotal.compareTo(totalAmount) > 0) {
            throw new IllegalArgumentException("reimbursements cannot exceed the purchase total");
        }
        this.reimbursements.add(reimbursement);
        if (MoneyUtils.equals(newTotal, totalAmount)) {
            this.reimbursementStatus = ReimbursementStatus.REIMBURSED;
        }
        return reimbursement;
    }

    /**
     * Converts the pending debt into a split between the partners. Explicit
     * and irreversible: this is the moment splits are born (PR-B rule 5).
     */
    public void convertToSplit(
            List<PurchaseSplitData> splitsData,
            Partner convertedBy,
            LocalDateTime convertedAt
    ) {
        if (!isPendingReimbursement()) {
            throw new IllegalStateException("only a pending purchase can be converted into a split");
        }
        if (convertedBy == null) {
            throw new IllegalArgumentException("convertedBy is required");
        }
        if (convertedAt == null) {
            throw new IllegalArgumentException("convertedAt is required");
        }
        if (!this.reimbursements.isEmpty()) {
            throw new IllegalStateException(
                    "a purchase with partial reimbursements cannot be converted into a split");
        }
        validateSplitsData(splitsData);
        validateDuplicatedSplitPartners(splitsData);
        addSplits(splitsData);
        validateSplitTotal();
        this.reimbursementStatus = ReimbursementStatus.CONVERTED_TO_SPLIT;
        this.convertedBy = convertedBy;
        this.convertedAt = convertedAt;
    }

    /**
     * Corrects who paid this purchase (a registration mistake found later,
     * e.g. a purchase recorded as company-paid that a partner actually paid
     * personally). The correction is only safe while no money consequence
     * exists yet: once a reimbursement was registered or the purchase was
     * converted into a split, changing the payer would silently rewrite who
     * is owed what in the settlement, so it is refused. The reimbursement
     * status is reborn exactly as at creation: a partner purchase becomes a
     * pending reimbursement; a company purchase has no status.
     */
    public void changePayer(PurchasePayerType payerType, Partner paidBy) {
        if (!this.reimbursements.isEmpty()) {
            throw new IllegalArgumentException(
                    "purchase payer cannot be changed after reimbursements have been registered");
        }
        if (!this.splits.isEmpty()) {
            throw new IllegalArgumentException(
                    "purchase payer cannot be changed after the purchase has been split between partners");
        }
        validateHeader(this.purchaseDate, payerType, paidBy, this.supplier);

        this.payerType = payerType;
        this.paidBy = paidBy;
        this.reimbursementStatus = payerType == PurchasePayerType.PARTNER
                ? ReimbursementStatus.PENDING
                : null;
    }

    public String getSupplier() {
        return supplier;
    }
}
