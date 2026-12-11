package br.com.bratatouille.management.production.entity;

import br.com.bratatouille.management.common.util.MoneyUtils;
import br.com.bratatouille.management.lot.entity.Lot;
import br.com.bratatouille.management.production.domain.ProductionItemData;
import br.com.bratatouille.management.recipe.entity.Recipe;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Entity
@Table(name = "productions")
public class Production {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "recipe_id", nullable = false)
    private Recipe recipe;

    @Column(nullable = false)
    private LocalDate productionDate;

    @Column(nullable = false, precision = 19, scale = 3)
    private BigDecimal producedQuantity;

    @Column(nullable = false, precision = 19, scale = 6)
    private BigDecimal totalCost;

    @Column(nullable = false, precision = 19, scale = 6)
    private BigDecimal unitCost;

    // General costs of the production month allocated at closing (PR-B rule 2).
    // Null until the month is closed; never part of totalSpent (no double count).
    @Column(name = "allocated_overhead_cost", precision = 19, scale = 2)
    private BigDecimal allocatedOverheadCost;

    @CreationTimestamp
    private LocalDateTime createdAt;

    @OneToMany(mappedBy = "production", cascade = CascadeType.ALL, orphanRemoval = true)
    private final List<ProductionItem> items = new ArrayList<>();

    @OneToOne(mappedBy = "production", cascade = CascadeType.ALL, orphanRemoval = true)
    private Lot lot;

    protected Production() {
    }

    private Production(
            Recipe recipe,
            LocalDate productionDate,
            BigDecimal producedQuantity,
            BigDecimal totalCost,
            BigDecimal unitCost
    ) {
        validate(recipe, productionDate, producedQuantity, totalCost, unitCost);

        this.recipe = recipe;
        this.productionDate = productionDate;
        this.producedQuantity = producedQuantity;
        this.totalCost = MoneyUtils.normalize(totalCost);
        this.unitCost = unitCost;
    }

    public static Production create(
            Recipe recipe,
            LocalDate productionDate,
            BigDecimal producedQuantity,
            BigDecimal totalCost,
            List<ProductionItemData> itemsData
    ) {
        if (itemsData == null || itemsData.isEmpty()) {
            throw new IllegalArgumentException("production must have at least one item");
        }

        BigDecimal normalizedTotalCost = MoneyUtils.normalize(totalCost);
        BigDecimal unitCost = normalizedTotalCost.divide(producedQuantity, 6, RoundingMode.HALF_UP);

        Production production = new Production(
                recipe,
                productionDate,
                producedQuantity,
                normalizedTotalCost,
                unitCost
        );

        itemsData.forEach(itemData -> production.items.add(
                ProductionItem.create(
                        production,
                        itemData.item(),
                        itemData.consumedQuantity(),
                        itemData.usableQuantity(),
                        itemData.lossQuantity(),
                        itemData.yieldPercentage(),
                        itemData.unitCost(),
                        itemData.totalCost()
                )
        ));

        production.lot = Lot.create(
                production,
                recipe.getOutputItem(),
                productionDate,
                producedQuantity
        );

        return production;
    }

    private static void validate(
            Recipe recipe,
            LocalDate productionDate,
            BigDecimal producedQuantity,
            BigDecimal totalCost,
            BigDecimal unitCost
    ) {
        if (recipe == null) {
            throw new IllegalArgumentException("recipe is required");
        }

        if (productionDate == null) {
            throw new IllegalArgumentException("productionDate is required");
        }

        if (producedQuantity == null || producedQuantity.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("producedQuantity must be > 0");
        }

        if (totalCost == null || totalCost.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("totalCost cannot be negative");
        }

        if (unitCost == null || unitCost.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("unitCost cannot be negative");
        }
    }

    public Long getId() {
        return id;
    }

    public Recipe getRecipe() {
        return recipe;
    }

    public LocalDate getProductionDate() {
        return productionDate;
    }

    public BigDecimal getProducedQuantity() {
        return producedQuantity;
    }

    public BigDecimal getTotalCost() {
        return totalCost;
    }

    public BigDecimal getUnitCost() {
        return unitCost;
    }

    public BigDecimal getAllocatedOverheadCost() {
        return allocatedOverheadCost;
    }

    /** Real unit cost once the month closing allocated the general costs. */
    public BigDecimal getRealUnitCost() {
        BigDecimal realTotal = totalCost.add(
                allocatedOverheadCost == null ? BigDecimal.ZERO : allocatedOverheadCost);
        return realTotal.divide(producedQuantity, 6, RoundingMode.HALF_UP);
    }

    public void applyAllocatedOverhead(BigDecimal allocatedOverheadCost) {
        if (allocatedOverheadCost == null || allocatedOverheadCost.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("allocatedOverheadCost cannot be negative");
        }
        this.allocatedOverheadCost = MoneyUtils.normalize(allocatedOverheadCost);
    }

    /**
     * Recomputes total/unit cost from the items after their real lot costs
     * were recorded (PR-B: production cost is the sum of the lot drains).
     */
    public void recalculateCostsFromItems() {
        this.totalCost = MoneyUtils.normalize(
                this.items.stream()
                        .map(br.com.bratatouille.management.production.entity.ProductionItem::getTotalCost)
                        .reduce(BigDecimal.ZERO, BigDecimal::add)
        );
        this.unitCost = this.totalCost.divide(producedQuantity, 6, RoundingMode.HALF_UP);
    }

    public boolean isCostIncomplete() {
        return this.items.stream()
                .anyMatch(br.com.bratatouille.management.production.entity.ProductionItem::isCostIncomplete);
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public List<ProductionItem> getItems() {
        return Collections.unmodifiableList(items);
    }

    public Lot getLot() {
        return lot;
    }
}