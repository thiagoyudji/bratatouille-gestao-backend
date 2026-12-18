package br.com.bratatouille.management.stockLot.repository;

import br.com.bratatouille.management.stockLot.entity.StockLot;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

public interface StockLotRepository extends JpaRepository<StockLot, Long> {

    /**
     * Consumption order is deterministic: oldest lot first; the lot id is the
     * tie-break for lots created on the same date (PR-B rule 1).
     */
    List<StockLot> findByItemIdAndRemainingQuantityGreaterThanOrderByLotDateAscIdAsc(
            Long itemId, BigDecimal zero);

    List<StockLot> findByItemIdOrderByLotDateAscIdAsc(Long itemId);

    Optional<StockLot> findByProductionId(Long productionId);

    List<StockLot> findByProductionIdIn(List<Long> productionIds);

    @Query("select coalesce(sum(l.remainingQuantity * l.unitPrice), 0) from StockLot l where l.item.id = :itemId")
    BigDecimal sumRemainingValueByItemId(@Param("itemId") Long itemId);

    @Query("select coalesce(sum(l.remainingQuantity), 0) from StockLot l where l.item.id = :itemId")
    BigDecimal sumRemainingQuantityByItemId(@Param("itemId") Long itemId);

    /**
     * Highest unit price ever paid for the item, over every purchase lot in
     * the whole history (opening lots carry the old average price, as decided
     * for the migration). Used only by the simulation ceiling (PR-B rule 3).
     */
    @Query("select max(l.unitPrice) from StockLot l where l.item.id = :itemId and l.origin in ('PURCHASE', 'OPENING')")
    BigDecimal findHighestPurchaseUnitPriceByItemId(@Param("itemId") Long itemId);
}
