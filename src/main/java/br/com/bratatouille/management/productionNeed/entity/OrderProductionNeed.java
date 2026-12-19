package br.com.bratatouille.management.productionNeed.entity;

import br.com.bratatouille.management.sales.entity.SalesOrder;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

/**
 * The partner unlock over the production need of ONE sales order
 * (Thiago's seam ruling, 2026-12-17). The need itself — how many pots
 * the real stock could not cover — is recorded on the sales order items
 * at order approval; this entity records only the production approval
 * (who/when) and the purchase-draft generation mark, so the dashboard
 * can gate the downstream steps on an explicit human decision.
 */
@Entity
@Table(name = "order_production_needs")
public class OrderProductionNeed {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(optional = false)
    @JoinColumn(name = "sales_order_id", nullable = false, unique = true)
    private SalesOrder salesOrder;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ProductionNeedStatus status;

    private String approvedBy;

    private LocalDateTime approvedAt;

    private String purchaseGeneratedBy;

    private LocalDateTime purchaseGeneratedAt;

    @CreationTimestamp
    private LocalDateTime createdAt;

    @UpdateTimestamp
    private LocalDateTime updatedAt;

    protected OrderProductionNeed() {
    }

    private OrderProductionNeed(SalesOrder salesOrder, String approvedBy, LocalDateTime approvedAt) {
        this.salesOrder = salesOrder;
        this.status = ProductionNeedStatus.APPROVED;
        this.approvedBy = approvedBy;
        this.approvedAt = approvedAt;
    }

    public static OrderProductionNeed approve(SalesOrder salesOrder, String approvedBy, LocalDateTime approvedAt) {
        if (salesOrder == null) {
            throw new IllegalArgumentException("salesOrder is required");
        }
        if (approvedBy == null || approvedBy.isBlank()) {
            throw new IllegalArgumentException("approvedBy is required");
        }
        if (approvedAt == null) {
            throw new IllegalArgumentException("approvedAt is required");
        }
        return new OrderProductionNeed(salesOrder, approvedBy, approvedAt);
    }

    public void markPurchaseGenerated(String generatedBy, LocalDateTime generatedAt) {
        if (this.status != ProductionNeedStatus.APPROVED) {
            throw new IllegalStateException("Purchase draft already generated for this production need");
        }
        if (generatedBy == null || generatedBy.isBlank()) {
            throw new IllegalArgumentException("generatedBy is required");
        }
        if (generatedAt == null) {
            throw new IllegalArgumentException("generatedAt is required");
        }
        this.status = ProductionNeedStatus.PURCHASE_GENERATED;
        this.purchaseGeneratedBy = generatedBy;
        this.purchaseGeneratedAt = generatedAt;
    }

    public Long getId() { return id; }

    public SalesOrder getSalesOrder() { return salesOrder; }

    public ProductionNeedStatus getStatus() { return status; }

    public String getApprovedBy() { return approvedBy; }

    public LocalDateTime getApprovedAt() { return approvedAt; }

    public String getPurchaseGeneratedBy() { return purchaseGeneratedBy; }

    public LocalDateTime getPurchaseGeneratedAt() { return purchaseGeneratedAt; }

    public LocalDateTime getCreatedAt() { return createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
