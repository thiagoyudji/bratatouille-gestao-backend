package br.com.bratatouille.management.productionNeed.entity;

/**
 * Lifecycle of the partner unlock over an order's production need:
 * the production is approved first, and only then may the purchase
 * draft of the shortages be generated.
 */
public enum ProductionNeedStatus {
    APPROVED,
    PURCHASE_GENERATED
}
