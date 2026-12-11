package br.com.bratatouille.management.stockLot.domain;

import java.math.BigDecimal;

/**
 * Outcome of draining lots for one item: the real value taken out, how much
 * of the requested quantity was covered by lots, and whether the coverage
 * was complete. An incomplete coverage is a signal (cost incomplete), never
 * a silent zero (PR-B rule 1).
 */
public record LotConsumptionResult(
        BigDecimal totalValue,
        BigDecimal coveredQuantity,
        boolean complete
) {
    public BigDecimal unitCost() {
        if (coveredQuantity == null || coveredQuantity.compareTo(BigDecimal.ZERO) == 0) {
            return BigDecimal.ZERO;
        }
        return totalValue.divide(coveredQuantity, 6, java.math.RoundingMode.HALF_UP);
    }
}
