package br.com.bratatouille.management.purchase.repository;

import br.com.bratatouille.management.purchase.entity.PurchaseReimbursement;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PurchaseReimbursementRepository extends JpaRepository<PurchaseReimbursement, Long> {

    List<PurchaseReimbursement> findByPurchaseIdOrderByReimbursementDateAscIdAsc(Long purchaseId);
}
