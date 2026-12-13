package br.com.bratatouille.management.common;

import br.com.bratatouille.management.auth.controller.AuthApiDelegateImpl;
import br.com.bratatouille.management.generated.model.DashboardUserResponse;
import br.com.bratatouille.management.generated.model.LotResponse;
import br.com.bratatouille.management.generated.model.OperationalLossResponse;
import br.com.bratatouille.management.generated.model.ProductionResponse;
import br.com.bratatouille.management.generated.model.RecipeResponse;
import br.com.bratatouille.management.generated.model.StockMovementResponse;
import br.com.bratatouille.management.generated.model.ZeroCostEntryResponse;
import br.com.bratatouille.management.lot.service.LotService;
import br.com.bratatouille.management.operationalLoss.service.OperationalLossService;
import br.com.bratatouille.management.production.service.ProductionService;
import br.com.bratatouille.management.recipe.service.RecipeService;
import br.com.bratatouille.management.stock.entry.service.ZeroCostEntryService;
import br.com.bratatouille.management.stock.service.StockService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Blindagem do mesmo defeito corrigido no PartnerMapper (PR #62): as colunas
 * created_at/updated_at sao anulaveis desde o baseline (V1) e linhas
 * legadas/importadas podem nao te-las preenchidas (@CreationTimestamp/
 * @UpdateTimestamp so preenchem inserts feitos pelo Hibernate). LotMapper,
 * OperationalLossMapper, ProductionMapper, RecipeMapper, ZeroCostEntryMapper,
 * StockMapper e a lista de usuarios do AuthApiDelegateImpl convertiam a data
 * na mao (getCreatedAt().atOffset(...)) e derrubavam a listagem inteira com
 * NullPointerException quando aparecia uma linha legada. Aqui cada listagem
 * roda contra linhas legadas inseridas via SQL nativo com as datas em NULL e
 * precisa devolver a linha com a data nula, sem quebrar.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class LegacyDatesListingsIT {

    @Autowired
    private LotService lotService;

    @Autowired
    private OperationalLossService operationalLossService;

    @Autowired
    private ProductionService productionService;

    @Autowired
    private RecipeService recipeService;

    @Autowired
    private ZeroCostEntryService zeroCostEntryService;

    @Autowired
    private StockService stockService;

    @Autowired
    private AuthApiDelegateImpl authApiDelegate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void seedLegacyData() {
        // Itens de apoio (com datas preenchidas): ingrediente e produto acabado.
        jdbcTemplate.update("INSERT INTO items (id, name, type, base_unit, active, low_stock_threshold, critical_stock_threshold, price_pf, price_pj, created_at, updated_at) "
                + "VALUES (10, 'Azeitona', 'INGREDIENT', 'G', TRUE, NULL, NULL, 10.00, 12.00, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
        jdbcTemplate.update("INSERT INTO items (id, name, type, base_unit, active, low_stock_threshold, critical_stock_threshold, price_pf, price_pj, created_at, updated_at) "
                + "VALUES (11, 'Tapenade pronta', 'FINISHED_PRODUCT', 'UN', TRUE, NULL, NULL, 40.00, 46.00, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");

        // Receita legada: created_at E updated_at em NULL.
        jdbcTemplate.update("INSERT INTO recipes (id, name, output_item_id, yield_quantity, active, created_at, updated_at) "
                + "VALUES (20, 'Receita Legada', 11, 10, TRUE, NULL, NULL)");
        jdbcTemplate.update("INSERT INTO recipe_items (id, recipe_id, item_id, quantity) VALUES (21, 20, 10, 1000)");

        // Producao legada sem created_at (+ item consumido e lote sem created_at).
        jdbcTemplate.update("INSERT INTO productions (id, recipe_id, production_date, produced_quantity, total_cost, unit_cost, created_at) "
                + "VALUES (30, 20, DATE '2026-11-01', 10, 50.00, 5.00, NULL)");
        jdbcTemplate.update("INSERT INTO production_items (id, production_id, item_id, consumed_quantity, usable_quantity, loss_quantity, yield_percentage, unit_cost, total_cost, cost_incomplete) "
                + "VALUES (31, 30, 10, 1000, 1000, 0, 1.0000, 0.05, 50.00, FALSE)");
        jdbcTemplate.update("INSERT INTO lots (id, production_id, item_id, production_date, expiration_date, quantity, created_at) "
                + "VALUES (40, 30, 11, DATE '2026-11-01', DATE '2027-05-01', 10, NULL)");

        // Perda operacional legada sem created_at.
        jdbcTemplate.update("INSERT INTO operational_losses (id, loss_date, item_id, quantity, reason, unit_cost, total_cost, note, created_at) "
                + "VALUES (50, DATE '2026-11-02', 10, 100, 'DAMAGE', 0.05, 5.00, NULL, NULL)");

        // Entrada de custo zero legada sem created_at.
        jdbcTemplate.update("INSERT INTO zero_cost_entry (id, item_id, quantity, reason, note, created_at) "
                + "VALUES (60, 10, 500, 'INITIAL_STOCK', NULL, NULL)");

        // Movimentacao de estoque legada sem created_at.
        jdbcTemplate.update("INSERT INTO stock_movements (id, item_id, quantity, type, source_id, created_at) "
                + "VALUES (70, 10, 1000, 'PURCHASE_ENTRY', 100, NULL)");

        // Usuario do dashboard legado sem created_at.
        jdbcTemplate.update("INSERT INTO auth_users (id, username, password_hash, role, active, created_at) "
                + "VALUES (80, 'usuario.legado', 'hash', 'ADMIN', TRUE, NULL)");
    }

    @Test
    void findAllLotsWithLegacyNullCreatedAtDoesNotThrow() {
        List<LotResponse> lots = assertDoesNotThrow(() -> lotService.findAll());
        assertEquals(1, lots.size());
        assertNull(lots.get(0).getCreatedAt());
    }

    @Test
    void findAllOperationalLossesWithLegacyNullCreatedAtDoesNotThrow() {
        List<OperationalLossResponse> losses = assertDoesNotThrow(() -> operationalLossService.findAll());
        assertEquals(1, losses.size());
        assertNull(losses.get(0).getCreatedAt());
    }

    @Test
    void findAllProductionsWithLegacyNullCreatedAtDoesNotThrow() {
        List<ProductionResponse> productions = assertDoesNotThrow(() -> productionService.findAll());
        assertEquals(1, productions.size());
        assertNull(productions.get(0).getCreatedAt());
    }

    @Test
    void findAllRecipesWithLegacyNullDatesDoesNotThrow() {
        List<RecipeResponse> recipes = assertDoesNotThrow(() -> recipeService.findAll());
        assertEquals(1, recipes.size());
        assertNull(recipes.get(0).getCreatedAt());
        assertNull(recipes.get(0).getUpdatedAt());
    }

    @Test
    void findAllZeroCostEntriesWithLegacyNullCreatedAtDoesNotThrow() {
        List<ZeroCostEntryResponse> entries = assertDoesNotThrow(() -> zeroCostEntryService.findAll());
        assertEquals(1, entries.size());
        assertNull(entries.get(0).getCreatedAt());
    }

    @Test
    void findMovementsWithLegacyNullCreatedAtDoesNotThrow() {
        List<StockMovementResponse> movements = assertDoesNotThrow(() -> stockService.findMovements());
        assertEquals(1, movements.size());
        assertNull(movements.get(0).getCreatedAt());
    }

    @Test
    void listDashboardUsersWithLegacyNullCreatedAtDoesNotThrow() {
        ResponseEntity<List<DashboardUserResponse>> response =
                assertDoesNotThrow(() -> authApiDelegate.listDashboardUsers());
        List<DashboardUserResponse> users = response.getBody();
        assertEquals(1, users.size());
        assertNull(users.get(0).getCreatedAt());
    }
}
