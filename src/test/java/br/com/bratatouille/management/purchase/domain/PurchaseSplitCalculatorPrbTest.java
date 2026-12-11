package br.com.bratatouille.management.purchase.domain;

import br.com.bratatouille.management.partner.entity.Partner;
import br.com.bratatouille.management.partner.entity.PartnerRole;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PR-B rule 4: converting a pending purchase without informed splits uses
 * the partners' registered default percentages. Covered here as a unit
 * test because the integration database is shared across test classes.
 */
class PurchaseSplitCalculatorPrbTest {

    private Partner partner(String name, String defaultPercentage) {
        return new Partner(
                name, true, new BigDecimal(defaultPercentage),
                LocalDateTime.of(2026, 8, 1, 10, 0), Set.of(PartnerRole.ADMIN));
    }

    @Test
    void defaultPercentagesSplitTheTotalEvenlyAcrossFourPartners() {
        List<Partner> partners = List.of(
                partner("A", "25.00"), partner("B", "25.00"),
                partner("C", "25.00"), partner("D", "25.00"));

        List<PurchaseSplitData> splits = PurchaseSplitCalculator
                .calculateFromDefaultPercentages(new BigDecimal("1000.00"), partners);

        assertEquals(4, splits.size());
        assertTrue(splits.stream()
                .allMatch(s -> s.owedAmount().compareTo(new BigDecimal("250.00")) == 0));
    }
}
