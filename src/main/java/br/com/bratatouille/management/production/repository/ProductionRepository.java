package br.com.bratatouille.management.production.repository;

import br.com.bratatouille.management.production.entity.Production;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface ProductionRepository extends JpaRepository<Production, Long> {

    @Query("""
        SELECT DISTINCT p FROM Production p
        LEFT JOIN FETCH p.items
        LEFT JOIN FETCH p.lot
        JOIN FETCH p.recipe r
        JOIN FETCH r.outputItem
        ORDER BY p.id
        """)
    List<Production> findAllWithDetails();

    @Query("""
        SELECT p FROM Production p
        LEFT JOIN FETCH p.items
        LEFT JOIN FETCH p.lot
        JOIN FETCH p.recipe r
        JOIN FETCH r.outputItem
        WHERE p.id = :id
        """)
    Optional<Production> findByIdWithDetails(Long id);

    @Query("""
        SELECT COALESCE(SUM(p.totalCost), 0)
        FROM Production p
        WHERE p.productionDate BETWEEN :startDate AND :endDate
        """)
    BigDecimal sumTotalCostByProductionDateBetween(LocalDate startDate, LocalDate endDate);

    @Query("""
        SELECT COALESCE(SUM(p.totalCost) / NULLIF(SUM(p.producedQuantity), 0), 0)
        FROM Production p
        WHERE p.recipe.outputItem.id = :itemId
    """)
    BigDecimal findAverageUnitCostByOutputItemId(Long itemId);

    @Query("""
    SELECT COALESCE(SUM(p.totalCost), 0)
    FROM Production p
    WHERE p.recipe.outputItem.id = :itemId
""")
    BigDecimal sumTotalCostByOutputItemId(Long itemId);

    List<Production> findByProductionDateBetween(LocalDate startDate, LocalDate endDate);

    @Query("""
        SELECT COALESCE(SUM(p.producedQuantity), 0)
        FROM Production p
        WHERE p.productionDate BETWEEN :startDate AND :endDate
        """)
    BigDecimal sumProducedQuantityByProductionDateBetween(LocalDate startDate, LocalDate endDate);

    @Query("""
        SELECT DISTINCT p FROM Production p
        LEFT JOIN FETCH p.items
        WHERE p.recipe.id = :recipeId
        ORDER BY p.id
        """)
    List<Production> findByRecipeIdWithItems(Long recipeId);

    @Query("""
    SELECT COALESCE(SUM(p.producedQuantity), 0)
    FROM Production p
    WHERE p.recipe.outputItem.id = :itemId
""")
    BigDecimal sumProducedQuantityByOutputItemId(Long itemId);
}