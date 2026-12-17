package br.com.bratatouille.management.production.service;

import br.com.bratatouille.management.auth.entity.AuthUser;
import br.com.bratatouille.management.auth.entity.UserRole;
import br.com.bratatouille.management.auth.repository.AuthUserRepository;
import br.com.bratatouille.management.financialClosing.entity.FinancialClosing;
import br.com.bratatouille.management.financialClosing.repository.FinancialClosingRepository;
import br.com.bratatouille.management.generated.model.PurchaseCreateRequest;
import br.com.bratatouille.management.generated.model.PurchaseItemRequest;
import br.com.bratatouille.management.generated.model.PurchaseSplitRequest;
import br.com.bratatouille.management.generated.model.ProductionCreateRequest;
import br.com.bratatouille.management.generated.model.ProductionConsumedItemRequest;
import br.com.bratatouille.management.generated.model.ProductionResponse;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.lot.repository.LotRepository;
import br.com.bratatouille.management.partner.entity.Partner;
import br.com.bratatouille.management.partner.entity.PartnerRole;
import br.com.bratatouille.management.partner.repository.PartnerRepository;
import br.com.bratatouille.management.production.entity.Production;
import br.com.bratatouille.management.production.repository.ProductionRepository;
import br.com.bratatouille.management.purchase.service.PurchaseService;
import br.com.bratatouille.management.recipe.domain.ItemQuantityData;
import br.com.bratatouille.management.recipe.entity.Recipe;
import br.com.bratatouille.management.recipe.repository.RecipeRepository;
import br.com.bratatouille.management.stock.entity.Stock;
import br.com.bratatouille.management.stock.repository.StockRepository;
import br.com.bratatouille.management.stock.service.StockService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ProductionServiceIT {

    @Autowired
    private ProductionService productionService;

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private PartnerRepository partnerRepository;

    @Autowired
    private AuthUserRepository authUserRepository;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private RecipeRepository recipeRepository;

    @Autowired
    private StockRepository stockRepository;

    @Autowired
    private ProductionRepository productionRepository;

    @Autowired
    private LotRepository lotRepository;

    @Autowired
    private FinancialClosingRepository financialClosingRepository;

    @SpyBean
    private StockService stockService;

    @Test
    void createProductionConsumesInputsCreatesOutputAndLot() {
        long initialProductionCount = productionRepository.count();
        long initialLotCount = lotRepository.count();

        Partner payer = partnerRepository.save(new Partner(
                "Main Partner",
                true,
                new BigDecimal("50.00"),
                LocalDateTime.of(2026, 8, 1, 10, 0),
                Set.of(PartnerRole.ADMIN)
        ));

        Item flour = itemRepository.save(new Item(
                "Flour",
                ItemType.INGREDIENT,
                UnitType.G,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        Item cake = itemRepository.save(new Item(
                "Cake",
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        seedPurchase(payer, flour, new BigDecimal("10.000"), new BigDecimal("20.00"));

        Recipe recipe = recipeRepository.save(Recipe.create(
                "Cake recipe",
                cake,
                List.of(new ItemQuantityData(flour, new BigDecimal("2.000"), BigDecimal.ONE))
        ));

        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(recipe.getId());
        request.setProducedQuantity(new BigDecimal("2.000"));

        LocalDate expectedProductionDate = LocalDate.now();

        ProductionResponse response = productionService.create(request);

        assertNotNull(response.getId());
        assertEquals(recipe.getId(), response.getRecipeId());
        assertEquals(cake.getId(), response.getOutputItemId());
        assertEquals(expectedProductionDate, response.getProductionDate());
        assertEquals(new BigDecimal("2.000"), response.getProducedQuantity());
        assertTrue(response.getTotalCost().compareTo(new BigDecimal("8.00")) == 0);
        assertTrue(response.getUnitCost().compareTo(new BigDecimal("4.000000")) == 0);
        assertNotNull(response.getLotId());
        assertEquals(expectedProductionDate.plusMonths(6), response.getLotExpirationDate());
        assertEquals(1, response.getItems().size());

        assertTrue(stockRepository.findByItemId(flour.getId()).orElseThrow().getQuantity().compareTo(new BigDecimal("6.000")) == 0);
        assertEquals(new BigDecimal("2.000"), stockRepository.findByItemId(cake.getId()).orElseThrow().getQuantity());
        assertEquals(initialProductionCount + 1, productionRepository.count());
        assertEquals(initialLotCount + 1, lotRepository.count());
    }

    @Test
    void createProductionWithExplicitPastDatePersistsAndReadsBack() {
        Item flour = itemRepository.save(new Item(
                "Flour Past",
                ItemType.INGREDIENT,
                UnitType.G,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        Item cake = itemRepository.save(new Item(
                "Cake Past",
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        seedBratatouillePurchase(flour, new BigDecimal("10.000"), new BigDecimal("20.00"));

        Recipe recipe = recipeRepository.save(Recipe.create(
                "Cake past recipe",
                cake,
                List.of(new ItemQuantityData(flour, new BigDecimal("2.000"), BigDecimal.ONE))
        ));

        // The kitchen produced five days ago and is only launching it now:
        // the production must land on the real day, not on the launch day.
        LocalDate pastDate = LocalDate.now().minusDays(5);

        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(recipe.getId());
        request.setProducedQuantity(new BigDecimal("2.000"));
        request.setProductionDate(pastDate);

        ProductionResponse response = productionService.create(request);

        assertEquals(pastDate, response.getProductionDate());
        assertEquals(pastDate.plusMonths(6), response.getLotExpirationDate());

        ProductionResponse reread = productionService.findById(response.getId());
        assertEquals(pastDate, reread.getProductionDate());

        Production persisted = productionRepository.findById(response.getId()).orElseThrow();
        assertEquals(pastDate, persisted.getProductionDate());
        assertEquals(pastDate, persisted.getLot().getProductionDate());
    }

    @Test
    void createProductionRejectsFutureProductionDate() {
        long initialProductionCount = productionRepository.count();

        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(1L);
        request.setProducedQuantity(new BigDecimal("2.000"));
        request.setProductionDate(LocalDate.now().plusDays(1));

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class, () -> productionService.create(request));
        assertTrue(ex.getMessage().contains("productionDate"));

        assertEquals(initialProductionCount, productionRepository.count());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void createProductionRollsBackWhenOutputCreationFailsAfterFirstConsumption() {
        long initialProductionCount = productionRepository.count();
        long initialLotCount = lotRepository.count();

        Partner payer = partnerRepository.save(new Partner(
                "Main Partner",
                true,
                new BigDecimal("50.00"),
                LocalDateTime.of(2026, 8, 1, 10, 0),
                Set.of(PartnerRole.ADMIN)
        ));

        Item flour = itemRepository.save(new Item(
                "Flour",
                ItemType.INGREDIENT,
                UnitType.G,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        Item sugar = itemRepository.save(new Item(
                "Sugar",
                ItemType.INGREDIENT,
                UnitType.G,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        Item cake = itemRepository.save(new Item(
                "Cake",
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        seedPurchase(payer, flour, new BigDecimal("10.000"), new BigDecimal("20.00"));
        seedPurchase(payer, sugar, new BigDecimal("10.000"), new BigDecimal("30.00"));

        Recipe recipe = recipeRepository.save(Recipe.create(
                "Cake recipe",
                cake,
                List.of(
                        new ItemQuantityData(flour, new BigDecimal("2.000"), BigDecimal.ONE),
                        new ItemQuantityData(sugar, new BigDecimal("1.000"), BigDecimal.ONE)
                )
        ));

        AtomicInteger invocationCount = new AtomicInteger();
        doAnswer(invocation -> {
            int callNumber = invocationCount.incrementAndGet();

            if (callNumber == 1) {
                return invocation.callRealMethod();
            }

            throw new IllegalStateException("boom");
        }).when(stockService).removeForProduction(any(), any(), any());

        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(recipe.getId());
        request.setProducedQuantity(new BigDecimal("2.000"));

        assertThrows(IllegalStateException.class, () -> productionService.create(request));

        assertEquals(new BigDecimal("10.000"), stockRepository.findByItemId(flour.getId()).orElseThrow().getQuantity());
        assertEquals(new BigDecimal("10.000"), stockRepository.findByItemId(sugar.getId()).orElseThrow().getQuantity());
        assertTrue(stockRepository.findByItemId(cake.getId()).isEmpty());
        assertEquals(initialProductionCount, productionRepository.count());
        assertEquals(initialLotCount, lotRepository.count());
    }


    @Test
    void productionAutomaticallyConsumesPackagingAndAllowsExtraDamagedUnits() {
        Item ingredient = itemRepository.save(new Item("Auto ingredient", ItemType.INGREDIENT, UnitType.G, null, null));
        Item jar = itemRepository.save(new Item("Auto jar", ItemType.PACKAGING, UnitType.UN, null, null));
        Item label = itemRepository.save(new Item("Auto label", ItemType.PACKAGING, UnitType.UN, null, null));
        Item seal = itemRepository.save(new Item("Auto seal", ItemType.PACKAGING, UnitType.UN, null, null));
        Item output = itemRepository.save(new Item("Auto output", ItemType.FINISHED_PRODUCT, UnitType.UN, null, null));
        stockRepository.save(new Stock(ingredient, new BigDecimal("100")));
        stockRepository.save(new Stock(jar, new BigDecimal("30")));
        stockRepository.save(new Stock(label, new BigDecimal("30")));
        stockRepository.save(new Stock(seal, new BigDecimal("30")));

        Recipe recipe = recipeRepository.save(Recipe.create("Auto packaging recipe", output, null, List.of(
                new ItemQuantityData(ingredient, new BigDecimal("10")),
                new ItemQuantityData(jar, BigDecimal.ONE),
                new ItemQuantityData(label, BigDecimal.ONE),
                new ItemQuantityData(seal, BigDecimal.ONE))));

        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(recipe.getId());
        request.setProducedQuantity(new BigDecimal("5"));
        ProductionConsumedItemRequest consumedIngredient = new ProductionConsumedItemRequest();
        consumedIngredient.setItemId(ingredient.getId());
        consumedIngredient.setQuantity(new BigDecimal("40"));
        ProductionConsumedItemRequest damagedSeals = new ProductionConsumedItemRequest();
        damagedSeals.setItemId(seal.getId());
        damagedSeals.setQuantity(new BigDecimal("7"));
        request.setItems(List.of(consumedIngredient, damagedSeals));

        productionService.create(request);
        assertEquals(0, stockRepository.findByItemId(jar.getId()).orElseThrow()
                .getQuantity().compareTo(new BigDecimal("25")));
        assertEquals(0, stockRepository.findByItemId(label.getId()).orElseThrow()
                .getQuantity().compareTo(new BigDecimal("25")));
        assertEquals(0, stockRepository.findByItemId(seal.getId()).orElseThrow()
                .getQuantity().compareTo(new BigDecimal("23")));
        assertEquals(0, stockRepository.findByItemId(ingredient.getId()).orElseThrow()
                .getQuantity().compareTo(new BigDecimal("60")));
        assertEquals(0, stockRepository.findByItemId(output.getId()).orElseThrow()
                .getQuantity().compareTo(new BigDecimal("5")));
    }

    @Test
    void productionWithoutYieldRecordsExactIngredientsAndPackaging() {
        Item flour = itemRepository.save(new Item("Manual flour", ItemType.INGREDIENT, UnitType.G, null, null));
        Item pot = itemRepository.save(new Item("Manual pot", ItemType.PACKAGING, UnitType.UN, null, null));
        Item cake = itemRepository.save(new Item("Manual cake", ItemType.FINISHED_PRODUCT, UnitType.UN, null, null));
        stockRepository.save(new Stock(flour, new BigDecimal("100")));
        stockRepository.save(new Stock(pot, new BigDecimal("20")));

        Recipe recipe = recipeRepository.save(Recipe.create("Manual recipe", cake, null, List.of(
                new ItemQuantityData(flour, new BigDecimal("10")),
                new ItemQuantityData(pot, BigDecimal.ONE))));
        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(recipe.getId());
        request.setProducedQuantity(new BigDecimal("3"));

        assertThrows(IllegalArgumentException.class, () -> productionService.create(request));
        assertEquals(0, new BigDecimal("100").compareTo(
                stockRepository.findByItemId(flour.getId()).orElseThrow().getQuantity()));

        ProductionConsumedItemRequest consumedFlour = new ProductionConsumedItemRequest();
        consumedFlour.setItemId(flour.getId());
        consumedFlour.setQuantity(new BigDecimal("30"));
        ProductionConsumedItemRequest consumedPot = new ProductionConsumedItemRequest();
        consumedPot.setItemId(pot.getId());
        consumedPot.setQuantity(new BigDecimal("3"));
        request.setItems(List.of(consumedFlour, consumedPot));

        ProductionResponse response = productionService.create(request);
        assertEquals(0, new BigDecimal("3").compareTo(response.getProducedQuantity()));
        assertEquals(0, new BigDecimal("70").compareTo(
                stockRepository.findByItemId(flour.getId()).orElseThrow().getQuantity()));
        assertEquals(0, new BigDecimal("17").compareTo(
                stockRepository.findByItemId(pot.getId()).orElseThrow().getQuantity()));
        assertEquals(0, new BigDecimal("3").compareTo(
                stockRepository.findByItemId(cake.getId()).orElseThrow().getQuantity()));
    }

    @Test
    void productionRejectsIncompleteAndDuplicateConsumption() {
        Item flour = itemRepository.save(new Item("Missing flour", ItemType.INGREDIENT, UnitType.G, null, null));
        Item pot = itemRepository.save(new Item("Missing pot", ItemType.PACKAGING, UnitType.UN, null, null));
        Item cake = itemRepository.save(new Item("Missing cake", ItemType.FINISHED_PRODUCT, UnitType.UN, null, null));
        stockRepository.save(new Stock(flour, new BigDecimal("100")));
        Recipe recipe = recipeRepository.save(Recipe.create("Missing recipe", cake, null, List.of(
                new ItemQuantityData(flour, new BigDecimal("10")),
                new ItemQuantityData(pot, BigDecimal.ONE))));

        ProductionConsumedItemRequest consumed = new ProductionConsumedItemRequest();
        consumed.setItemId(flour.getId());
        consumed.setQuantity(new BigDecimal("30"));
        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(recipe.getId());
        request.setProducedQuantity(new BigDecimal("3"));
        request.setItems(List.of(consumed));

        assertThrows(IllegalArgumentException.class, () -> productionService.create(request));
        request.setItems(List.of(consumed, consumed));
        assertThrows(IllegalArgumentException.class, () -> productionService.create(request));
        assertEquals(0, new BigDecimal("100").compareTo(
                stockRepository.findByItemId(flour.getId()).orElseThrow().getQuantity()));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void findAllAndFindByIdReturnExecutedProductionOutsideTransaction() {
        // Regression for the phase-2 incident: the production was recorded and the
        // stock moved, but /producao showed "Nenhuma produção registrada".
        // Root cause: open-in-view=false and the read methods ran without a
        // transaction, so mapping the lazy items collection failed and the
        // listing errored out as if no production existed.
        AuthUser listingAdmin = authUserRepository.save(
                new AuthUser("listing-admin", "hash", UserRole.ADMIN));
        Partner payer = new Partner(
                "Listing Partner",
                true,
                new BigDecimal("50.00"),
                LocalDateTime.of(2026, 8, 1, 10, 0),
                Set.of(PartnerRole.ADMIN)
        );
        payer.associateAuthUser(listingAdmin);
        payer = partnerRepository.save(payer);

        Item flour = itemRepository.save(new Item(
                "Listing Flour",
                ItemType.INGREDIENT,
                UnitType.G,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        Item cake = itemRepository.save(new Item(
                "Listing Cake",
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        seedPartnerPurchase(payer, flour, new BigDecimal("10.000"), new BigDecimal("20.00"));

        Recipe recipe = recipeRepository.save(Recipe.create(
                "Listing recipe",
                cake,
                List.of(new ItemQuantityData(flour, new BigDecimal("2.000"), BigDecimal.ONE))
        ));

        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(recipe.getId());
        request.setProducedQuantity(new BigDecimal("2.000"));

        ProductionResponse created = productionService.create(request);

        List<ProductionResponse> all = productionService.findAll();
        ProductionResponse listed = all.stream()
                .filter(production -> production.getId().equals(created.getId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Executed production missing from findAll listing"));

        assertEquals(1, listed.getItems().size());
        assertNotNull(listed.getLotId());
        assertEquals("Listing recipe", listed.getRecipeName());

        ProductionResponse byId = productionService.findById(created.getId());
        assertEquals(created.getId(), byId.getId());
        assertEquals(1, byId.getItems().size());
        assertNotNull(byId.getLotId());
    }

    @Test
    void createProductionRejectsWhenProductionDateIsInsideClosedPeriod() {
        long initialProductionCount = productionRepository.count();

        LocalDate today = LocalDate.now();
        financialClosingRepository.save(new FinancialClosing(
                today.minusDays(1), today.plusDays(1), "{}"));

        Item flour = itemRepository.save(new Item("Guard flour", ItemType.INGREDIENT, UnitType.G, null, null));
        Item cake = itemRepository.save(new Item("Guard cake", ItemType.FINISHED_PRODUCT, UnitType.UN, null, null));
        stockRepository.save(new Stock(flour, new BigDecimal("100")));

        Recipe recipe = recipeRepository.save(Recipe.create(
                "Guard recipe",
                cake,
                List.of(new ItemQuantityData(flour, new BigDecimal("2.000"), BigDecimal.ONE))
        ));

        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(recipe.getId());
        request.setProducedQuantity(new BigDecimal("2"));

        IllegalStateException exception = assertThrows(
                IllegalStateException.class, () -> productionService.create(request));

        assertEquals("Cannot modify data from a closed period", exception.getMessage());
        assertEquals(initialProductionCount, productionRepository.count());
    }

    @Test
    void createProductionNormalizesMoneyToScaleTwoAndCalculatedQuantitiesToScaleThree() {
        Item flour = itemRepository.save(new Item(
                "Normalization flour",
                ItemType.INGREDIENT,
                UnitType.G,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));
        Item cake = itemRepository.save(new Item(
                "Normalization cake",
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        // 3 g for R$ 10.00 -> unit cost 3.333333 (scale 6)
        seedBratatouillePurchase(flour, new BigDecimal("3.000"), new BigDecimal("10.00"));

        Recipe recipe = recipeRepository.save(Recipe.create(
                "Normalization recipe",
                cake,
                new BigDecimal("3.000"),
                List.of(new ItemQuantityData(flour, new BigDecimal("1.000")))
        ));

        ProductionCreateRequest request = new ProductionCreateRequest();
        request.setRecipeId(recipe.getId());
        request.setProducedQuantity(BigDecimal.ONE);

        ProductionResponse response = productionService.create(request);

        // required = 1.000 x 1 / 3.000 = 0.333333... -> forced to scale 3
        assertEquals(new BigDecimal("0.333"), response.getItems().get(0).getConsumedQuantity());
        // item total = 3.333333 x 0.333 = 1.109999889 -> normalized to scale 2
        assertEquals(new BigDecimal("1.11"), response.getItems().get(0).getTotalCost());
        assertEquals(2, response.getItems().get(0).getTotalCost().scale());
        assertEquals(new BigDecimal("1.11"), response.getTotalCost());
        assertEquals(2, response.getTotalCost().scale());
    }

    private void seedBratatouillePurchase(Item item, BigDecimal quantity, BigDecimal totalValue) {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE);
        request.setPurchaseDate(LocalDate.of(2026, 8, 4));
        request.setSupplier("Normalization seed supplier");

        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(quantity);
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(totalValue);
        request.setItems(List.of(purchaseItem));

        purchaseService.create(request);
    }

    private void seedPartnerPurchase(Partner payer, Item item, BigDecimal quantity, BigDecimal totalValue) {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.PARTNER);
        request.setPaidByPartnerId(payer.getId());
        request.setPurchaseDate(LocalDate.of(2026, 8, 4));
        request.setSupplier("Listing seed supplier");

        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(quantity);
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(totalValue);
        request.setItems(List.of(purchaseItem));

        // PR-B: a partner purchase is born as a pending reimbursement,
        // without splits; the seed only needs the stock entry.
        purchaseService.create(request);
    }

    private void seedPurchase(Partner payer, Item item, BigDecimal quantity, BigDecimal totalValue) {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPaidByPartnerId(payer.getId());
        request.setPurchaseDate(LocalDate.of(2026, 8, 4));
        request.setSupplier("Seed supplier");

        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(quantity);
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(totalValue);
        request.setItems(List.of(purchaseItem));

        // PR-B: a partner purchase is born as a pending reimbursement,
        // without splits; the seed only needs the stock entry.
        purchaseService.create(request);
    }
}
