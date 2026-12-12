package br.com.bratatouille.management.item.service;

import br.com.bratatouille.management.generated.model.CreateItemRequest;
import br.com.bratatouille.management.generated.model.ItemResponse;
import br.com.bratatouille.management.generated.model.RecipeCreateRequest;
import br.com.bratatouille.management.generated.model.RecipeItemRequest;
import br.com.bratatouille.management.generated.model.RecipeResponse;
import br.com.bratatouille.management.generated.model.UpdateItemRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.recipe.service.RecipeService;
import br.com.bratatouille.management.sellableStock.entity.SellableStock;
import br.com.bratatouille.management.sellableStock.repository.SellableStockRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ItemServiceIT {

    @Autowired
    private ItemService itemService;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private SellableStockRepository sellableStockRepository;

    @Autowired
    private RecipeService recipeService;

    @Test
    void createAndFindItemPersistsInventoryRules() {
        long initialCount = itemRepository.count();

        CreateItemRequest request = new CreateItemRequest();
        request.setName("Flour");
        request.setType(CreateItemRequest.TypeEnum.INGREDIENT);
        request.setBaseUnit(CreateItemRequest.BaseUnitEnum.G);
        request.setLowStockThreshold(new BigDecimal("10.000"));
        request.setCriticalStockThreshold(new BigDecimal("5.000"));
        request.setPricePf(new BigDecimal("18.50"));
        request.setPricePj(new BigDecimal("24.90"));

        ItemResponse created = itemService.create(request);

        assertNotNull(created.getId());
        assertEquals("Flour", created.getName());
        assertEquals(CreateItemRequest.TypeEnum.INGREDIENT, CreateItemRequest.TypeEnum.valueOf(created.getType().name()));
        assertEquals(0, new BigDecimal("10.000").compareTo(created.getLowStockThreshold()));
        assertEquals(0, new BigDecimal("5.000").compareTo(created.getCriticalStockThreshold()));
        assertEquals(new BigDecimal("18.50"), created.getPricePf());
        assertEquals(new BigDecimal("24.90"), created.getPricePj());

        ItemResponse found = itemService.findById(created.getId());

        assertEquals(created.getId(), found.getId());
        assertEquals("Flour", found.getName());
        assertEquals(initialCount + 1, itemRepository.count());
    }

    @Test
    void createRejectsInvalidThresholdHierarchy() {
        long initialCount = itemRepository.count();

        CreateItemRequest request = new CreateItemRequest();
        request.setName("Invalid Item");
        request.setType(CreateItemRequest.TypeEnum.PACKAGING);
        request.setBaseUnit(CreateItemRequest.BaseUnitEnum.UN);
        request.setLowStockThreshold(new BigDecimal("2.000"));
        request.setCriticalStockThreshold(new BigDecimal("3.000"));
        request.setPricePf(new BigDecimal("18.50"));
        request.setPricePj(new BigDecimal("24.90"));

        assertThrows(IllegalArgumentException.class, () -> itemService.create(request));
        assertEquals(initialCount, itemRepository.count());
    }

    @Test
    void createFinishedProductRejectsMissingPrices() {
        // Decided rule (Thiago, 2026-12-09, final): a finished product must
        // be born with both sale prices; a price-less finished product
        // silently behaves as R$ 0 and breaks simulation, production and
        // sale calculations. Since 2026-12-11 the guard applies only to
        // FINISHED_PRODUCT — ingredients and packaging are born price-less
        // in the structural registration (see the two tests below).
        long initialCount = itemRepository.count();

        CreateItemRequest request = new CreateItemRequest();
        request.setName("No Price Item");
        request.setType(CreateItemRequest.TypeEnum.FINISHED_PRODUCT);
        request.setBaseUnit(CreateItemRequest.BaseUnitEnum.UN);
        request.setLowStockThreshold(new BigDecimal("2.000"));
        request.setCriticalStockThreshold(new BigDecimal("1.000"));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class, () -> itemService.create(request));

        assertEquals("pricePf is required", exception.getMessage());
        assertEquals(initialCount, itemRepository.count());
    }

    @Test
    void createFinishedProductRejectsMissingPricePfOnly() {
        long initialCount = itemRepository.count();

        CreateItemRequest request = new CreateItemRequest();
        request.setName("Jam without PF price");
        request.setType(CreateItemRequest.TypeEnum.FINISHED_PRODUCT);
        request.setBaseUnit(CreateItemRequest.BaseUnitEnum.UN);
        request.setLowStockThreshold(new BigDecimal("2.000"));
        request.setCriticalStockThreshold(new BigDecimal("1.000"));
        request.setPricePj(new BigDecimal("22.10"));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class, () -> itemService.create(request));

        assertEquals("pricePf is required", exception.getMessage());
        assertEquals(initialCount, itemRepository.count());
    }

    @Test
    void createFinishedProductRejectsMissingPricePjOnly() {
        long initialCount = itemRepository.count();

        CreateItemRequest request = new CreateItemRequest();
        request.setName("Jam without PJ price");
        request.setType(CreateItemRequest.TypeEnum.FINISHED_PRODUCT);
        request.setBaseUnit(CreateItemRequest.BaseUnitEnum.UN);
        request.setLowStockThreshold(new BigDecimal("2.000"));
        request.setCriticalStockThreshold(new BigDecimal("1.000"));
        request.setPricePf(new BigDecimal("35.00"));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class, () -> itemService.create(request));

        assertEquals("pricePj is required", exception.getMessage());
        assertEquals(initialCount, itemRepository.count());
    }

    @Test
    void createIngredientWithoutPricesSucceeds() {
        // Structural registration (Thiago, 2026-12-11): ingredients are
        // registered with no values at all; prices arrive later, through
        // purchases. The item must persist with both prices null.
        CreateItemRequest request = new CreateItemRequest();
        request.setName("Black olives");
        request.setType(CreateItemRequest.TypeEnum.INGREDIENT);
        request.setBaseUnit(CreateItemRequest.BaseUnitEnum.G);
        request.setLowStockThreshold(new BigDecimal("10.000"));
        request.setCriticalStockThreshold(new BigDecimal("5.000"));

        ItemResponse created = itemService.create(request);

        assertNotNull(created.getId());
        assertNull(created.getPricePf());
        assertNull(created.getPricePj());

        Item persisted = itemRepository.findById(created.getId()).orElseThrow();
        assertEquals(ItemType.INGREDIENT, persisted.getType());
        assertNull(persisted.getPricePf());
        assertNull(persisted.getPricePj());
    }

    @Test
    void createPackagingWithoutPricesSucceeds() {
        // Same structural rule as ingredients: jars, lids and labels are
        // registered without prices.
        CreateItemRequest request = new CreateItemRequest();
        request.setName("Glass jar 150g");
        request.setType(CreateItemRequest.TypeEnum.PACKAGING);
        request.setBaseUnit(CreateItemRequest.BaseUnitEnum.UN);
        request.setLowStockThreshold(new BigDecimal("10.000"));
        request.setCriticalStockThreshold(new BigDecimal("5.000"));

        ItemResponse created = itemService.create(request);

        assertNotNull(created.getId());
        assertNull(created.getPricePf());
        assertNull(created.getPricePj());

        Item persisted = itemRepository.findById(created.getId()).orElseThrow();
        assertEquals(ItemType.PACKAGING, persisted.getType());
        assertNull(persisted.getPricePf());
        assertNull(persisted.getPricePj());
    }

    @Test
    void recipeWithPriceLessIngredientCreatesNormally() {
        // The structural load end to end: a price-less ingredient (created
        // through the item registration) is referenced by a recipe whose
        // output finished product is also born price-less.
        CreateItemRequest ingredientRequest = new CreateItemRequest();
        ingredientRequest.setName("Olive oil");
        ingredientRequest.setType(CreateItemRequest.TypeEnum.INGREDIENT);
        ingredientRequest.setBaseUnit(CreateItemRequest.BaseUnitEnum.ML);
        ingredientRequest.setLowStockThreshold(new BigDecimal("10.000"));
        ingredientRequest.setCriticalStockThreshold(new BigDecimal("5.000"));

        ItemResponse ingredient = itemService.create(ingredientRequest);

        RecipeItemRequest recipeItem = new RecipeItemRequest();
        recipeItem.setItemId(ingredient.getId());
        recipeItem.setQuantity(new BigDecimal("0.200"));

        RecipeCreateRequest recipeRequest = new RecipeCreateRequest();
        recipeRequest.setName("Structural tapenade");
        recipeRequest.setOutputItemName("Structural tapenade");
        recipeRequest.setItems(java.util.List.of(recipeItem));

        RecipeResponse created = recipeService.create(recipeRequest);

        assertNotNull(created.getId());
        assertEquals(1, created.getItems().size());
        assertEquals(ingredient.getId(), created.getItems().get(0).getItemId());

        Item outputItem = itemRepository.findById(created.getOutputItemId()).orElseThrow();
        assertEquals(ItemType.FINISHED_PRODUCT, outputItem.getType());
        assertNull(outputItem.getPricePf());
        assertNull(outputItem.getPricePj());
    }

    private Item savePriceLessItem(String name, ItemType type) {
        return itemRepository.save(new Item(
                name,
                type,
                UnitType.UN,
                new BigDecimal("5.000"),
                new BigDecimal("2.000")
        ));
    }

    @Test
    void updateFinishedProductWithoutPricesIsRejected() {
        // Recipe outputs are born without prices on purpose; the first edit
        // of a finished product must set the prices instead of silently
        // keeping "no price" forever.
        Item item = savePriceLessItem("Priceless tapenade", ItemType.FINISHED_PRODUCT);

        UpdateItemRequest request = new UpdateItemRequest();
        request.setName("Priceless tapenade");

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class, () -> itemService.update(item.getId(), request));

        assertEquals("pricePf is required", exception.getMessage());
        assertNull(itemRepository.findById(item.getId()).orElseThrow().getPricePf());
        assertNull(itemRepository.findById(item.getId()).orElseThrow().getPricePj());
    }

    @Test
    void updateFinishedProductWithOnlyOnePriceIsRejected() {
        Item item = savePriceLessItem("Half priced jam", ItemType.FINISHED_PRODUCT);

        UpdateItemRequest request = new UpdateItemRequest();
        request.setName("Half priced jam");
        request.setPricePf(new BigDecimal("35.00"));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class, () -> itemService.update(item.getId(), request));

        assertEquals("pricePj is required", exception.getMessage());
    }

    @Test
    void updateFinishedProductProvidingPricesSucceeds() {
        Item item = savePriceLessItem("Jam awaiting price", ItemType.FINISHED_PRODUCT);

        UpdateItemRequest request = new UpdateItemRequest();
        request.setName("Jam awaiting price");
        request.setPricePf(new BigDecimal("35.00"));
        request.setPricePj(new BigDecimal("22.10"));

        ItemResponse updated = itemService.update(item.getId(), request);

        assertEquals(new BigDecimal("35.00"), updated.getPricePf());
        assertEquals(new BigDecimal("22.10"), updated.getPricePj());

        Item persisted = itemRepository.findById(item.getId()).orElseThrow();
        assertEquals(new BigDecimal("35.00"), persisted.getPricePf());
        assertEquals(new BigDecimal("22.10"), persisted.getPricePj());
    }

    @Test
    void createFinishedProductCreatesSellableStockRow() {
        CreateItemRequest request = new CreateItemRequest();
        request.setName("Tapenade");
        request.setType(CreateItemRequest.TypeEnum.FINISHED_PRODUCT);
        request.setBaseUnit(CreateItemRequest.BaseUnitEnum.UN);
        request.setLowStockThreshold(new BigDecimal("10.000"));
        request.setCriticalStockThreshold(new BigDecimal("5.000"));
        request.setPricePf(new BigDecimal("35.00"));
        request.setPricePj(new BigDecimal("22.10"));

        ItemResponse created = itemService.create(request);

        SellableStock row = sellableStockRepository.findByItemId(created.getId()).orElseThrow();
        assertEquals(Boolean.TRUE, row.getInfinite());
        assertEquals(Boolean.TRUE, row.getActive());
        assertEquals(new BigDecimal("35.00"), row.getPricePf());
        assertEquals(new BigDecimal("22.10"), row.getPricePj());
    }

    @Test
    void createIngredientDoesNotCreateSellableStockRow() {
        CreateItemRequest request = new CreateItemRequest();
        request.setName("Basil");
        request.setType(CreateItemRequest.TypeEnum.INGREDIENT);
        request.setBaseUnit(CreateItemRequest.BaseUnitEnum.G);
        request.setLowStockThreshold(new BigDecimal("10.000"));
        request.setCriticalStockThreshold(new BigDecimal("5.000"));
        request.setPricePf(new BigDecimal("18.50"));
        request.setPricePj(new BigDecimal("24.90"));

        ItemResponse created = itemService.create(request);

        assertTrue(sellableStockRepository.findByItemId(created.getId()).isEmpty());
    }

    @Test
    void updateFinishedProductProvidingPricesCreatesSellableStockRow() {
        // The real "gain prices" path for recipe outputs: the first edit that
        // completes both prices must also put the product in the showcase.
        Item item = savePriceLessItem("Jam awaiting showcase", ItemType.FINISHED_PRODUCT);

        UpdateItemRequest request = new UpdateItemRequest();
        request.setName("Jam awaiting showcase");
        request.setPricePf(new BigDecimal("35.00"));
        request.setPricePj(new BigDecimal("22.10"));

        itemService.update(item.getId(), request);

        SellableStock row = sellableStockRepository.findByItemId(item.getId()).orElseThrow();
        assertEquals(Boolean.TRUE, row.getInfinite());
        assertEquals(Boolean.TRUE, row.getActive());
        assertEquals(new BigDecimal("35.00"), row.getPricePf());
        assertEquals(new BigDecimal("22.10"), row.getPricePj());
    }

    @Test
    void updateIngredientWithoutPricesRemainsAllowed() {
        Item item = savePriceLessItem("Priceless basil", ItemType.INGREDIENT);

        UpdateItemRequest request = new UpdateItemRequest();
        request.setName("Priceless basil (fresh)");

        ItemResponse updated = itemService.update(item.getId(), request);

        assertEquals("Priceless basil (fresh)", updated.getName());
        assertNull(updated.getPricePf());
        assertNull(updated.getPricePj());
    }

    @Test
    void createWithYieldPercentagePersistsIt() {
        CreateItemRequest request = new CreateItemRequest();
        request.setName("Yield olive");
        request.setType(CreateItemRequest.TypeEnum.INGREDIENT);
        request.setBaseUnit(CreateItemRequest.BaseUnitEnum.G);
        request.setPricePf(new BigDecimal("18.50"));
        request.setPricePj(new BigDecimal("24.90"));
        request.setYieldPercentage(new BigDecimal("0.8"));

        ItemResponse created = itemService.create(request);

        assertEquals(0, new BigDecimal("0.8").compareTo(created.getYieldPercentage()));
        assertEquals(0, new BigDecimal("0.8").compareTo(
                itemService.findById(created.getId()).getYieldPercentage()));
    }

    @Test
    void createRejectsYieldPercentageOutOfRange() {
        CreateItemRequest zero = new CreateItemRequest();
        zero.setName("Zero yield olive");
        zero.setType(CreateItemRequest.TypeEnum.INGREDIENT);
        zero.setBaseUnit(CreateItemRequest.BaseUnitEnum.G);
        zero.setPricePf(new BigDecimal("18.50"));
        zero.setPricePj(new BigDecimal("24.90"));
        zero.setYieldPercentage(BigDecimal.ZERO);
        assertThrows(IllegalArgumentException.class, () -> itemService.create(zero));

        CreateItemRequest aboveOne = new CreateItemRequest();
        aboveOne.setName("Impossible yield olive");
        aboveOne.setType(CreateItemRequest.TypeEnum.INGREDIENT);
        aboveOne.setBaseUnit(CreateItemRequest.BaseUnitEnum.G);
        aboveOne.setPricePf(new BigDecimal("18.50"));
        aboveOne.setPricePj(new BigDecimal("24.90"));
        aboveOne.setYieldPercentage(new BigDecimal("1.5"));
        assertThrows(IllegalArgumentException.class, () -> itemService.create(aboveOne));
    }

    @Test
    void updateChangesYieldPercentageAndKeepsItWhenAbsent() {
        Item item = savePriceLessItem("Yield-updatable olive", ItemType.INGREDIENT);

        UpdateItemRequest withYield = new UpdateItemRequest();
        withYield.setName("Yield-updatable olive");
        withYield.setYieldPercentage(new BigDecimal("0.75"));
        ItemResponse updated = itemService.update(item.getId(), withYield);
        assertEquals(0, new BigDecimal("0.75").compareTo(updated.getYieldPercentage()));

        UpdateItemRequest withoutYield = new UpdateItemRequest();
        withoutYield.setName("Yield-updatable olive");
        ItemResponse kept = itemService.update(item.getId(), withoutYield);
        assertEquals(0, new BigDecimal("0.75").compareTo(kept.getYieldPercentage()));
    }
}
