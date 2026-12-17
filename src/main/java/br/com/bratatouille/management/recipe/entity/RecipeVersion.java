package br.com.bratatouille.management.recipe.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Immutable snapshot of a recipe card (name, output item, yield and items)
 * as it became effective at a point in time. Versions are append-only:
 * the API exposes no update or delete path for them.
 */
@Entity
@Table(name = "recipe_versions")
public class RecipeVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "recipe_id", nullable = false)
    private Recipe recipe;

    @Column(name = "version_number", nullable = false)
    private int versionNumber;

    @Column(nullable = false)
    private String name;

    @Column(name = "output_item_id", nullable = false)
    private Long outputItemId;

    @Column(name = "output_item_name")
    private String outputItemName;

    @Column(name = "yield_quantity", precision = 19, scale = 3)
    private BigDecimal yieldQuantity;

    @Column(name = "changed_by")
    private String changedBy;

    @CreationTimestamp
    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @OneToMany(mappedBy = "version", cascade = CascadeType.ALL, orphanRemoval = true)
    private final List<RecipeVersionItem> items = new ArrayList<>();

    protected RecipeVersion() {
    }

    public static RecipeVersion snapshotOf(Recipe recipe, int versionNumber, String changedBy) {
        if (recipe == null) {
            throw new IllegalArgumentException("recipe is required");
        }

        if (versionNumber <= 0) {
            throw new IllegalArgumentException("versionNumber must be greater than zero");
        }

        RecipeVersion version = new RecipeVersion();
        version.recipe = recipe;
        version.versionNumber = versionNumber;
        version.name = recipe.getName();
        version.outputItemId = recipe.getOutputItem().getId();
        version.outputItemName = recipe.getOutputItem().getName();
        version.yieldQuantity = recipe.getYieldQuantity();
        version.changedBy = changedBy;

        recipe.getItems().forEach(recipeItem ->
                version.items.add(RecipeVersionItem.snapshotOf(version, recipeItem)));

        return version;
    }

    public Long getId() {
        return id;
    }

    public Recipe getRecipe() {
        return recipe;
    }

    public int getVersionNumber() {
        return versionNumber;
    }

    public String getName() {
        return name;
    }

    public Long getOutputItemId() {
        return outputItemId;
    }

    public String getOutputItemName() {
        return outputItemName;
    }

    public BigDecimal getYieldQuantity() {
        return yieldQuantity;
    }

    public String getChangedBy() {
        return changedBy;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public List<RecipeVersionItem> getItems() {
        return Collections.unmodifiableList(items);
    }
}
