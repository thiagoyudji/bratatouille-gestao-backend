package br.com.bratatouille.management.productionNeed.domain;

import br.com.bratatouille.management.generated.model.ProductionSimulationPurchaseItemResponse;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProductionNeedPurchasePolicyTest {

    @Test
    void glassPotNeverEntersTheAutomaticPurchase() {
        var glassPot = line(ProductionNeedPurchasePolicy.GLASS_POT_ITEM_ID, "2.00", false);
        var flour = line(9L, "2.00", false);

        var classification = ProductionNeedPurchasePolicy.classify(List.of(glassPot, flour));

        assertEquals(List.of(flour), classification.included());
        assertEquals(List.of(glassPot), classification.excludedGlassPot());
        assertTrue(classification.unpriced().isEmpty());
    }

    @Test
    void linesWithoutPriceReferenceAreUnpricedNotInvented() {
        var flagged = line(7L, "2.00", true);
        var noCost = line(8L, null, false);
        var priced = line(9L, "2.00", false);

        var classification = ProductionNeedPurchasePolicy.classify(List.of(flagged, noCost, priced));

        assertEquals(List.of(priced), classification.included());
        assertEquals(List.of(flagged, noCost), classification.unpriced());
        assertTrue(classification.excludedGlassPot().isEmpty());
    }

    @Test
    void glassPotExclusionWinsOverMissingPrice() {
        var glassPotWithoutPrice = line(ProductionNeedPurchasePolicy.GLASS_POT_ITEM_ID, null, true);

        var classification = ProductionNeedPurchasePolicy.classify(List.of(glassPotWithoutPrice));

        assertEquals(List.of(glassPotWithoutPrice), classification.excludedGlassPot());
        assertTrue(classification.included().isEmpty());
        assertTrue(classification.unpriced().isEmpty());
    }

    private ProductionSimulationPurchaseItemResponse line(Long itemId, String unitCost, boolean noPriceReference) {
        ProductionSimulationPurchaseItemResponse line = new ProductionSimulationPurchaseItemResponse();
        line.setItemId(itemId);
        line.setItemName("Item " + itemId);
        line.setQuantity(new BigDecimal("5.000"));
        line.setUnitCost(unitCost == null ? null : new BigDecimal(unitCost));
        line.setNoPriceReference(noPriceReference);
        line.setTotalCost(unitCost == null
                ? null
                : new BigDecimal(unitCost).multiply(new BigDecimal("5.000")));
        return line;
    }
}
