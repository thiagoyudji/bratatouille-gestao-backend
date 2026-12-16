package br.com.bratatouille.management.companyAccount.service;

import br.com.bratatouille.management.generated.model.CompanyAccountAdjustmentRequest;
import br.com.bratatouille.management.generated.model.CompanyAccountMovementResponse;
import br.com.bratatouille.management.generated.model.CompanyAccountOpeningBalanceRequest;
import br.com.bratatouille.management.generated.model.CompanyAccountResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Conta da Empresa: the account surface rules — the balance is derived from
 * the append-only ledger, the opening balance is unique and posted by the
 * owner with the real cash, and a manual adjustment always carries a reason.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class CompanyAccountServiceIT {

    @Autowired
    private CompanyAccountService companyAccountService;

    private CompanyAccountOpeningBalanceRequest openingBalance(String amount, LocalDate date) {
        CompanyAccountOpeningBalanceRequest request = new CompanyAccountOpeningBalanceRequest();
        request.setMovementDate(date);
        request.setAmount(new BigDecimal(amount));
        return request;
    }

    private CompanyAccountAdjustmentRequest adjustment(
            String amount, CompanyAccountAdjustmentRequest.DirectionEnum direction, LocalDate date, String reason) {
        CompanyAccountAdjustmentRequest request = new CompanyAccountAdjustmentRequest();
        request.setMovementDate(date);
        request.setDirection(direction);
        request.setAmount(new BigDecimal(amount));
        request.setReason(reason);
        return request;
    }

    @Test
    void accountStartsAtZeroWithOpeningBalanceNotPosted() {
        CompanyAccountResponse summary = companyAccountService.getSummary();

        assertEquals(0, summary.getBalance().compareTo(BigDecimal.ZERO));
        assertFalse(summary.getOpeningBalancePosted());
    }

    @Test
    void openingBalancePostsAnEntryAndMarksTheAccountAsPosted() {
        CompanyAccountMovementResponse movement = companyAccountService.postOpeningBalance(
                openingBalance("1000.00", LocalDate.of(2026, 12, 1)));

        assertEquals(CompanyAccountMovementResponse.OriginEnum.OPENING_BALANCE, movement.getOrigin());
        assertEquals(CompanyAccountMovementResponse.DirectionEnum.ENTRY, movement.getDirection());
        assertEquals(0, movement.getAmount().compareTo(new BigDecimal("1000.00")));
        assertEquals(0, movement.getBalanceAfter().compareTo(new BigDecimal("1000.00")));

        CompanyAccountResponse summary = companyAccountService.getSummary();
        assertEquals(0, summary.getBalance().compareTo(new BigDecimal("1000.00")));
        assertTrue(summary.getOpeningBalancePosted());
    }

    @Test
    void secondOpeningBalanceIsRejected() {
        companyAccountService.postOpeningBalance(openingBalance("100.00", LocalDate.of(2026, 12, 1)));

        assertThrows(IllegalStateException.class, () -> companyAccountService.postOpeningBalance(
                openingBalance("50.00", LocalDate.of(2026, 12, 2))));
    }

    @Test
    void openingBalanceRequiresPositiveAmount() {
        assertThrows(IllegalArgumentException.class, () -> companyAccountService.postOpeningBalance(
                openingBalance("0.00", LocalDate.of(2026, 12, 1))));
    }

    @Test
    void adjustmentRequiresAReason() {
        assertThrows(IllegalArgumentException.class, () -> companyAccountService.createAdjustment(
                adjustment("10.00", CompanyAccountAdjustmentRequest.DirectionEnum.ENTRY,
                        LocalDate.of(2026, 12, 10), "  ")));
    }

    @Test
    void adjustmentsMoveTheDerivedBalance() {
        companyAccountService.postOpeningBalance(openingBalance("500.00", LocalDate.of(2026, 12, 1)));
        companyAccountService.createAdjustment(adjustment(
                "200.00", CompanyAccountAdjustmentRequest.DirectionEnum.ENTRY,
                LocalDate.of(2026, 12, 5), "Cash counted above the recorded balance"));
        CompanyAccountMovementResponse exit = companyAccountService.createAdjustment(adjustment(
                "50.00", CompanyAccountAdjustmentRequest.DirectionEnum.EXIT,
                LocalDate.of(2026, 12, 6), "Bank fee not recorded anywhere else"));

        assertEquals(0, exit.getBalanceAfter().compareTo(new BigDecimal("650.00")));
        assertEquals("Bank fee not recorded anywhere else", exit.getDescription());
        assertEquals(CompanyAccountMovementResponse.OriginEnum.MANUAL_ADJUSTMENT, exit.getOrigin());

        CompanyAccountResponse summary = companyAccountService.getSummary();
        assertEquals(0, summary.getBalance().compareTo(new BigDecimal("650.00")));
    }

    @Test
    void statementFiltersByPeriodInclusivelyAndReturnsNewestFirst() {
        companyAccountService.createAdjustment(adjustment(
                "10.00", CompanyAccountAdjustmentRequest.DirectionEnum.ENTRY,
                        LocalDate.of(2026, 11, 30), "Before the period"));
        companyAccountService.createAdjustment(adjustment(
                "20.00", CompanyAccountAdjustmentRequest.DirectionEnum.ENTRY,
                        LocalDate.of(2026, 12, 1), "First day of the period"));
        companyAccountService.createAdjustment(adjustment(
                "30.00", CompanyAccountAdjustmentRequest.DirectionEnum.ENTRY,
                        LocalDate.of(2026, 12, 31), "Last day of the period"));
        companyAccountService.createAdjustment(adjustment(
                "40.00", CompanyAccountAdjustmentRequest.DirectionEnum.ENTRY,
                        LocalDate.of(2027, 1, 1), "After the period"));

        List<CompanyAccountMovementResponse> december = companyAccountService.findMovements(
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31));

        assertEquals(2, december.size());
        assertEquals(LocalDate.of(2026, 12, 31), december.get(0).getMovementDate());
        assertEquals(LocalDate.of(2026, 12, 1), december.get(1).getMovementDate());

        assertEquals(4, companyAccountService.findMovements(null, null).size());
    }

    @Test
    void statementRejectsInvertedPeriod() {
        assertThrows(IllegalArgumentException.class, () -> companyAccountService.findMovements(
                LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 1)));
    }

    @Test
    void summaryTotalsCoverTheCurrentMonthOnly() {
        LocalDate today = LocalDate.now();
        companyAccountService.createAdjustment(adjustment(
                "300.00", CompanyAccountAdjustmentRequest.DirectionEnum.ENTRY, today, "In this month"));
        companyAccountService.createAdjustment(adjustment(
                "120.00", CompanyAccountAdjustmentRequest.DirectionEnum.EXIT, today, "Out this month"));
        companyAccountService.createAdjustment(adjustment(
                "999.00", CompanyAccountAdjustmentRequest.DirectionEnum.ENTRY,
                today.minusMonths(2), "Two months ago"));

        CompanyAccountResponse summary = companyAccountService.getSummary();

        assertEquals(YearMonth.now().toString(), summary.getCurrentMonth());
        assertEquals(0, summary.getCurrentMonthTotalEntries().compareTo(new BigDecimal("300.00")));
        assertEquals(0, summary.getCurrentMonthTotalExits().compareTo(new BigDecimal("120.00")));
        assertEquals(0, summary.getBalance().compareTo(new BigDecimal("1179.00")));
    }
}
