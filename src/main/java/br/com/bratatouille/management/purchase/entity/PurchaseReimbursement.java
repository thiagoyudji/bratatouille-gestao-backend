package br.com.bratatouille.management.purchase.entity;

import br.com.bratatouille.management.common.util.MoneyUtils;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * One payback (full or partial) of a partner purchase by the company.
 * A payback is a cash movement that settles the company's debt — it is
 * never a new expense (PR-B rule 5).
 */
@Entity
@Table(name = "purchase_reimbursements")
public class PurchaseReimbursement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "purchase_id", nullable = false)
    private Purchase purchase;

    @Column(nullable = false)
    private LocalDate reimbursementDate;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @CreationTimestamp
    private LocalDateTime createdAt;

    protected PurchaseReimbursement() {
    }

    private PurchaseReimbursement(Purchase purchase, LocalDate reimbursementDate, BigDecimal amount) {
        if (purchase == null) {
            throw new IllegalArgumentException("purchase is required");
        }
        if (reimbursementDate == null) {
            throw new IllegalArgumentException("reimbursementDate is required");
        }
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("amount must be greater than zero");
        }

        this.purchase = purchase;
        this.reimbursementDate = reimbursementDate;
        this.amount = MoneyUtils.normalize(amount);
    }

    public static PurchaseReimbursement create(Purchase purchase, LocalDate reimbursementDate, BigDecimal amount) {
        return new PurchaseReimbursement(purchase, reimbursementDate, amount);
    }

    public Long getId() {
        return id;
    }

    public Purchase getPurchase() {
        return purchase;
    }

    public LocalDate getReimbursementDate() {
        return reimbursementDate;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
