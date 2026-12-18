package br.com.bratatouille.management.production.domain;

/**
 * What happened to a tasting pot (pote de degustação) after it left the
 * kitchen: AGUARDANDO while there is no answer, CONVERTEU when the
 * destination became a customer, NAO_CONVERTEU when it did not.
 */
public enum TastingPotStatus {
    AGUARDANDO,
    CONVERTEU,
    NAO_CONVERTEU
}
