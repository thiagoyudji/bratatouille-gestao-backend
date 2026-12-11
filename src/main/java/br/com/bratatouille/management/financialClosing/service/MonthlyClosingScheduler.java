package br.com.bratatouille.management.financialClosing.service;

import br.com.bratatouille.management.financialClosing.repository.FinancialClosingRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.YearMonth;

/**
 * Automatic monthly closing (PR-B addendum, Thiago 2026-12-10): every period
 * has a start and an end date, and a month nobody closes by hand is closed
 * by the system — no forgotten open month. Runs on the first day of the
 * month for the month that just ended; idempotent (an already closed or
 * overlapping period is skipped).
 */
@Component
public class MonthlyClosingScheduler {

    private final FinancialClosingService financialClosingService;
    private final FinancialClosingRepository financialClosingRepository;

    public MonthlyClosingScheduler(
            FinancialClosingService financialClosingService,
            FinancialClosingRepository financialClosingRepository
    ) {
        this.financialClosingService = financialClosingService;
        this.financialClosingRepository = financialClosingRepository;
    }

    @Scheduled(cron = "0 30 2 1 * *")
    public void closePreviousMonth() {
        closeMonthIfOpen(YearMonth.now().minusMonths(1));
    }

    /** Closes the given month when no closing overlaps it yet. */
    public boolean closeMonthIfOpen(YearMonth month) {
        LocalDate startDate = month.atDay(1);
        LocalDate endDate = month.atEndOfMonth();
        if (financialClosingRepository.existsOverlapping(startDate, endDate)) {
            return false;
        }
        financialClosingService.closePeriod(startDate, endDate);
        return true;
    }
}
