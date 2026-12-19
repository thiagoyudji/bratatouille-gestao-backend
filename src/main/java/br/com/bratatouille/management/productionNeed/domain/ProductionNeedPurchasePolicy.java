package br.com.bratatouille.management.productionNeed.domain;

import br.com.bratatouille.management.generated.model.ProductionSimulationPurchaseItemResponse;

import java.util.ArrayList;
import java.util.List;

/**
 * Decides which shortage lines of the aggregated simulation may enter
 * the automatically generated purchase draft.
 *
 * Two lines NEVER enter:
 * - the glass pot (Embalagem, item 35): Thiago's explicit ruling
 *   (2026-12-17) — its supply depends on what is physically at
 *   headquarters, so it is checked there, never ordered automatically.
 *   If the item is ever re-registered, this constant is the single
 *   place to change.
 * - a line without a price reference: the draft prices lines at the
 *   simulation ceiling estimate; inventing a value for an item that was
 *   never bought would fake a purchase total.
 */
public final class ProductionNeedPurchasePolicy {

    public static final long GLASS_POT_ITEM_ID = 35L;

    public static final String GLASS_POT_REASON =
            "Pote de vidro (Embalagem): depende do que está fisicamente na sede — não entra na compra automática.";

    private ProductionNeedPurchasePolicy() {
    }

    public record Classification(
            List<ProductionSimulationPurchaseItemResponse> included,
            List<ProductionSimulationPurchaseItemResponse> excludedGlassPot,
            List<ProductionSimulationPurchaseItemResponse> unpriced
    ) {
    }

    public static Classification classify(List<ProductionSimulationPurchaseItemResponse> purchaseItems) {
        List<ProductionSimulationPurchaseItemResponse> included = new ArrayList<>();
        List<ProductionSimulationPurchaseItemResponse> excludedGlassPot = new ArrayList<>();
        List<ProductionSimulationPurchaseItemResponse> unpriced = new ArrayList<>();

        for (ProductionSimulationPurchaseItemResponse line : purchaseItems) {
            if (line.getItemId() != null && line.getItemId() == GLASS_POT_ITEM_ID) {
                excludedGlassPot.add(line);
            } else if (Boolean.TRUE.equals(line.getNoPriceReference()) || line.getUnitCost() == null) {
                unpriced.add(line);
            } else {
                included.add(line);
            }
        }

        return new Classification(included, excludedGlassPot, unpriced);
    }
}
