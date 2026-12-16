package br.com.bratatouille.management.companyAccount.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/**
 * The company's own cash account (Thiago's decision, 2026-12-16): the
 * company is the default payer of everything; partner splits and
 * reimbursements are the secondary mechanisms. There is exactly one account,
 * seeded by migration V12. The balance is NOT stored here: it is always
 * derived from the movements ledger ({@link CompanyAccountMovement}).
 */
@Entity
@Table(name = "company_accounts")
public class CompanyAccount {

    /** Id of the single company account row seeded by migration V12. */
    public static final Long SINGLE_ACCOUNT_ID = 1L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @CreationTimestamp
    private LocalDateTime createdAt;

    protected CompanyAccount() {
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
