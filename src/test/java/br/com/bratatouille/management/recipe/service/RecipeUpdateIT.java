package br.com.bratatouille.management.recipe.service;

import br.com.bratatouille.management.generated.model.RecipeCreateRequest;
import br.com.bratatouille.management.generated.model.RecipeItemRequest;
import br.com.bratatouille.management.generated.model.RecipeResponse;
import br.com.bratatouille.management.generated.model.RecipeUpdateRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.recipe.entity.Recipe;
import br.com.bratatouille.management.recipe.repository.RecipeRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Regression tests for the recipe update path.
 *
 * Production evidence (2026-12-17): PUT /api/recipes/{id} returned 500 with
 * DataIntegrityViolationException on uk_recipe_items_recipe_item whenever the
 * update kept an item already present in the recipe, because replaceItems
 * cleared the collection and inserted brand-new rows before the orphan
 * deletes were flushed. These tests force a flush after the update so the
 * constraint violation (pre-fix) / the reconciled state (post-fix) is
 * observed against the database, not only in memory.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class RecipeUpdateIT {

    @Autowired
    private RecipeService recipeService;

    @Autowired
    private RecipeRepository recipeRepository;

    @Autowired
    private ItemRepository itemRepository;

    @PersistenceContext
    private EntityManager entityManager;

    @Test
    void updateKeepingSameItemsChangingQuantitiesAndYield() {
        Item flour = saveItem("Flour", ItemType.INGREDIENT);
        Item sugar = saveItem("Sugar", ItemType.INGREDIENT);
        Item cake = saveItem("Cake", ItemType.FINISHED_PRODUCT);

        RecipeResponse created = recipeService.create(createRequest("Cake base", cake.getId(), List.of(
                recipeItem(flour.getId(), new BigDecimal("2.000")),
                recipeItem(sugar.getId(), new BigDecimal("1.000"))
        )));
        entityManager.flush();

        RecipeUpdateRequest updateRequest = new RecipeUpdateRequest();
        updateRequest.setName("Cake base");
        updateRequest.setOutputItemId(cake.getId());
        updateRequest.setYieldQuantity(new BigDecimal("7"));
        updateRequest.setItems(List.of(
                recipeItem(flour.getId(), new BigDecimal("3.500")),
                recipeItem(sugar.getId(), new BigDecimal("0.750"))
        ));

        RecipeResponse updated = recipeService.update(created.getId(), updateRequest);
        entityManager.flush();
        entityManager.clear();

        assertEquals(0, new BigDecimal("7").compareTo(updated.getYieldQuantity()));

        Recipe reloaded = recipeRepository.findById(created.getId()).orElseThrow();
        Map<Long, BigDecimal> quantitiesByItem = quantitiesByItem(reloaded);
        assertEquals(2, quantitiesByItem.size());
        assertEquals(0, new BigDecimal("3.500").compareTo(quantitiesByItem.get(flour.getId())));
        assertEquals(0, new BigDecimal("0.750").compareTo(quantitiesByItem.get(sugar.getId())));
        assertEquals(0, new BigDecimal("7").compareTo(reloaded.getYieldQuantity()));
    }

    @Test
    void updateRemovingOneItemAndAddingAnother() {
        Item flour = saveItem("Flour", ItemType.INGREDIENT);
        Item sugar = saveItem("Sugar", ItemType.INGREDIENT);
        Item butter = saveItem("Butter", ItemType.INGREDIENT);
        Item cake = saveItem("Cake", ItemType.FINISHED_PRODUCT);

        RecipeResponse created = recipeService.create(createRequest("Cake base", cake.getId(), List.of(
                recipeItem(flour.getId(), new BigDecimal("2.000")),
                recipeItem(sugar.getId(), new BigDecimal("1.000"))
        )));
        entityManager.flush();

        RecipeUpdateRequest updateRequest = new RecipeUpdateRequest();
        updateRequest.setName("Cake base");
        updateRequest.setOutputItemId(cake.getId());
        updateRequest.setItems(List.of(
                recipeItem(flour.getId(), new BigDecimal("2.500")),
                recipeItem(butter.getId(), new BigDecimal("0.300"))
        ));

        recipeService.update(created.getId(), updateRequest);
        entityManager.flush();
        entityManager.clear();

        Recipe reloaded = recipeRepository.findById(created.getId()).orElseThrow();
        Map<Long, BigDecimal> quantitiesByItem = quantitiesByItem(reloaded);
        assertEquals(2, quantitiesByItem.size());
        assertEquals(0, new BigDecimal("2.500").compareTo(quantitiesByItem.get(flour.getId())));
        assertEquals(0, new BigDecimal("0.300").compareTo(quantitiesByItem.get(butter.getId())));
    }

    @Test
    void updateChangingOnlyYieldKeepsSameRecipeItemRow() {
        Item flour = saveItem("Flour", ItemType.INGREDIENT);
        Item cake = saveItem("Cake", ItemType.FINISHED_PRODUCT);

        RecipeCreateRequest createRequest = createRequest("Cake base", cake.getId(), List.of(
                recipeItem(flour.getId(), new BigDecimal("2.000"))
        ));
        createRequest.setYieldQuantity(new BigDecimal("4"));
        RecipeResponse created = recipeService.create(createRequest);
        entityManager.flush();

        Long recipeItemRowId = recipeRepository.findById(created.getId()).orElseThrow()
                .getItems().get(0).getId();
        assertNotNull(recipeItemRowId);
        entityManager.clear();

        RecipeUpdateRequest updateRequest = new RecipeUpdateRequest();
        updateRequest.setName("Cake base");
        updateRequest.setOutputItemId(cake.getId());
        updateRequest.setYieldQuantity(new BigDecimal("9"));
        updateRequest.setItems(List.of(recipeItem(flour.getId(), new BigDecimal("2.000"))));

        recipeService.update(created.getId(), updateRequest);
        entityManager.flush();
        entityManager.clear();

        Recipe reloaded = recipeRepository.findById(created.getId()).orElseThrow();
        assertEquals(0, new BigDecimal("9").compareTo(reloaded.getYieldQuantity()));
        assertEquals(1, reloaded.getItems().size());
        assertEquals(recipeItemRowId, reloaded.getItems().get(0).getId());
        assertEquals(0, new BigDecimal("2.000").compareTo(reloaded.getItems().get(0).getQuantity()));
    }

    private Map<Long, BigDecimal> quantitiesByItem(Recipe recipe) {
        return recipe.getItems().stream()
                .collect(Collectors.toMap(item -> item.getItem().getId(), item -> item.getQuantity()));
    }

    private RecipeCreateRequest createRequest(String name, Long outputItemId, List<RecipeItemRequest> items) {
        RecipeCreateRequest request = new RecipeCreateRequest();
        request.setName(name);
        request.setOutputItemId(outputItemId);
        request.setItems(items);
        return request;
    }

    private Item saveItem(String name, ItemType type) {
        return itemRepository.save(new Item(
                name,
                type,
                UnitType.G,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));
    }

    private RecipeItemRequest recipeItem(Long itemId, BigDecimal quantity) {
        RecipeItemRequest request = new RecipeItemRequest();
        request.setItemId(itemId);
        request.setQuantity(quantity);
        return request;
    }
}
