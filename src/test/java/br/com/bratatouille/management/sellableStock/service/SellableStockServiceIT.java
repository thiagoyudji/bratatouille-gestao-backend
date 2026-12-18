package br.com.bratatouille.management.sellableStock.service;

import br.com.bratatouille.management.generated.model.SellableStockAdminResponse;
import br.com.bratatouille.management.generated.model.SellableStockCatalogResponse;
import br.com.bratatouille.management.generated.model.SellableStockUpsertRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.sellableStock.entity.SellableStock;
import br.com.bratatouille.management.sellableStock.repository.SellableStockRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class SellableStockServiceIT {

    @Autowired
    private SellableStockService sellableStockService;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private SellableStockRepository sellableStockRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void upsertCreatesThenUpdatesSellableStock() {
        long initialCount = sellableStockRepository.count();

        Item pizza = saveItem("Pizza", ItemType.FINISHED_PRODUCT);

        SellableStockUpsertRequest createRequest = new SellableStockUpsertRequest();
        createRequest.setInfinite(true);
        createRequest.setActive(true);

        SellableStockAdminResponse created = sellableStockService.upsert(pizza.getId(), createRequest);

        assertEquals(pizza.getId(), created.getItemId());
        assertEquals("Pizza", created.getItemName());
        assertEquals(new BigDecimal("18.50"), created.getPricePf());
        assertEquals(new BigDecimal("24.90"), created.getPricePj());
        assertEquals(Boolean.TRUE, created.getInfinite());
        assertEquals(Boolean.TRUE, created.getActive());

        SellableStockUpsertRequest updateRequest = new SellableStockUpsertRequest();
        updateRequest.setInfinite(true);
        updateRequest.setActive(false);

        SellableStockAdminResponse updated = sellableStockService.upsert(pizza.getId(), updateRequest);

        assertEquals(pizza.getId(), updated.getItemId());
        assertEquals(new BigDecimal("18.50"), updated.getPricePf());
        assertEquals(new BigDecimal("24.90"), updated.getPricePj());
        assertEquals(Boolean.TRUE, updated.getInfinite());
        assertEquals(Boolean.FALSE, updated.getActive());
        assertEquals(initialCount + 1, sellableStockRepository.count());
    }

    @Test
    void upsertSetsImageAndPublicCatalogShowsIt() {
        Item pizza = saveItem("Pizza foto", ItemType.FINISHED_PRODUCT);

        SellableStockUpsertRequest request = new SellableStockUpsertRequest();
        request.setInfinite(true);
        request.setActive(true);
        request.setImageUrl("https://cdn.exemplo.com.br/pizza.jpg");
        request.setImageUrlSecondary("https://cdn.exemplo.com.br/pizza-angulo.jpg");
        request.setImageAlt("Pote de pizza artesanal");

        SellableStockAdminResponse saved = sellableStockService.upsert(pizza.getId(), request);

        assertEquals("https://cdn.exemplo.com.br/pizza.jpg", saved.getImageUrl());
        assertEquals("https://cdn.exemplo.com.br/pizza-angulo.jpg", saved.getImageUrlSecondary());
        assertEquals("Pote de pizza artesanal", saved.getImageAlt());

        SellableStockCatalogResponse catalog = sellableStockService.findCatalogByItemId(pizza.getId());
        assertEquals("https://cdn.exemplo.com.br/pizza.jpg", catalog.getImageUrl());
        assertEquals("https://cdn.exemplo.com.br/pizza-angulo.jpg", catalog.getImageUrlSecondary());
        assertEquals("Pote de pizza artesanal", catalog.getImageAlt());
    }

    @Test
    void upsertWithoutImageFieldsPreservesExistingImage() {
        Item pizza = saveItem("Pizza preserva foto", ItemType.FINISHED_PRODUCT);

        SellableStockUpsertRequest withImage = new SellableStockUpsertRequest();
        withImage.setInfinite(true);
        withImage.setActive(true);
        withImage.setImageUrl("https://cdn.exemplo.com.br/pizza.jpg");
        withImage.setImageAlt("Foto da pizza");
        sellableStockService.upsert(pizza.getId(), withImage);

        // Same merge convention as item prices: absent/null fields keep the
        // current values — a plain availability save must not wipe the photo.
        SellableStockUpsertRequest availabilityOnly = new SellableStockUpsertRequest();
        availabilityOnly.setInfinite(false);
        availabilityOnly.setActive(false);

        SellableStockAdminResponse updated = sellableStockService.upsert(pizza.getId(), availabilityOnly);

        assertEquals("https://cdn.exemplo.com.br/pizza.jpg", updated.getImageUrl());
        assertEquals("Foto da pizza", updated.getImageAlt());
    }

    @Test
    void upsertClearsImageWithEmptyString() {
        Item pizza = saveItem("Pizza limpa foto", ItemType.FINISHED_PRODUCT);

        SellableStockUpsertRequest withImage = new SellableStockUpsertRequest();
        withImage.setInfinite(true);
        withImage.setActive(true);
        withImage.setImageUrl("https://cdn.exemplo.com.br/pizza.jpg");
        withImage.setImageUrlSecondary("https://cdn.exemplo.com.br/pizza-2.jpg");
        sellableStockService.upsert(pizza.getId(), withImage);

        SellableStockUpsertRequest clear = new SellableStockUpsertRequest();
        clear.setInfinite(true);
        clear.setActive(true);
        clear.setImageUrl("");
        clear.setImageUrlSecondary("   ");

        SellableStockAdminResponse cleared = sellableStockService.upsert(pizza.getId(), clear);

        assertNull(cleared.getImageUrl());
        assertNull(cleared.getImageUrlSecondary());
    }

    @Test
    void upsertRejectsInvalidImageUrl() {
        Item pizza = saveItem("Pizza foto invalida", ItemType.FINISHED_PRODUCT);

        SellableStockUpsertRequest notAUrl = new SellableStockUpsertRequest();
        notAUrl.setInfinite(true);
        notAUrl.setActive(true);
        notAUrl.setImageUrl("isso-nao-e-uma-url");
        assertThrows(IllegalArgumentException.class,
                () -> sellableStockService.upsert(pizza.getId(), notAUrl));

        SellableStockUpsertRequest wrongScheme = new SellableStockUpsertRequest();
        wrongScheme.setInfinite(true);
        wrongScheme.setActive(true);
        wrongScheme.setImageUrl("ftp://cdn.exemplo.com.br/pizza.jpg");
        assertThrows(IllegalArgumentException.class,
                () -> sellableStockService.upsert(pizza.getId(), wrongScheme));

        SellableStockUpsertRequest tooLong = new SellableStockUpsertRequest();
        tooLong.setInfinite(true);
        tooLong.setActive(true);
        tooLong.setImageUrl("https://cdn.exemplo.com.br/" + "a".repeat(2048) + ".jpg");
        assertThrows(IllegalArgumentException.class,
                () -> sellableStockService.upsert(pizza.getId(), tooLong));

        assertTrue(sellableStockRepository.findByItemId(pizza.getId()).isEmpty());
    }

    @Test
    void upsertRejectsInvalidSecondaryImageUrl() {
        Item pizza = saveItem("Pizza foto 2 invalida", ItemType.FINISHED_PRODUCT);

        SellableStockUpsertRequest request = new SellableStockUpsertRequest();
        request.setInfinite(true);
        request.setActive(true);
        request.setImageUrl("https://cdn.exemplo.com.br/pizza.jpg");
        request.setImageUrlSecondary("javascript:alert(1)");

        assertThrows(IllegalArgumentException.class,
                () -> sellableStockService.upsert(pizza.getId(), request));
        assertTrue(sellableStockRepository.findByItemId(pizza.getId()).isEmpty());
    }

    @Test
    void catalogReturnsNullImageForProductWithoutImage() {
        Item pizza = saveItem("Pizza sem foto", ItemType.FINISHED_PRODUCT);

        SellableStockUpsertRequest request = new SellableStockUpsertRequest();
        request.setInfinite(true);
        request.setActive(true);
        sellableStockService.upsert(pizza.getId(), request);

        SellableStockCatalogResponse catalog = sellableStockService.findCatalogByItemId(pizza.getId());
        assertNull(catalog.getImageUrl());
        assertNull(catalog.getImageUrlSecondary());
        assertNull(catalog.getImageAlt());
    }

    @Test
    void upsertRejectsNonFinishedProduct() {
        long initialCount = sellableStockRepository.count();

        Item flour = saveItem("Flour", ItemType.INGREDIENT);

        SellableStockUpsertRequest request = new SellableStockUpsertRequest();
        request.setInfinite(true);
        request.setActive(true);

        assertThrows(IllegalArgumentException.class, () -> sellableStockService.upsert(flour.getId(), request));
        assertEquals(initialCount, sellableStockRepository.count());
    }

    @Test
    void ensureSellableStockCreatesRowForPricedFinishedProduct() {
        Item cake = saveItem("Cake", ItemType.FINISHED_PRODUCT);

        sellableStockService.ensureSellableStock(cake);

        SellableStock row = sellableStockRepository.findByItemId(cake.getId()).orElseThrow();
        assertEquals(Boolean.TRUE, row.getInfinite());
        assertEquals(Boolean.TRUE, row.getActive());
        assertEquals(new BigDecimal("18.50"), row.getPricePf());
        assertEquals(new BigDecimal("24.90"), row.getPricePj());
    }

    @Test
    void ensureSellableStockIsIdempotentAndPreservesExistingRow() {
        long initialCount = sellableStockRepository.count();

        Item cake = saveItem("Cake", ItemType.FINISHED_PRODUCT);

        // A manually configured row (inactive) must be preserved as is.
        SellableStockUpsertRequest request = new SellableStockUpsertRequest();
        request.setInfinite(true);
        request.setActive(false);
        sellableStockService.upsert(cake.getId(), request);

        sellableStockService.ensureSellableStock(cake);
        sellableStockService.ensureSellableStock(cake);

        assertEquals(initialCount + 1, sellableStockRepository.count());
        SellableStock row = sellableStockRepository.findByItemId(cake.getId()).orElseThrow();
        assertEquals(Boolean.FALSE, row.getActive());
    }

    @Test
    void ensureSellableStockRejectsFinishedProductWithoutPrices() {
        Item priceless = savePriceLessItem("Priceless cake", ItemType.FINISHED_PRODUCT);

        assertThrows(IllegalArgumentException.class,
                () -> sellableStockService.ensureSellableStock(priceless));
        assertTrue(sellableStockRepository.findByItemId(priceless.getId()).isEmpty());
    }

    @Test
    void ensureSellableStockRejectsNonFinishedProduct() {
        Item flour = saveItem("Flour", ItemType.INGREDIENT);

        assertThrows(IllegalArgumentException.class,
                () -> sellableStockService.ensureSellableStock(flour));
        assertTrue(sellableStockRepository.findByItemId(flour.getId()).isEmpty());
    }

    @Test
    void backfillMigrationCoversOnlyPricedFinishedProductsWithoutRow() throws Exception {
        Item priced = saveItem("Backfill cake", ItemType.FINISHED_PRODUCT);
        Item priceless = savePriceLessItem("Backfill priceless cake", ItemType.FINISHED_PRODUCT);
        Item ingredient = saveItem("Backfill flour", ItemType.INGREDIENT);
        Item alreadyInShowcase = saveItem("Backfill pie", ItemType.FINISHED_PRODUCT);
        sellableStockService.ensureSellableStock(alreadyInShowcase);

        runBackfillMigration();

        SellableStock backfilled = sellableStockRepository.findByItemId(priced.getId()).orElseThrow();
        assertEquals(Boolean.TRUE, backfilled.getInfinite());
        assertEquals(Boolean.TRUE, backfilled.getActive());
        // The migration copies the raw NUMERIC(19,6) values, so compare by
        // value (compareTo), not by scale-sensitive equals.
        assertEquals(0, new BigDecimal("18.50").compareTo(backfilled.getPricePf()));
        assertEquals(0, new BigDecimal("24.90").compareTo(backfilled.getPricePj()));
        assertTrue(sellableStockRepository.findByItemId(priceless.getId()).isEmpty());
        assertTrue(sellableStockRepository.findByItemId(ingredient.getId()).isEmpty());
        assertTrue(sellableStockRepository.findByItemId(alreadyInShowcase.getId()).isPresent());
    }

    private void runBackfillMigration() throws Exception {
        String sql;
        try (var input = getClass().getResourceAsStream("/db/migration/V9__sellable_stock_backfill.sql")) {
            assertNotNull(input);
            sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }

        String statement = Arrays.stream(sql.split("\n"))
                .filter(line -> !line.strip().startsWith("--"))
                .collect(Collectors.joining("\n"));

        jdbcTemplate.execute(statement);
    }

    private Item savePriceLessItem(String name, ItemType type) {
        Item item = new Item(
                name,
                type,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000")
        );

        return itemRepository.save(item);
    }

    private Item saveItem(String name, ItemType type) {
        Item item = new Item(
                name,
                type,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        );

        return itemRepository.save(item);
    }
}
