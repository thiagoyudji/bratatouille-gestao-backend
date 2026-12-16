package br.com.bratatouille.management.companyAccount.controller;

import br.com.bratatouille.management.companyAccount.service.CompanyAccountService;
import br.com.bratatouille.management.generated.api.CompanyAccountApiDelegate;
import br.com.bratatouille.management.generated.model.CompanyAccountAdjustmentRequest;
import br.com.bratatouille.management.generated.model.CompanyAccountMovementResponse;
import br.com.bratatouille.management.generated.model.CompanyAccountOpeningBalanceRequest;
import br.com.bratatouille.management.generated.model.CompanyAccountResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;

@Component
public class CompanyAccountApiDelegateImpl implements CompanyAccountApiDelegate {

    private final CompanyAccountService companyAccountService;

    public CompanyAccountApiDelegateImpl(CompanyAccountService companyAccountService) {
        this.companyAccountService = companyAccountService;
    }

    @Override
    public ResponseEntity<CompanyAccountResponse> getCompanyAccount() {
        return ResponseEntity.ok(companyAccountService.getSummary());
    }

    @Override
    public ResponseEntity<List<CompanyAccountMovementResponse>> findCompanyAccountMovements(LocalDate from, LocalDate to) {
        return ResponseEntity.ok(companyAccountService.findMovements(from, to));
    }

    @Override
    public ResponseEntity<CompanyAccountMovementResponse> postCompanyAccountOpeningBalance(
            CompanyAccountOpeningBalanceRequest companyAccountOpeningBalanceRequest) {
        return ResponseEntity.ok(companyAccountService.postOpeningBalance(companyAccountOpeningBalanceRequest));
    }

    @Override
    public ResponseEntity<CompanyAccountMovementResponse> createCompanyAccountAdjustment(
            CompanyAccountAdjustmentRequest companyAccountAdjustmentRequest) {
        return ResponseEntity.ok(companyAccountService.createAdjustment(companyAccountAdjustmentRequest));
    }
}
