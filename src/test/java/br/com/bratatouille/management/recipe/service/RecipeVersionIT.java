package br.com.bratatouille.management.recipe.service;

import br.com.bratatouille.management.generated.model.RecipeCreateRequest;
import br.com.bratatouille.management.generated.model.RecipeItemRequest;
import br.com.bratatouille.management.generated.model.RecipeResponse;
import br.com.bratatouille.management.generated.model.RecipeUpdateRequest;
import br.com.bratatouille.management.generated.model.RecipeVersionResponse;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.recipe.repository.RecipeVersionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class RecipeVersionIT {

    @Autowired
    private RecipeService recipeService;

    @Autowired
    private RecipeVersionRepository recipeVersionRepository;

    @Autowired
    private ItemRepository itemRepository;

    @Test
    void createRecordsVersionOneWithTheCreatedCard() {
        Item flour = saveItem("Flour", ItemType.INGREDIENT);
        Item cake = saveItem("Cake", ItemType.FINISHED_PRODUCT);

        RecipeResponse created = recipeService.create(createRequest(
                "Cake base", cake.getId(), new BigDecimal("10"),
                List.of(recipeItem(flour.getId(), new BigDecimal("2.000")))
        ));

        List<RecipeVersionResponse> versions = recipeService.findVersions(created.getId());

        assertEquals(1, versions.size());
        RecipeVersionResponse v1 = versions.get(0);
        assertEquals(1, v1.getVersionNumber());
        assertEquals("Cake base", v1.getName());
        assertEquals(cake.getId(), v1.getOutputItemId());
        assertEquals("Cake", v1.getOutputItemName());
        assertEquals(0, new BigDecimal("10").compareTo(v1.getYieldQuantity()));
        assertNotNull(v1.getCreatedAt());
        // No security context in a service IT: the author is unknown, not faked.
        assertNull(v1.getChangedBy());
        assertEquals(1, v1.getItems().size());
        assertEquals(flour.getId(), v1.getItems().get(0).getItemId());
        assertEquals("Flour", v1.getItems().get(0).getItemName());
        assertEquals(new BigDecimal("2.000"), v1.getItems().get(0).getQuantity());
        assertEquals("G", v1.getItems().get(0).getUnit());
    }

    @Test
    void updateRecordsVersionTwoAndPreservesVersionOneExactly() {
        Item flour = saveItem("Flour", ItemType.INGREDIENT);
        Item sugar = saveItem("Sugar", ItemType.INGREDIENT);
        Item cake = saveItem("Cake", ItemType.FINISHED_PRODUCT);

        RecipeResponse created = recipeService.create(createRequest(
                "Cake base", cake.getId(), new BigDecimal("10"),
                List.of(recipeItem(flour.getId(), new BigDecimal("2.000")))
        ));

        recipeService.update(created.getId(), updateRequest(
                "Cake base v2", cake.getId(), new BigDecimal("12"),
                List.of(
                        recipeItem(flour.getId(), new BigDecimal("2.500")),
                        recipeItem(sugar.getId(), new BigDecimal("1.000"))
                )
        ));

        List<RecipeVersionResponse> versions = recipeService.findVersions(created.getId());

        assertEquals(2, versions.size());

        RecipeVersionResponse v2 = versions.get(0);
        assertEquals(2, v2.getVersionNumber());
        assertEquals("Cake base v2", v2.getName());
        assertEquals(0, new BigDecimal("12").compareTo(v2.getYieldQuantity()));
        assertEquals(2, v2.getItems().size());
        assertEquals(new BigDecimal("2.500"),
                v2.getItems().stream().filter(i -> i.getItemId().equals(flour.getId())).findFirst().orElseThrow().getQuantity());
        assertEquals(new BigDecimal("1.000"),
                v2.getItems().stream().filter(i -> i.getItemId().equals(sugar.getId())).findFirst().orElseThrow().getQuantity());

        // The whole point of the history: version 1 still holds the OLD card,
        // byte for byte, after the update overwrote the live recipe.
        RecipeVersionResponse v1 = versions.get(1);
        assertEquals(1, v1.getVersionNumber());
        assertEquals("Cake base", v1.getName());
        assertEquals(0, new BigDecimal("10").compareTo(v1.getYieldQuantity()));
        assertEquals(1, v1.getItems().size());
        assertEquals(flour.getId(), v1.getItems().get(0).getItemId());
        assertEquals(new BigDecimal("2.000"), v1.getItems().get(0).getQuantity());
    }

    @Test
    void twoUpdatesProduceThreeVersionsNewestFirstAndOlderOnesStayUntouched() {
        Item flour = saveItem("Flour", ItemType.INGREDIENT);
        Item cake = saveItem("Cake", ItemType.FINISHED_PRODUCT);

        RecipeResponse created = recipeService.create(createRequest(
                "Cake base", cake.getId(), null,
                List.of(recipeItem(flour.getId(), new BigDecimal("2.000")))
        ));

        recipeService.update(created.getId(), updateRequest(
                "Cake base v2", cake.getId(), null,
                List.of(recipeItem(flour.getId(), new BigDecimal("3.000")))
        ));
        recipeService.update(created.getId(), updateRequest(
                "Cake base v3", cake.getId(), null,
                List.of(recipeItem(flour.getId(), new BigDecimal("4.000")))
        ));

        List<RecipeVersionResponse> versions = recipeService.findVersions(created.getId());

        assertEquals(3, versions.size());
        assertEquals(List.of(3, 2, 1),
                versions.stream().map(RecipeVersionResponse::getVersionNumber).toList());
        assertEquals("Cake base v3", versions.get(0).getName());
        assertEquals(new BigDecimal("4.000"), versions.get(0).getItems().get(0).getQuantity());
        assertEquals("Cake base v2", versions.get(1).getName());
        assertEquals(new BigDecimal("3.000"), versions.get(1).getItems().get(0).getQuantity());
        assertEquals("Cake base", versions.get(2).getName());
        assertEquals(new BigDecimal("2.000"), versions.get(2).getItems().get(0).getQuantity());
        assertEquals(3, recipeVersionRepository.findByRecipeIdOrderByVersionNumberDesc(created.getId()).size());
    }

    @Test
    void findVersionsOfUnknownRecipeThrowsLikeTheOtherReads() {
        assertThrows(NoSuchElementException.class, () -> recipeService.findVersions(999999L));
    }

    private RecipeCreateRequest createRequest(String name, Long outputItemId, BigDecimal yield, List<RecipeItemRequest> items) {
        RecipeCreateRequest request = new RecipeCreateRequest();
        request.setName(name);
        request.setOutputItemId(outputItemId);
        request.setYieldQuantity(yield);
        request.setItems(items);
        return request;
    }

    private RecipeUpdateRequest updateRequest(String name, Long outputItemId, BigDecimal yield, List<RecipeItemRequest> items) {
        RecipeUpdateRequest request = new RecipeUpdateRequest();
        request.setName(name);
        request.setOutputItemId(outputItemId);
        request.setYieldQuantity(yield);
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
