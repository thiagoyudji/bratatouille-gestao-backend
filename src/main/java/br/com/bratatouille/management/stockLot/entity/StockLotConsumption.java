package br.com.bratatouille.management.stockLot.entity;

import br.com.bratatouille.management.common.util.MoneyUtils;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Permanent record of one lot drain: which lot, how much of it, and how much
 * that part really cost. This is what makes a production's cost traceable
 * purchase by purchase (PR-B).
 */
@Entity
@Table(name = "stock_lot_consumptions")
public class StockLotConsumption {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "stock_lot_id", nullable = false)
    private StockLot stockLot;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private StockLotConsumptionSource sourceType;

    @Column(name = "source_id")
    private Long sourceId;

    @Column(name = "production_item_id")
    private Long productionItemId;

    @Column(nullable = false, precision = 19, scale = 3)
    private BigDecimal quantity;

    @Column(nullable = false, precision = 19, scale = 6)
    private BigDecimal unitPrice;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal totalValue;

    @CreationTimestamp
    private LocalDateTime createdAt;

    protected StockLotConsumption() {
    }

    private StockLotConsumption(
            StockLot stockLot,
            StockLotConsumptionSource sourceType,
            Long sourceId,
            Long productionItemId,
            BigDecimal quantity
    ) {
        if (stockLot == null) {
            throw new IllegalArgumentException("stockLot is required");
        }
        if (sourceType == null) {
            throw new IllegalArgumentException("sourceType is required");
        }
        if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("quantity must be greater than zero");
        }

        this.stockLot = stockLot;
        this.sourceType = sourceType;
        this.sourceId = sourceId;
        this.productionItemId = productionItemId;
        this.quantity = quantity;
        this.unitPrice = stockLot.getUnitPrice();
        this.totalValue = MoneyUtils.normalize(stockLot.getUnitPrice().multiply(quantity));
    }

    public static StockLotConsumption create(
            StockLot stockLot,
            StockLotConsumptionSource sourceType,
            Long sourceId,
            Long productionItemId,
            BigDecimal quantity
    ) {
        return new StockLotConsumption(stockLot, sourceType, sourceId, productionItemId, quantity);
    }

    public Long getId() {
        return id;
    }

    public StockLot getStockLot() {
        return stockLot;
    }

    public StockLotConsumptionSource getSourceType() {
        return sourceType;
    }

    public Long getSourceId() {
        return sourceId;
    }

    public Long getProductionItemId() {
        return productionItemId;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }

    public BigDecimal getTotalValue() {
        return totalValue;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
