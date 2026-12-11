package br.com.bratatouille.management.stockLot.entity;

/**
 * Where a stock lot came from. Internal/technical label only — user-facing
 * text describes the rule ("use the oldest purchases first, at the price
 * actually paid for them"), never an acronym.
 */
public enum StockLotOrigin {
    PURCHASE,
    ZERO_COST,
    PRODUCTION,
    OPENING
}
