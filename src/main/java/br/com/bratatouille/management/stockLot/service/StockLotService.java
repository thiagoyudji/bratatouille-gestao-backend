package br.com.bratatouille.management.stockLot.service;

import br.com.bratatouille.management.common.util.MoneyUtils;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.production.entity.Production;
import br.com.bratatouille.management.purchase.entity.PurchaseItem;
import br.com.bratatouille.management.stockLot.domain.LotConsumptionResult;
import br.com.bratatouille.management.stockLot.entity.StockLot;
import br.com.bratatouille.management.stockLot.entity.StockLotConsumption;
import br.com.bratatouille.management.stockLot.entity.StockLotConsumptionSource;
import br.com.bratatouille.management.stockLot.entity.StockLotOrigin;
import br.com.bratatouille.management.stockLot.repository.StockLotConsumptionRepository;
import br.com.bratatouille.management.stockLot.repository.StockLotRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Stock lots with real prices (PR-B rule 1). Entries are born as lots;
 * outflows drain the oldest lots first and record each drain, so the cost
 * of a production is the sum of what its consumed purchases really cost.
 */
@Service
public class StockLotService {

    private final StockLotRepository stockLotRepository;
    private final StockLotConsumptionRepository consumptionRepository;

    public StockLotService(
            StockLotRepository stockLotRepository,
            StockLotConsumptionRepository consumptionRepository
    ) {
        this.stockLotRepository = stockLotRepository;
        this.consumptionRepository = consumptionRepository;
    }

    @Transactional
    public StockLot createPurchaseLot(PurchaseItem purchaseItem, LocalDate purchaseDate) {
        BigDecimal unitPrice = purchaseItem.getTotalValue()
                .divide(purchaseItem.getQuantity(), 6, RoundingMode.HALF_UP);

        return stockLotRepository.save(StockLot.create(
                purchaseItem.getItem(),
                purchaseItem,
                null,
                StockLotOrigin.PURCHASE,
                purchaseDate,
                purchaseItem.getQuantity(),
                unitPrice
        ));
    }

    @Transactional
    public StockLot createZeroCostLot(Item item, LocalDate entryDate, BigDecimal quantity) {
        // A zero-cost entry is a lot worth R$ 0: that is its real value
        // (PR-B rule 1.4). It is not diluted and not averaged into anything.
        return stockLotRepository.save(StockLot.create(
                item,
                null,
                null,
                StockLotOrigin.ZERO_COST,
                entryDate,
                quantity,
                BigDecimal.ZERO
        ));
    }

    @Transactional
    public StockLot createProductionLot(Production production) {
        BigDecimal unitPrice = production.getTotalCost()
                .divide(production.getProducedQuantity(), 6, RoundingMode.HALF_UP);

        return stockLotRepository.save(StockLot.create(
                production.getRecipe().getOutputItem(),
                null,
                production,
                StockLotOrigin.PRODUCTION,
                production.getProductionDate(),
                production.getProducedQuantity(),
                unitPrice
        ));
    }

    /**
     * Drains {@code quantity} of {@code item} from the oldest lots first,
     * recording one consumption row per drained lot. When the lots do not
     * cover the whole quantity, the result is marked incomplete — the
     * uncovered part is never priced by an average or hidden as zero.
     */
    @Transactional
    public LotConsumptionResult consume(
            Item item,
            BigDecimal quantity,
            StockLotConsumptionSource sourceType,
            Long sourceId,
            Long productionItemId
    ) {
        List<StockLot> lots = stockLotRepository
                .findByItemIdAndRemainingQuantityGreaterThanOrderByLotDateAscIdAsc(item.getId(), BigDecimal.ZERO);

        BigDecimal stillNeeded = quantity;
        BigDecimal covered = BigDecimal.ZERO;
        BigDecimal totalValue = BigDecimal.ZERO;

        for (StockLot lot : lots) {
            if (stillNeeded.compareTo(BigDecimal.ZERO) <= 0) {
                break;
            }
            BigDecimal drained = lot.consume(stillNeeded);
            if (drained.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            stockLotRepository.save(lot);
            StockLotConsumption consumption = consumptionRepository.save(
                    StockLotConsumption.create(lot, sourceType, sourceId, productionItemId, drained)
            );
            covered = covered.add(drained);
            totalValue = totalValue.add(consumption.getTotalValue());
            stillNeeded = stillNeeded.subtract(drained);
        }

        return new LotConsumptionResult(
                MoneyUtils.normalize(totalValue),
                covered,
                covered.compareTo(quantity) >= 0
        );
    }

    /**
     * Dry run of {@link #consume}: the real value the oldest lots would give
     * for {@code quantity}, without draining or recording anything.
     */
    @Transactional(readOnly = true)
    public LotConsumptionResult quoteConsumption(Item item, BigDecimal quantity) {
        List<StockLot> lots = stockLotRepository
                .findByItemIdAndRemainingQuantityGreaterThanOrderByLotDateAscIdAsc(item.getId(), BigDecimal.ZERO);

        BigDecimal stillNeeded = quantity;
        BigDecimal covered = BigDecimal.ZERO;
        BigDecimal totalValue = BigDecimal.ZERO;

        for (StockLot lot : lots) {
            if (stillNeeded.compareTo(BigDecimal.ZERO) <= 0) {
                break;
            }
            BigDecimal drained = lot.getRemainingQuantity().min(stillNeeded);
            covered = covered.add(drained);
            totalValue = totalValue.add(lot.getUnitPrice().multiply(drained));
            stillNeeded = stillNeeded.subtract(drained);
        }

        return new LotConsumptionResult(
                MoneyUtils.normalize(totalValue),
                covered,
                covered.compareTo(quantity) >= 0
        );
    }

    @Transactional(readOnly = true)
    public boolean hasAvailableLot(Item item) {
        return stockLotRepository.sumRemainingQuantityByItemId(item.getId())
                .compareTo(BigDecimal.ZERO) > 0;
    }

    /** What the stock of this item is worth now: sum of the lots' remaining values. */
    @Transactional(readOnly = true)
    public BigDecimal findStockValue(Item item) {
        return MoneyUtils.normalize(stockLotRepository.sumRemainingValueByItemId(item.getId()));
    }

    /** Unit price of the oldest lot still available (the next real cost). */
    @Transactional(readOnly = true)
    public Optional<BigDecimal> findOldestAvailableUnitPrice(Item item) {
        return stockLotRepository
                .findByItemIdAndRemainingQuantityGreaterThanOrderByLotDateAscIdAsc(item.getId(), BigDecimal.ZERO)
                .stream()
                .findFirst()
                .map(StockLot::getUnitPrice);
    }

    /**
     * Highest price ever paid for the item (simulation ceiling, PR-B rule 3).
     * Empty when the item was never bought: the simulation must then say
     * "no price reference" instead of pretending a zero.
     */
    @Transactional(readOnly = true)
    public Optional<BigDecimal> findHighestPurchaseUnitPrice(Item item) {
        return Optional.ofNullable(
                stockLotRepository.findHighestPurchaseUnitPriceByItemId(item.getId()));
    }

    @Transactional(readOnly = true)
    public Optional<StockLot> findProductionLot(Production production) {
        return stockLotRepository.findByProductionId(production.getId());
    }

    @Transactional
    public void applyOverheadToProductionLot(Production production, BigDecimal allocatedOverhead) {
        stockLotRepository.findByProductionId(production.getId())
                .ifPresent(lot -> {
                    lot.applyAllocatedOverhead(allocatedOverhead);
                    stockLotRepository.save(lot);
                });
    }
}
