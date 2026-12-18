package br.com.bratatouille.management.production.repository;

import br.com.bratatouille.management.production.entity.TastingPot;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface TastingPotRepository extends JpaRepository<TastingPot, Long> {

    @Query("""
            SELECT t FROM TastingPot t
            JOIN FETCH t.production p
            JOIN FETCH p.recipe r
            JOIN FETCH r.outputItem
            ORDER BY t.createdAt DESC, t.id DESC
            """)
    List<TastingPot> findAllWithDetails();

    @Query("""
            SELECT t FROM TastingPot t
            JOIN FETCH t.production p
            JOIN FETCH p.recipe r
            JOIN FETCH r.outputItem
            WHERE t.id = :id
            """)
    Optional<TastingPot> findByIdWithDetails(Long id);

    @Query("""
            SELECT COALESCE(SUM(t.quantity), 0)
            FROM TastingPot t
            WHERE t.production.id = :productionId
            """)
    long sumQuantityByProductionId(Long productionId);

    @Query("""
            SELECT t.production.id, COALESCE(SUM(t.quantity), 0)
            FROM TastingPot t
            WHERE t.production.id IN :productionIds
            GROUP BY t.production.id
            """)
    List<Object[]> sumQuantitiesByProductionIds(Collection<Long> productionIds);
}
