package br.com.bratatouille.management.productionNeed.repository;

import br.com.bratatouille.management.productionNeed.entity.OrderProductionNeed;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface OrderProductionNeedRepository extends JpaRepository<OrderProductionNeed, Long> {

    Optional<OrderProductionNeed> findBySalesOrderId(Long salesOrderId);
}
