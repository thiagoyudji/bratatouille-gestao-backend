package br.com.bratatouille.management.item.service;

import br.com.bratatouille.management.generated.model.CreateItemRequest;
import br.com.bratatouille.management.generated.model.ItemResponse;
import br.com.bratatouille.management.generated.model.UpdateItemRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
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
    void createRejectsMissingPrices() {
        // Decided rule (Thiago, 2026-12-09, final): price is required at item
        // registration; a price-less item silently behaves as R$ 0 and breaks
        // simulation, production and sale calculations.
        long initialCount = itemRepository.count();

        CreateItemRequest request = new CreateItemRequest();
        request.setName("No Price Item");
        request.setType(CreateItemRequest.TypeEnum.PACKAGING);
        request.setBaseUnit(CreateItemRequest.BaseUnitEnum.UN);
        request.setLowStockThreshold(new BigDecimal("2.000"));
        request.setCriticalStockThreshold(new BigDecimal("1.000"));

        assertThrows(IllegalArgumentException.class, () -> itemService.create(request));
        assertEquals(initialCount, itemRepository.count());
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
}
