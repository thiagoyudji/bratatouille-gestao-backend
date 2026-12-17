package br.com.bratatouille.management.recipe.entity;

import br.com.bratatouille.management.item.entity.Item;
import jakarta.persistence.*;

import java.math.BigDecimal;

/**
 * One line of a {@link RecipeVersion} snapshot. Item name, type and unit
 * are copied as plain values (not only referenced) so the version keeps
 * showing the card exactly as it was, even if the item is later renamed
 * or has its unit changed.
 */
@Entity
@Table(name = "recipe_version_items")
public class RecipeVersionItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "recipe_version_id", nullable = false)
    private RecipeVersion version;

    @Column(name = "item_id", nullable = false)
    private Long itemId;

    @Column(name = "item_name")
    private String itemName;

    @Column(name = "item_type", nullable = false)
    private String itemType;

    @Column(nullable = false)
    private String unit;

    @Column(nullable = false, precision = 19, scale = 3)
    private BigDecimal quantity;

    protected RecipeVersionItem() {
    }

    public static RecipeVersionItem snapshotOf(RecipeVersion version, RecipeItem recipeItem) {
        if (version == null) {
            throw new IllegalArgumentException("version is required");
        }

        if (recipeItem == null) {
            throw new IllegalArgumentException("recipeItem is required");
        }

        Item item = recipeItem.getItem();

        RecipeVersionItem snapshot = new RecipeVersionItem();
        snapshot.version = version;
        snapshot.itemId = item.getId();
        snapshot.itemName = item.getName();
        snapshot.itemType = item.getType().name();
        snapshot.unit = item.getBaseUnit().name();
        snapshot.quantity = recipeItem.getQuantity();

        return snapshot;
    }

    public Long getId() {
        return id;
    }

    public RecipeVersion getVersion() {
        return version;
    }

    public Long getItemId() {
        return itemId;
    }

    public String getItemName() {
        return itemName;
    }

    public String getItemType() {
        return itemType;
    }

    public String getUnit() {
        return unit;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }
}
