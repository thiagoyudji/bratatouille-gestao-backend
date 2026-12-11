package br.com.bratatouille.management.cost.service;

import br.com.bratatouille.management.financialClosing.repository.FinancialClosingRepository;
import br.com.bratatouille.management.operationalCost.repository.OperationalCostRepository;
import br.com.bratatouille.management.production.entity.Production;
import br.com.bratatouille.management.production.repository.ProductionRepository;
import br.com.bratatouille.management.stockLot.service.StockLotService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;

/**
 * The monthly general-costs rate (PR-B rule 2): general costs of a month
 * divided by the pots produced in that month. At closing, the rate is
 * recorded on each production of the month. For estimates (simulation), the
 * rate of the last closed month is used — or the current month's partial
 * rate when no month is closed yet. A month with no production has no rate:
 * its general costs stay in that month's result and are never pushed to the
 * next month.
 */
@Service
public class OverheadRateService {

    private final OperationalCostRepository operationalCostRepository;
    private final ProductionRepository productionRepository;
    private final FinancialClosingRepository financialClosingRepository;
    private final StockLotService stockLotService;

    public OverheadRateService(
            OperationalCostRepository operationalCostRepository,
            ProductionRepository productionRepository,
            FinancialClosingRepository financialClosingRepository,
            StockLotService stockLotService
    ) {
        this.operationalCostRepository = operationalCostRepository;
        this.productionRepository = productionRepository;
        this.financialClosingRepository = financialClosingRepository;
        this.stockLotService = stockLotService;
    }

    /** Rate of one specific month, or zero when the month had no production. */
    @Transactional(readOnly = true)
    public BigDecimal findMonthlyRate(LocalDate monthStart, LocalDate monthEnd) {
        BigDecimal pots = productionRepository.sumProducedQuantityByProductionDateBetween(monthStart, monthEnd);
        if (pots == null || pots.compareTo(BigDecimal.ZERO) == 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal costs = operationalCostRepository.sumAmountBetween(monthStart, monthEnd);
        if (costs == null) {
            costs = BigDecimal.ZERO;
        }
        return costs.divide(pots, 6, RoundingMode.HALF_UP);
    }

    /**
     * Records the month's general costs on each production of the month
     * (rate x pots of that production) and returns the applied rate.
     * Months without production allocate nothing.
     */
    @Transactional
    public BigDecimal allocateMonthlyOverhead(LocalDate monthStart, LocalDate monthEnd) {
        List<Production> productions = productionRepository.findByProductionDateBetween(monthStart, monthEnd);
        BigDecimal totalPots = productions.stream()
                .map(Production::getProducedQuantity)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (totalPots.compareTo(BigDecimal.ZERO) == 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal totalCosts = operationalCostRepository.sumAmountBetween(monthStart, monthEnd);
        if (totalCosts == null) {
            totalCosts = BigDecimal.ZERO;
        }
        BigDecimal rate = totalCosts.divide(totalPots, 6, RoundingMode.HALF_UP);
        productions.forEach(production -> {
            java.math.BigDecimal allocated =
                    production.getProducedQuantity().multiply(rate);
            production.applyAllocatedOverhead(allocated);
            // The production lot now carries the real full cost per pot.
            stockLotService.applyOverheadToProductionLot(production, allocated);
        });
        productionRepository.saveAll(productions);
        return rate;
    }

    /**
     * Rate used by estimates: the last closed month that had production;
     * when no month is closed, the current month's partial rate.
     */
    @Transactional(readOnly = true)
    public BigDecimal findEstimatedRate(LocalDate referenceDate) {
        for (int monthsBack = 1; monthsBack <= 24; monthsBack++) {
            LocalDate monthStart = referenceDate.minusMonths(monthsBack).withDayOfMonth(1);
            LocalDate monthEnd = monthStart.withDayOfMonth(monthStart.lengthOfMonth());
            boolean closed = financialClosingRepository
                    .findByStartDateAndEndDate(monthStart, monthEnd).isPresent()
                    || financialClosingRepository.existsOverlapping(monthStart, monthEnd);
            if (!closed) {
                continue;
            }
            BigDecimal rate = findMonthlyRate(monthStart, monthEnd);
            if (rate.compareTo(BigDecimal.ZERO) > 0) {
                return rate;
            }
        }
        LocalDate monthStart = referenceDate.withDayOfMonth(1);
        return findMonthlyRate(monthStart, referenceDate);
    }
}
