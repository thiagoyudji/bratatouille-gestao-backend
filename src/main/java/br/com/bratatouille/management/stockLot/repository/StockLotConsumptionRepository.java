package br.com.bratatouille.management.stockLot.repository;

import br.com.bratatouille.management.stockLot.entity.StockLotConsumption;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface StockLotConsumptionRepository extends JpaRepository<StockLotConsumption, Long> {

    List<StockLotConsumption> findByProductionItemId(Long productionItemId);

    List<StockLotConsumption> findBySourceTypeAndSourceId(
            br.com.bratatouille.management.stockLot.entity.StockLotConsumptionSource sourceType,
            Long sourceId);
}
