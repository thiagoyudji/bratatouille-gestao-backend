package br.com.bratatouille.management.companyAccount.repository;

import br.com.bratatouille.management.companyAccount.entity.CompanyAccount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface CompanyAccountRepository extends JpaRepository<CompanyAccount, Long> {
}
