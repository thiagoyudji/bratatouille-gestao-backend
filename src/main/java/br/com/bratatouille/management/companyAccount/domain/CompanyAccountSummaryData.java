package br.com.bratatouille.management.companyAccount.domain;

import java.math.BigDecimal;
import java.time.YearMonth;

public record CompanyAccountSummaryData(
        BigDecimal balance,
        boolean openingBalancePosted,
        YearMonth currentMonth,
        BigDecimal currentMonthTotalEntries,
        BigDecimal currentMonthTotalExits
) {
}
