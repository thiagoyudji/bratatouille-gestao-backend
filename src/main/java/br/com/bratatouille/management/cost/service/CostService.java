package br.com.bratatouille.management.cost.service;

import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.stock.entry.repository.ZeroCostEntryRepository;
import br.com.bratatouille.management.stockLot.service.StockLotService;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

/**
 * Real cost after PR-B comes from stock lots (the prices really paid), never
 * from an average of the purchase history. This service keeps the small
 * read-only cost queries the rest of the system uses, all of them lot-based:
 * the reference unit cost of an item is the price of its oldest lot still
 * available, and the value of the stock is the sum of the lots' remaining
 * values. An item with no available lot has an incomplete cost — it is
 * signalled, never disguised as zero.
 */
@Service
public class CostService {

    private final StockLotService stockLotService;
    private final ZeroCostEntryRepository zeroCostEntryRepository;

    public CostService(
            StockLotService stockLotService,
            ZeroCostEntryRepository zeroCostEntryRepository
    ) {
        this.stockLotService = stockLotService;
        this.zeroCostEntryRepository = zeroCostEntryRepository;
    }

    /** Reference unit cost: price of the oldest lot still in stock (zero when there is none). */
    public BigDecimal findUnitCost(Item item) {
        return stockLotService.findOldestAvailableUnitPrice(item).orElse(BigDecimal.ZERO);
    }

    public BigDecimal findRequiredUnitCost(Item item) {
        return stockLotService.findOldestAvailableUnitPrice(item)
                .filter(price -> price.compareTo(BigDecimal.ZERO) > 0)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Cost history not found for item: " + item.getName()));
    }

    public BigDecimal findUnitCostOrZero(Item item) {
        return findUnitCost(item);
    }

    /** Cost is incomplete when the item has no lot available to price it. */
    public boolean isCostIncomplete(Item item) {
        return !stockLotService.hasAvailableLot(item);
    }

    public boolean isCostIncomplete(BigDecimal unitCost) {
        return unitCost == null || unitCost.compareTo(BigDecimal.ZERO) == 0;
    }

    /** What the current stock of this item is worth, at the lots' real prices. */
    public BigDecimal findStockValue(Item item) {
        return stockLotService.findStockValue(item);
    }

    public boolean hasZeroCostImpact(Item item) {
        return zeroCostEntryRepository.sumQuantityByItemId(item.getId()).compareTo(BigDecimal.ZERO) > 0;
    }
}
