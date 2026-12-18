package br.com.bratatouille.management.companyAccount.repository;

import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovement;
import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovementDirection;
import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovementOrigin;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Repository
public interface CompanyAccountMovementRepository extends JpaRepository<CompanyAccountMovement, Long> {

    @Query("""
            SELECT COALESCE(SUM(m.amount), 0)
            FROM CompanyAccountMovement m
            WHERE m.direction = :direction
            """)
    BigDecimal sumAmountByDirection(@Param("direction") CompanyAccountMovementDirection direction);

    @Query("""
            SELECT COALESCE(SUM(m.amount), 0)
            FROM CompanyAccountMovement m
            WHERE m.direction = :direction
              AND m.movementDate >= :from
              AND m.movementDate <= :to
            """)
    BigDecimal sumAmountByDirectionAndPeriod(
            @Param("direction") CompanyAccountMovementDirection direction,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to
    );

    boolean existsByOrigin(CompanyAccountMovementOrigin origin);

    boolean existsByReferenceTypeAndReferenceIdAndOriginAndDirection(
            String referenceType,
            Long referenceId,
            CompanyAccountMovementOrigin origin,
            CompanyAccountMovementDirection direction
    );

    @Query("""
            SELECT m
            FROM CompanyAccountMovement m
            WHERE (:from IS NULL OR m.movementDate >= :from)
              AND (:to IS NULL OR m.movementDate <= :to)
            ORDER BY m.movementDate DESC, m.id DESC
            """)
    List<CompanyAccountMovement> findStatement(
            @Param("from") LocalDate from,
            @Param("to") LocalDate to
    );
}
