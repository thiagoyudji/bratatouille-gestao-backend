package br.com.bratatouille.management.stockLot.entity;

import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.production.entity.Production;
import br.com.bratatouille.management.purchase.entity.PurchaseItem;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * One entry of stock at the price that was really paid for it (PR-B).
 * Every stock entry is born as a lot: a purchase, a zero-cost entry, a
 * production output, or the opening lot created by the migration.
 * Consumption always drains lots from the oldest to the newest
 * (ordering: lotDate, then id as a deterministic tie-break).
 */
@Entity
@Table(name = "stock_lots")
public class StockLot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "item_id", nullable = false)
    private Item item;

    @ManyToOne
    @JoinColumn(name = "purchase_item_id")
    private PurchaseItem purchaseItem;

    @ManyToOne
    @JoinColumn(name = "production_id")
    private Production production;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private StockLotOrigin origin;

    @Column(nullable = false)
    private LocalDate lotDate;

    @Column(nullable = false, precision = 19, scale = 3)
    private BigDecimal initialQuantity;

    @Column(nullable = false, precision = 19, scale = 3)
    private BigDecimal remainingQuantity;

    @Column(nullable = false, precision = 19, scale = 6)
    private BigDecimal unitPrice;

    @CreationTimestamp
    private LocalDateTime createdAt;

    protected StockLot() {
    }

    private StockLot(
            Item item,
            PurchaseItem purchaseItem,
            Production production,
            StockLotOrigin origin,
            LocalDate lotDate,
            BigDecimal quantity,
            BigDecimal unitPrice
    ) {
        validate(item, origin, lotDate, quantity, unitPrice);

        this.item = item;
        this.purchaseItem = purchaseItem;
        this.production = production;
        this.origin = origin;
        this.lotDate = lotDate;
        this.initialQuantity = quantity;
        this.remainingQuantity = quantity;
        this.unitPrice = unitPrice;
    }

    public static StockLot create(
            Item item,
            PurchaseItem purchaseItem,
            Production production,
            StockLotOrigin origin,
            LocalDate lotDate,
            BigDecimal quantity,
            BigDecimal unitPrice
    ) {
        return new StockLot(item, purchaseItem, production, origin, lotDate, quantity, unitPrice);
    }

    private static void validate(
            Item item,
            StockLotOrigin origin,
            LocalDate lotDate,
            BigDecimal quantity,
            BigDecimal unitPrice
    ) {
        if (item == null) {
            throw new IllegalArgumentException("item is required");
        }
        if (origin == null) {
            throw new IllegalArgumentException("origin is required");
        }
        if (lotDate == null) {
            throw new IllegalArgumentException("lotDate is required");
        }
        if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("quantity must be greater than zero");
        }
        if (unitPrice == null || unitPrice.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("unitPrice cannot be negative");
        }
    }

    /** Drains up to {@code quantity} from this lot; returns the drained amount. */
    public BigDecimal consume(BigDecimal quantity) {
        BigDecimal drained = remainingQuantity.min(quantity);
        remainingQuantity = remainingQuantity.subtract(drained);
        return drained;
    }

    /** Value still sitting in this lot: remaining quantity at its real price. */
    public BigDecimal remainingValue() {
        return remainingQuantity.multiply(unitPrice);
    }

    /**
     * After the month closing allocates general costs to the production that
     * created this lot, the lot unit price becomes the real full cost.
     */
    public void applyAllocatedOverhead(BigDecimal allocatedOverhead) {
        if (allocatedOverhead == null || allocatedOverhead.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("allocatedOverhead cannot be negative");
        }
        BigDecimal totalValue = initialQuantity.multiply(unitPrice).add(allocatedOverhead);
        this.unitPrice = totalValue.divide(initialQuantity, 6, java.math.RoundingMode.HALF_UP);
    }

    public Long getId() {
        return id;
    }

    public Item getItem() {
        return item;
    }

    public PurchaseItem getPurchaseItem() {
        return purchaseItem;
    }

    public Production getProduction() {
        return production;
    }

    public StockLotOrigin getOrigin() {
        return origin;
    }

    public LocalDate getLotDate() {
        return lotDate;
    }

    public BigDecimal getInitialQuantity() {
        return initialQuantity;
    }

    public BigDecimal getRemainingQuantity() {
        return remainingQuantity;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
