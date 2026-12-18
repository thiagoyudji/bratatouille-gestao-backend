package br.com.bratatouille.management.recipe.controller;

import br.com.bratatouille.management.auth.entity.AuthUser;
import br.com.bratatouille.management.auth.entity.UserRole;
import br.com.bratatouille.management.auth.repository.AuthUserRepository;
import br.com.bratatouille.management.generated.model.RecipeCreateRequest;
import br.com.bratatouille.management.generated.model.RecipeItemRequest;
import br.com.bratatouille.management.generated.model.RecipeResponse;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.recipe.repository.RecipeRepository;
import br.com.bratatouille.management.recipe.service.RecipeService;
import br.com.bratatouille.management.sellableStock.repository.SellableStockRepository;
import br.com.bratatouille.management.stock.repository.StockRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Reproduces, at the HTTP layer, the production incident of 2026-12-17:
 * PUT /api/recipes/{id} answered 500 (INTERNAL_SERVER_ERROR) when the update
 * hit the uk_recipe_items_recipe_item integrity constraint, while other
 * modules answer business errors with clean 4xx payloads. The integrity
 * conflict must surface as 409 CONFLICT in the standard error body.
 *
 * This class is intentionally NOT @Transactional: in production the failure
 * happens when the service transaction commits, still inside the request.
 * A test-managed transaction would defer the flush past the response and
 * hide the failure. Everything created here is removed in {@code cleanUp}.
 */
@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class RecipeErrorMappingIT {

    private static final String ADMIN_USERNAME = "recipe-errors-admin";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RecipeService recipeService;

    @Autowired
    private RecipeRepository recipeRepository;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private SellableStockRepository sellableStockRepository;

    @Autowired
    private StockRepository stockRepository;

    @Autowired
    private AuthUserRepository authUserRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private String adminToken;
    private final List<Long> createdItemIds = new ArrayList<>();
    private Long createdRecipeId;

    @BeforeEach
    void setUp() throws Exception {
        // The admin is created straight in the repository instead of through
        // the bootstrap endpoint: the suite shares one database across test
        // classes, and the one-shot bootstrap may already have been consumed
        // by an earlier class (standalone, this class runs on a fresh DB).
        authUserRepository.findByUsername(ADMIN_USERNAME)
                .orElseGet(() -> authUserRepository.save(new AuthUser(
                        ADMIN_USERNAME,
                        passwordEncoder.encode("secret123"),
                        UserRole.ADMIN
                )));

        String loginBody = mockMvc.perform(post("/api/auth/dashboard/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", ADMIN_USERNAME,
                                "password", "secret123"
                        ))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        adminToken = objectMapper.readTree(loginBody).get("token").asText();
    }

    @AfterEach
    void cleanUp() {
        if (createdRecipeId != null) {
            recipeRepository.deleteById(createdRecipeId);
            createdRecipeId = null;
        }
        for (Long itemId : createdItemIds) {
            sellableStockRepository.findByItemId(itemId).ifPresent(sellableStockRepository::delete);
            stockRepository.findByItemId(itemId).ifPresent(stockRepository::delete);
        }
        for (Long itemId : createdItemIds) {
            itemRepository.deleteById(itemId);
        }
        createdItemIds.clear();
        authUserRepository.findByUsername(ADMIN_USERNAME).ifPresent(authUserRepository::delete);
    }

    @Test
    void updateKeepingSameItemSurfacesIntegrityConflictAs409Not500() throws Exception {
        Item flour = saveItem("Flour error mapping", ItemType.INGREDIENT);
        Item cake = saveItem("Cake error mapping", ItemType.FINISHED_PRODUCT);

        RecipeCreateRequest createRequest = new RecipeCreateRequest();
        createRequest.setName("Cake base error mapping");
        createRequest.setOutputItemId(cake.getId());
        createRequest.setItems(List.of(recipeItem(flour.getId(), new BigDecimal("2.000"))));
        RecipeResponse created = recipeService.create(createRequest);
        createdRecipeId = created.getId();

        Map<String, Object> updateBody = new LinkedHashMap<>();
        updateBody.put("name", "Cake base error mapping");
        updateBody.put("outputItemId", cake.getId());
        updateBody.put("yieldQuantity", 7);
        updateBody.put("items", List.of(Map.of(
                "itemId", flour.getId(),
                "quantity", new BigDecimal("3.500")
        )));

        mockMvc.perform(put("/api/recipes/{id}", createdRecipeId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateBody)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", org.hamcrest.Matchers.is("CONFLICT")))
                .andExpect(jsonPath("$.traceId", notNullValue()));
    }

    private Item saveItem(String name, ItemType type) {
        Item saved = itemRepository.save(new Item(
                name,
                type,
                UnitType.G,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));
        createdItemIds.add(saved.getId());
        return saved;
    }

    private RecipeItemRequest recipeItem(Long itemId, BigDecimal quantity) {
        RecipeItemRequest request = new RecipeItemRequest();
        request.setItemId(itemId);
        request.setQuantity(quantity);
        return request;
    }
}
