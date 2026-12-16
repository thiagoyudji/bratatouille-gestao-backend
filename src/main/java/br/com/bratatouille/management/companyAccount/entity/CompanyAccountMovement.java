package br.com.bratatouille.management.companyAccount.entity;

import br.com.bratatouille.management.common.util.MoneyUtils;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * One entry in the company account ledger. The ledger is append-only by
 * construction: this entity exposes no mutators, and an error is corrected
 * by posting an inverse MANUAL_ADJUSTMENT movement, never by editing or
 * deleting a movement. {@code balanceAfter} is the account balance right
 * after this movement was posted (posting order), computed by
 * CompanyAccountService from the derived balance.
 */
@Entity
@Table(name = "company_account_movements")
public class CompanyAccountMovement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "account_id", nullable = false)
    private CompanyAccount account;

    @Column(nullable = false)
    private LocalDate movementDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private CompanyAccountMovementDirection direction;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private CompanyAccountMovementOrigin origin;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(length = 30)
    private String referenceType;

    private Long referenceId;

    @Column(nullable = false, length = 500)
    private String description;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal balanceAfter;

    @CreationTimestamp
    private LocalDateTime createdAt;

    protected CompanyAccountMovement() {
    }

    private CompanyAccountMovement(
            CompanyAccount account,
            LocalDate movementDate,
            CompanyAccountMovementDirection direction,
            CompanyAccountMovementOrigin origin,
            BigDecimal amount,
            String referenceType,
            Long referenceId,
            String description,
            BigDecimal balanceAfter
    ) {
        validate(account, movementDate, direction, origin, amount, description, balanceAfter);

        this.account = account;
        this.movementDate = movementDate;
        this.direction = direction;
        this.origin = origin;
        this.amount = MoneyUtils.normalize(amount);
        this.referenceType = referenceType;
        this.referenceId = referenceId;
        this.description = description;
        this.balanceAfter = MoneyUtils.normalize(balanceAfter);
    }

    public static CompanyAccountMovement create(
            CompanyAccount account,
            LocalDate movementDate,
            CompanyAccountMovementDirection direction,
            CompanyAccountMovementOrigin origin,
            BigDecimal amount,
            String referenceType,
            Long referenceId,
            String description,
            BigDecimal balanceAfter
    ) {
        return new CompanyAccountMovement(
                account, movementDate, direction, origin, amount,
                referenceType, referenceId, description, balanceAfter);
    }

    private static void validate(
            CompanyAccount account,
            LocalDate movementDate,
            CompanyAccountMovementDirection direction,
            CompanyAccountMovementOrigin origin,
            BigDecimal amount,
            String description,
            BigDecimal balanceAfter
    ) {
        if (account == null) {
            throw new IllegalArgumentException("account is required");
        }

        if (movementDate == null) {
            throw new IllegalArgumentException("movementDate is required");
        }

        if (direction == null) {
            throw new IllegalArgumentException("direction is required");
        }

        if (origin == null) {
            throw new IllegalArgumentException("origin is required");
        }

        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("amount must be greater than zero");
        }

        if (description == null || description.isBlank()) {
            throw new IllegalArgumentException("description is required");
        }

        if (balanceAfter == null) {
            throw new IllegalArgumentException("balanceAfter is required");
        }
    }

    /** Signed contribution of this movement to the balance. */
    public BigDecimal signedAmount() {
        return direction == CompanyAccountMovementDirection.ENTRY ? amount : amount.negate();
    }

    public Long getId() {
        return id;
    }

    public CompanyAccount getAccount() {
        return account;
    }

    public LocalDate getMovementDate() {
        return movementDate;
    }

    public CompanyAccountMovementDirection getDirection() {
        return direction;
    }

    public CompanyAccountMovementOrigin getOrigin() {
        return origin;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getReferenceType() {
        return referenceType;
    }

    public Long getReferenceId() {
        return referenceId;
    }

    public String getDescription() {
        return description;
    }

    public BigDecimal getBalanceAfter() {
        return balanceAfter;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
