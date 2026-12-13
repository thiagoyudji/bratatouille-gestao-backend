package br.com.bratatouille.management.purchase.service;

import br.com.bratatouille.management.generated.model.ItemResponse;
import br.com.bratatouille.management.generated.model.PartnerResponse;
import br.com.bratatouille.management.generated.model.PurchaseResponse;
import br.com.bratatouille.management.item.service.ItemService;
import br.com.bratatouille.management.partner.service.PartnerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * Reprodução do bug relatado em 2026-12-12: abrir a tela Compras mostra erro
 * de carregamento. A tela dispara GET /api/purchases, /api/items e
 * /api/partners; aqui as três listagens rodam contra linhas "legadas"
 * inseridas via SQL nativo (formas que o banco permite e que o código atual
 * não cria mais: sócio sem created_at, compra de sócio sem
 * reimbursement_status — forma anterior ao modelo de reembolso —, item sem
 * preço, compra da empresa sem pagador etc.).
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class PurchaseListLegacyDataIT {

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private PartnerService partnerService;

    @Autowired
    private ItemService itemService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void seedLegacyData() {
        // Sócios: um normal e um legado sem created_at (coluna anulável no
        // banco; linhas antigas/importadas podem não tê-la preenchida).
        jdbcTemplate.update("INSERT INTO partners (id, name, active, default_split_percentage, created_at, auth_user_id) "
                + "VALUES (1, 'Socio Admin', TRUE, 50.00, CURRENT_TIMESTAMP, NULL)");
        jdbcTemplate.update("INSERT INTO partners (id, name, active, default_split_percentage, created_at, auth_user_id) "
                + "VALUES (2, 'Socio Legado', TRUE, 50.00, NULL, NULL)");
        jdbcTemplate.update("INSERT INTO partner_roles (partner_id, role) VALUES (1, 'ADMIN')");
        jdbcTemplate.update("INSERT INTO partner_roles (partner_id, role) VALUES (2, 'EDITOR')");

        // Itens: um com preços e um sem preço (ingrediente/embalagem pós-regra
        // de nascimento sem preço).
        jdbcTemplate.update("INSERT INTO items (id, name, type, base_unit, active, low_stock_threshold, critical_stock_threshold, price_pf, price_pj, created_at, updated_at) "
                + "VALUES (10, 'Azeitona', 'INGREDIENT', 'G', TRUE, NULL, NULL, 10.00, 12.00, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
        jdbcTemplate.update("INSERT INTO items (id, name, type, base_unit, active, low_stock_threshold, critical_stock_threshold, price_pf, price_pj, created_at, updated_at) "
                + "VALUES (11, 'Pote vidro', 'PACKAGING', 'UN', TRUE, NULL, NULL, NULL, NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");

        // Compra da empresa (sem pagador, sem status de reembolso).
        jdbcTemplate.update("INSERT INTO purchases (id, purchase_date, paid_by_partner_id, total_amount, note, created_at, supplier, payer_type, reimbursement_status) "
                + "VALUES (100, DATE '2026-11-01', NULL, 100.00, NULL, CURRENT_TIMESTAMP, 'Fornecedor A', 'BRATATOUILLE', NULL)");
        // Compra de sócio legada: sem reimbursement_status (forma pré-modelo), sem rateio.
        jdbcTemplate.update("INSERT INTO purchases (id, purchase_date, paid_by_partner_id, total_amount, note, created_at, supplier, payer_type, reimbursement_status) "
                + "VALUES (101, DATE '2026-11-02', 2, 100.00, NULL, CURRENT_TIMESTAMP, 'Fornecedor B', 'PARTNER', NULL)");
        // Compra de sócio legada com rateio e sem status.
        jdbcTemplate.update("INSERT INTO purchases (id, purchase_date, paid_by_partner_id, total_amount, note, created_at, supplier, payer_type, reimbursement_status) "
                + "VALUES (102, DATE '2026-11-03', 1, 100.00, NULL, CURRENT_TIMESTAMP, 'Fornecedor C', 'PARTNER', NULL)");
        // Compra de sócio pendente com reembolso parcial.
        jdbcTemplate.update("INSERT INTO purchases (id, purchase_date, paid_by_partner_id, total_amount, note, created_at, supplier, payer_type, reimbursement_status) "
                + "VALUES (103, DATE '2026-11-04', 1, 100.00, NULL, CURRENT_TIMESTAMP, 'Fornecedor D', 'PARTNER', 'PENDING')");
        // Compra de sócio convertida em rateio, convertida pelo sócio legado.
        jdbcTemplate.update("INSERT INTO purchases (id, purchase_date, paid_by_partner_id, total_amount, note, created_at, supplier, payer_type, reimbursement_status, converted_at, converted_by_partner_id) "
                + "VALUES (104, DATE '2026-11-05', 1, 80.00, NULL, CURRENT_TIMESTAMP, 'Fornecedor E', 'PARTNER', 'CONVERTED_TO_SPLIT', CURRENT_TIMESTAMP, 2)");

        jdbcTemplate.update("INSERT INTO purchase_items (purchase_id, item_id, quantity, unit, total_value) VALUES (100, 10, 1000, 'G', 100.00)");
        jdbcTemplate.update("INSERT INTO purchase_items (purchase_id, item_id, quantity, unit, total_value) VALUES (101, 10, 1000, 'G', 100.00)");
        jdbcTemplate.update("INSERT INTO purchase_items (purchase_id, item_id, quantity, unit, total_value) VALUES (102, 10, 1000, 'G', 100.00)");
        jdbcTemplate.update("INSERT INTO purchase_items (purchase_id, item_id, quantity, unit, total_value) VALUES (103, 11, 100, 'UN', 100.00)");
        jdbcTemplate.update("INSERT INTO purchase_items (purchase_id, item_id, quantity, unit, total_value) VALUES (104, 10, 800, 'G', 80.00)");

        jdbcTemplate.update("INSERT INTO purchase_splits (purchase_id, partner_id, percentage, owed_amount) VALUES (102, 1, 50.00, 50.00)");
        jdbcTemplate.update("INSERT INTO purchase_splits (purchase_id, partner_id, percentage, owed_amount) VALUES (102, 2, 50.00, 50.00)");
        jdbcTemplate.update("INSERT INTO purchase_splits (purchase_id, partner_id, percentage, owed_amount) VALUES (104, 1, 100.00, 80.00)");

        jdbcTemplate.update("INSERT INTO purchase_reimbursements (purchase_id, reimbursement_date, amount, created_at) "
                + "VALUES (103, DATE '2026-11-10', 40.00, CURRENT_TIMESTAMP)");
    }

    @Test
    void findAllPurchasesWithLegacyRowsDoesNotThrow() {
        List<PurchaseResponse> purchases = assertDoesNotThrow(() -> purchaseService.findAll());
        assertEquals(5, purchases.size());
    }

    @Test
    void findAllPartnersWithLegacyRowsDoesNotThrow() {
        List<PartnerResponse> partners = assertDoesNotThrow(() -> partnerService.findAll());
        assertEquals(2, partners.size());

        // O sócio legado (id 2, created_at NULL no banco) entra na resposta
        // com createdAt nulo — a lista inteira não pode cair por causa dele.
        PartnerResponse legacy = partners.stream()
                .filter(partner -> partner.getId() == 2L)
                .findFirst()
                .orElseThrow();
        org.junit.jupiter.api.Assertions.assertNull(legacy.getCreatedAt());
    }

    @Test
    void findAllItemsWithLegacyRowsDoesNotThrow() {
        List<ItemResponse> items = assertDoesNotThrow(() -> itemService.findAll(null));
        assertEquals(2, items.size());
    }
}
