package br.com.bratatouille.management.operationalCost.service;

import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovement;
import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovementDirection;
import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovementOrigin;
import br.com.bratatouille.management.companyAccount.repository.CompanyAccountMovementRepository;
import br.com.bratatouille.management.companyAccount.service.CompanyAccountService;
import br.com.bratatouille.management.financialClosing.service.FinancialClosingService;
import br.com.bratatouille.management.generated.model.CashFlowEntryResponse;
import br.com.bratatouille.management.generated.model.CashFlowSummaryResponse;
import br.com.bratatouille.management.generated.model.OperationalCostCreateRequest;
import br.com.bratatouille.management.generated.model.OperationalCostResponse;
import br.com.bratatouille.management.generated.model.OperationalCostSplitRequest;
import br.com.bratatouille.management.financial.service.FinancialService;
import br.com.bratatouille.management.operationalCost.repository.OperationalCostRepository;
import br.com.bratatouille.management.partner.entity.Partner;
import br.com.bratatouille.management.partner.entity.PartnerRole;
import br.com.bratatouille.management.partner.repository.PartnerRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class OperationalCostServiceIT {

    @Autowired
    private OperationalCostService operationalCostService;

    @Autowired
    private OperationalCostRepository operationalCostRepository;

    @Autowired
    private PartnerRepository partnerRepository;

    @Autowired
    private FinancialService financialService;

    @Autowired
    private FinancialClosingService financialClosingService;

    @Autowired
    private CompanyAccountService companyAccountService;

    @Autowired
    private CompanyAccountMovementRepository movementRepository;

    @Test
    void createOperationalCostPersistsSplitsAndImpactsCashFlow() {
        Partner payer = savePartner("Operational Cost Payer");
        Partner splitPartner = savePartner("Operational Cost Split");

        OperationalCostCreateRequest request = new OperationalCostCreateRequest();
        request.setCostDate(LocalDate.of(2026, 8, 10));
        request.setCategory(OperationalCostCreateRequest.CategoryEnum.FIXED);
        request.setPaidByPartnerId(payer.getId());
        request.setAmount(new BigDecimal("145.00"));
        request.setDescription("rent");

        OperationalCostSplitRequest split = new OperationalCostSplitRequest();
        split.setPartnerId(splitPartner.getId());
        split.setAmount(new BigDecimal("145.00"));
        request.setSplits(List.of(split));

        OperationalCostResponse response = operationalCostService.create(request);

        assertNotNull(response.getId());
        assertEquals(LocalDate.of(2026, 8, 10), response.getCostDate());
        assertEquals(new BigDecimal("145.00"), response.getAmount());
        assertEquals(1, response.getSplits().size());
        assertEquals(splitPartner.getId(), response.getSplits().get(0).getPartnerId());
        assertEquals(new BigDecimal("145.00"), response.getSplits().get(0).getOwedAmount());
        assertEquals(1L, operationalCostRepository.count());

        CashFlowSummaryResponse summary = financialService.getCashFlowByPeriod(
                LocalDate.of(2026, 8, 1),
                LocalDate.of(2026, 8, 31)
        );

        assertEquals(new BigDecimal("145.00"), summary.getTotalOut());
        assertEquals(1, summary.getEntries().stream()
                .filter(entry -> entry.getType() == CashFlowEntryResponse.TypeEnum.OPERATIONAL_COST)
                .count());

        CashFlowEntryResponse entry = summary.getEntries().stream()
                .filter(value -> value.getType() == CashFlowEntryResponse.TypeEnum.OPERATIONAL_COST)
                .findFirst()
                .orElseThrow();

        assertEquals(response.getId(), entry.getSourceId());
        assertEquals(new BigDecimal("145.00"), entry.getAmount());
    }

    @Test
    void createOperationalCostRejectsClosedPeriod() {
        LocalDate closedDate = LocalDate.of(2026, 8, 10);
        financialClosingService.closePeriod(closedDate, closedDate);

        Partner payer = savePartner("Closed Payer");
        Partner splitPartner = savePartner("Closed Split");

        OperationalCostCreateRequest request = new OperationalCostCreateRequest();
        request.setCostDate(closedDate);
        request.setCategory(OperationalCostCreateRequest.CategoryEnum.FIXED);
        request.setPaidByPartnerId(payer.getId());
        request.setAmount(new BigDecimal("50.00"));
        request.setDescription("blocked cost");

        OperationalCostSplitRequest split = new OperationalCostSplitRequest();
        split.setPartnerId(splitPartner.getId());
        split.setAmount(new BigDecimal("50.00"));
        request.setSplits(List.of(split));

        assertThrows(IllegalStateException.class, () -> operationalCostService.create(request));
        assertEquals(0L, operationalCostRepository.count());
    }

    @Test
    void createCompanyPaidOperationalCostPostsCompanyAccountExit() {
        BigDecimal balanceBefore = companyAccountService.getSummary().getBalance();

        OperationalCostCreateRequest request = new OperationalCostCreateRequest();
        request.setCostDate(LocalDate.of(2026, 8, 10));
        request.setCategory(OperationalCostCreateRequest.CategoryEnum.VARIABLE);
        request.setAmount(new BigDecimal("58.94"));
        request.setDescription("freight - pots supplier");

        OperationalCostResponse response = operationalCostService.create(request);

        assertNotNull(response.getId());
        assertNull(response.getPaidByPartnerId());
        assertNull(response.getPaidByPartnerName());
        assertEquals(0, response.getSplits().size());
        assertEquals(1L, operationalCostRepository.count());

        List<CompanyAccountMovement> movements = movementRepository.findAll().stream()
                .filter(movement -> movement.getOrigin() == CompanyAccountMovementOrigin.COMPANY_OPERATIONAL_COST)
                .toList();
        assertEquals(1, movements.size());

        CompanyAccountMovement movement = movements.get(0);
        assertEquals(CompanyAccountMovementDirection.EXIT, movement.getDirection());
        assertEquals(new BigDecimal("58.94"), movement.getAmount());
        assertEquals(LocalDate.of(2026, 8, 10), movement.getMovementDate());
        assertEquals(response.getId(), movement.getReferenceId());

        assertEquals(
                balanceBefore.subtract(new BigDecimal("58.94")),
                companyAccountService.getSummary().getBalance()
        );

        // The cash flow still shows the spend (it is company cash out),
        // just not attributed to any partner.
        CashFlowSummaryResponse summary = financialService.getCashFlowByPeriod(
                LocalDate.of(2026, 8, 1),
                LocalDate.of(2026, 8, 31)
        );

        CashFlowEntryResponse entry = summary.getEntries().stream()
                .filter(value -> value.getType() == CashFlowEntryResponse.TypeEnum.OPERATIONAL_COST)
                .findFirst()
                .orElseThrow();
        assertEquals(response.getId(), entry.getSourceId());
        assertNull(entry.getPartnerId());
    }

    @Test
    void createCompanyPaidOperationalCostWithSplitsIsRefused() {
        Partner splitPartner = savePartner("Company Split Refused");

        OperationalCostCreateRequest request = new OperationalCostCreateRequest();
        request.setCostDate(LocalDate.of(2026, 8, 10));
        request.setCategory(OperationalCostCreateRequest.CategoryEnum.VARIABLE);
        request.setAmount(new BigDecimal("58.94"));
        request.setDescription("freight with splits");

        OperationalCostSplitRequest split = new OperationalCostSplitRequest();
        split.setPartnerId(splitPartner.getId());
        split.setAmount(new BigDecimal("58.94"));
        request.setSplits(List.of(split));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> operationalCostService.create(request)
        );
        assertEquals(
                "splits are not allowed when the company pays the operational cost",
                exception.getMessage()
        );
        assertEquals(0L, operationalCostRepository.count());
        assertEquals(0, movementRepository.findAll().stream()
                .filter(movement -> movement.getOrigin() == CompanyAccountMovementOrigin.COMPANY_OPERATIONAL_COST)
                .count());
    }

    private Partner savePartner(String name) {
        return partnerRepository.save(new Partner(
                name,
                true,
                new BigDecimal("0.00"),
                LocalDateTime.of(2026, 8, 4, 10, 0),
                Set.of(PartnerRole.ADMIN)
        ));
    }
}
