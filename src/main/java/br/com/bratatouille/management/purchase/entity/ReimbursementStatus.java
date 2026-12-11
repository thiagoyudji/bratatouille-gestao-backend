package br.com.bratatouille.management.purchase.entity;

/**
 * Lifecycle of a purchase paid by a partner (PR-B rule 5): the company owes
 * the partner until it either pays the money back (REIMBURSED) or the debt
 * is explicitly converted into a split between the partners
 * (CONVERTED_TO_SPLIT). Only purchases paid by a partner have a status;
 * company purchases never enter this flow.
 */
public enum ReimbursementStatus {
    PENDING,
    REIMBURSED,
    CONVERTED_TO_SPLIT
}
