package br.com.bratatouille.management.partner.entity;

import br.com.bratatouille.management.auth.entity.AuthUser;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;

@Entity
@Table(name = "partners")
public class Partner {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;

    private Boolean active;

    @Column(nullable = false, precision = 5, scale = 2)
    private BigDecimal defaultSplitPercentage;

    @CreationTimestamp
    private LocalDateTime createdAt;

    @OneToOne(fetch = FetchType.EAGER)
    @JoinColumn(
            name = "auth_user_id",
            unique = true,
            foreignKey = @ForeignKey(name = "fk_partners_auth_user")
    )
    private AuthUser authUser;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(
            name = "partner_roles",
            joinColumns = @JoinColumn(name = "partner_id")
    )
    @Enumerated(EnumType.STRING)
    @Column(name = "role")
    private Set<PartnerRole> roles = new HashSet<>();

    public Partner() {
    }

    public Partner(
            String name,
            Boolean active,
            BigDecimal defaultSplitPercentage,
            LocalDateTime createdAt,
            Set<PartnerRole> roles
    ) {
        validate(name, defaultSplitPercentage);

        this.name = name;
        this.active = active;
        this.defaultSplitPercentage = defaultSplitPercentage;
        this.createdAt = createdAt;
        // Defensive copy: callers may hand in an immutable set (e.g. the
        // Set.of default in PartnerService.resolveRoles), but Hibernate
        // mutates the collection instance itself on merge/flush
        // (PersistentSet.clear inside CollectionType.replaceElements),
        // which throws UnsupportedOperationException on immutable sets.
        // The entity owns its collection, so it always stores a mutable one.
        this.roles = roles == null ? new HashSet<>() : new HashSet<>(roles);
    }

    public void update(
            String name,
            BigDecimal defaultSplitPercentage,
            Set<PartnerRole> roles
    ) {
        validate(name, defaultSplitPercentage);

        this.name = name;
        this.defaultSplitPercentage = defaultSplitPercentage;
        // Replace the collection instead of mutating it: the current set may
        // be immutable (e.g. Set.of from creation defaults), and Hibernate
        // recreates the element rows for a replaced collection.
        this.roles = new HashSet<>(roles);
    }

    private static void validate(String name, BigDecimal defaultSplitPercentage) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("partner name is required");
        }

        if (defaultSplitPercentage == null || defaultSplitPercentage.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("defaultSplitPercentage must be zero or greater");
        }

        if (defaultSplitPercentage.compareTo(new BigDecimal("100.00")) > 0) {
            throw new IllegalArgumentException("defaultSplitPercentage cannot be greater than 100");
        }
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public Boolean getActive() {
        return active;
    }

    public BigDecimal getDefaultSplitPercentage() {
        return defaultSplitPercentage;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public Set<PartnerRole> getRoles() {
        return roles;
    }

    public AuthUser getAuthUser() {
        return authUser;
    }

    public void associateAuthUser(AuthUser authUser) {
        if (this.authUser != null) {
            throw new IllegalStateException("partner is already associated with a dashboard user");
        }

        if (authUser == null) {
            throw new IllegalArgumentException("auth user is required");
        }

        this.authUser = authUser;
    }
}
