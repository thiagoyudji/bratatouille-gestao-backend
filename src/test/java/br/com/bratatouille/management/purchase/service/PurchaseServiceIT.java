package br.com.bratatouille.management.purchase.service;

import br.com.bratatouille.management.generated.model.PurchaseCreateRequest;
import br.com.bratatouille.management.generated.model.PurchaseItemRequest;
import br.com.bratatouille.management.generated.model.PurchaseNewItemRequest;
import br.com.bratatouille.management.generated.model.PurchaseResponse;
import br.com.bratatouille.management.generated.model.PurchaseSplitRequest;
import br.com.bratatouille.management.auth.entity.AuthUser;
import br.com.bratatouille.management.auth.entity.UserRole;
import br.com.bratatouille.management.auth.repository.AuthUserRepository;
import br.com.bratatouille.management.financialClosing.entity.FinancialClosing;
import br.com.bratatouille.management.financialClosing.repository.FinancialClosingRepository;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.partner.entity.Partner;
import br.com.bratatouille.management.partner.entity.PartnerRole;
import br.com.bratatouille.management.partner.repository.PartnerRepository;
import br.com.bratatouille.management.stock.entity.Stock;
import br.com.bratatouille.management.stock.entity.StockMovement;
import br.com.bratatouille.management.stock.entity.StockMovementType;
import br.com.bratatouille.management.stock.repository.StockMovementRepository;
import br.com.bratatouille.management.stock.repository.StockRepository;
import br.com.bratatouille.management.purchase.repository.PurchaseRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class PurchaseServiceIT {

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private PurchaseRepository purchaseRepository;

    @Autowired
    private FinancialClosingRepository financialClosingRepository;

    @Autowired
    private PartnerRepository partnerRepository;

    @Autowired
    private AuthUserRepository authUserRepository;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private StockRepository stockRepository;

    @Autowired
    private StockMovementRepository stockMovementRepository;

    @SpyBean
    private br.com.bratatouille.management.stock.service.StockService stockService;

    @PersistenceContext
    private EntityManager entityManager;

    @Test
    void purchaseInKilogramsPersistsCanonicalGramsAndPreservesCost() {
        Item sugar = itemRepository.save(new Item(
                "Kilogram sugar", ItemType.INGREDIENT, UnitType.G, null, null
        ));
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE);
        request.setPurchaseDate(LocalDate.of(2026, 10, 21));
        request.setSupplier("Unit conversion supplier");

        PurchaseItemRequest line = new PurchaseItemRequest();
        line.setItemId(sugar.getId());
        line.setQuantity(new BigDecimal("2.5"));
        line.setUnit(PurchaseItemRequest.UnitEnum.KG);
        line.setTotalValue(new BigDecimal("35.00"));
        request.setItems(List.of(line));

        PurchaseResponse saved = purchaseService.create(request);
        assertEquals(0, new BigDecimal("2500").compareTo(saved.getItems().get(0).getQuantity()));
        assertEquals(PurchaseResponse.class, saved.getClass());
        assertEquals(0, new BigDecimal("2500").compareTo(
                stockRepository.findByItemId(sugar.getId()).orElseThrow().getQuantity()));
        assertEquals(0, new BigDecimal("35").compareTo(saved.getTotalAmount()));
        assertTrue(stockMovementRepository.findAll().stream()
                .anyMatch(m -> m.getItem().getId().equals(sugar.getId())
                        && m.getType() == StockMovementType.PURCHASE_ENTRY
                        && m.getQuantity().compareTo(new BigDecimal("2500")) == 0));
    }

    @Test
    void createPurchaseIncreasesStockAndRegistersMovement() {
        long initialPurchaseCount = purchaseRepository.count();
        long initialMovementCount = stockMovementRepository.count();

        Partner payer = partnerRepository.save(new Partner(
                "Main Partner",
                true,
                new BigDecimal("50.00"),
                LocalDateTime.of(2026, 8, 1, 10, 0),
                new HashSet<>(Set.of(PartnerRole.ADMIN))
        ));
        payer.associateAuthUser(authUserRepository.save(new AuthUser(
                "main.partner.stock",
                "test-password-hash",
                UserRole.ADMIN
        )));

        Item flour = itemRepository.save(new Item(
                "Flour",
                ItemType.INGREDIENT,
                UnitType.G,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.PARTNER);
        request.setPaidByPartnerId(payer.getId());
        request.setPurchaseDate(LocalDate.of(2026, 8, 4));
        request.setSupplier("Supplier A");
        request.setNote("Initial restock");

        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(flour.getId());
        purchaseItem.setQuantity(new BigDecimal("3.500"));
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(new BigDecimal("70.00"));
        request.setItems(List.of(purchaseItem));

        PurchaseResponse response = purchaseService.create(request);

        assertNotNull(response.getId());
        assertEquals(LocalDate.of(2026, 8, 4), response.getPurchaseDate());
        assertEquals(new BigDecimal("70.00"), response.getTotalAmount());
        assertEquals(1, response.getItems().size());
        // PR-B: a partner purchase is born as a pending reimbursement, with
        // no splits; the split this test asserts on is born at conversion.
        assertEquals(0, response.getSplits().size());
        assertEquals(PurchaseResponse.ReimbursementStatusEnum.PENDING, response.getReimbursementStatus());

        PurchaseSplitRequest split = new PurchaseSplitRequest();
        split.setPartnerId(payer.getId());
        split.setPercentage(new BigDecimal("100.00"));
        br.com.bratatouille.management.generated.model.PurchaseConvertRequest convert =
                new br.com.bratatouille.management.generated.model.PurchaseConvertRequest();
        convert.setConvertedByPartnerId(payer.getId());
        convert.setSplits(List.of(split));
        PurchaseResponse converted = purchaseService.convertToSplit(response.getId(), convert);
        assertEquals(1, converted.getSplits().size());
        assertEquals(PurchaseResponse.ReimbursementStatusEnum.CONVERTED_TO_SPLIT,
                converted.getReimbursementStatus());

        Stock stock = stockRepository.findByItemId(flour.getId()).orElseThrow();
        assertEquals(new BigDecimal("3.500"), stock.getQuantity());

        List<StockMovement> movements = stockMovementRepository.findAll().stream()
                .filter(movement -> response.getId().equals(movement.getSourceId()))
                .toList();
        assertEquals(1, movements.size());
        StockMovement movement = movements.get(0);
        assertEquals(flour.getId(), movement.getItem().getId());
        assertEquals(new BigDecimal("3.500"), movement.getQuantity());
        assertEquals(StockMovementType.PURCHASE_ENTRY, movement.getType());
        assertEquals(response.getId(), movement.getSourceId());

        assertEquals(initialPurchaseCount + 1, purchaseRepository.count());
        assertEquals(initialMovementCount + 1, stockMovementRepository.count());
        assertTrue(purchaseRepository.findById(response.getId()).isPresent());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void createPurchaseRollsBackWhenStockUpdateFailsOnSecondItem() {
        long initialPurchaseCount = purchaseRepository.count();
        long initialMovementCount = stockMovementRepository.count();

        Partner payer = partnerRepository.save(new Partner(
                "Main Partner",
                true,
                new BigDecimal("50.00"),
                LocalDateTime.of(2026, 8, 1, 10, 0),
                new HashSet<>(Set.of(PartnerRole.ADMIN))
        ));
        payer.associateAuthUser(authUserRepository.save(new AuthUser(
                "main.partner.rollback",
                "test-password-hash",
                UserRole.ADMIN
        )));
        payer = partnerRepository.save(payer);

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

        doAnswer(invocation -> {
            Item item = invocation.getArgument(0);
            if (flour.getId().equals(item.getId())) {
                return invocation.callRealMethod();
            }

            throw new IllegalStateException("boom");
        }).when(stockService).addFromPurchase(any(), any(), any());

        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.PARTNER);
        request.setPaidByPartnerId(payer.getId());
        request.setPurchaseDate(LocalDate.of(2026, 8, 4));
        request.setSupplier("Supplier A");

        PurchaseItemRequest firstItem = new PurchaseItemRequest();
        firstItem.setItemId(flour.getId());
        firstItem.setQuantity(new BigDecimal("3.500"));
        firstItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        firstItem.setTotalValue(new BigDecimal("70.00"));

        PurchaseItemRequest secondItem = new PurchaseItemRequest();
        secondItem.setItemId(sugar.getId());
        secondItem.setQuantity(new BigDecimal("1.000"));
        secondItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        secondItem.setTotalValue(new BigDecimal("20.00"));

        request.setItems(List.of(firstItem, secondItem));

        // PR-B: no splits at creation (partner purchases start pending), so
        // the stock failure is what aborts this creation, as before.
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> purchaseService.create(request));

        assertEquals(initialPurchaseCount, purchaseRepository.count());
        assertEquals(initialMovementCount, stockMovementRepository.count());
        assertTrue(stockRepository.findByItemId(flour.getId()).isEmpty());
        assertTrue(stockRepository.findByItemId(sugar.getId()).isEmpty());
    }

    @Test
    void createPurchaseRejectsPurchaseDateInsideClosedPeriod() {
        long initialPurchaseCount = purchaseRepository.count();

        financialClosingRepository.save(new FinancialClosing(
                LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 31), "{}"));

        Item flour = itemRepository.save(new Item(
                "Closed period flour",
                ItemType.INGREDIENT,
                UnitType.G,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE);
        request.setPurchaseDate(LocalDate.of(2026, 8, 15));
        request.setSupplier("Closed period supplier");

        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(flour.getId());
        purchaseItem.setQuantity(new BigDecimal("1.000"));
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(new BigDecimal("10.00"));
        request.setItems(List.of(purchaseItem));

        IllegalStateException exception = assertThrows(
                IllegalStateException.class, () -> purchaseService.create(request));

        assertEquals("Cannot modify data from a closed period", exception.getMessage());
        assertEquals(initialPurchaseCount, purchaseRepository.count());
    }

    @Test
    void createPurchasePaidByBratatouilleDoesNotRequireTechnicalPartner() {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE);
        request.setPurchaseDate(LocalDate.of(2026, 8, 18));
        request.setSupplier("Local supplier");

        PurchaseNewItemRequest newItem = new PurchaseNewItemRequest();
        newItem.setName("Integrated pepper");
        newItem.setType(PurchaseNewItemRequest.TypeEnum.INGREDIENT);
        newItem.setBaseUnit(PurchaseNewItemRequest.BaseUnitEnum.G);
        newItem.setPricePf(new BigDecimal("9.90"));
        newItem.setPricePj(new BigDecimal("7.50"));

        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setNewItem(newItem);
        purchaseItem.setQuantity(new BigDecimal("2000"));
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(new BigDecimal("12.50"));
        request.setItems(List.of(purchaseItem));

        PurchaseResponse response = purchaseService.create(request);

        assertEquals("BRATATOUILLE", response.getPayerType().getValue());
        assertTrue(response.getPaidByPartnerId() == null);
        assertEquals(new BigDecimal("12.50"), response.getTotalAmount());
        assertEquals(1, response.getItems().size());
        assertTrue(response.getSplits().isEmpty());
        assertTrue(purchaseRepository.findById(response.getId()).orElseThrow().getPaidBy() == null);
    }

    @Test
    void findByIdReturnsCompanyPurchaseAfterReloadFromDatabase() {
        Item item = itemRepository.save(new Item(
                "Detail lookup herb", ItemType.INGREDIENT, UnitType.G, null, null
        ));

        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE);
        request.setPurchaseDate(LocalDate.of(2026, 8, 20));
        request.setSupplier("Detail lookup supplier");

        PurchaseItemRequest line = new PurchaseItemRequest();
        line.setItemId(item.getId());
        line.setQuantity(new BigDecimal("1000"));
        line.setUnit(PurchaseItemRequest.UnitEnum.G);
        line.setTotalValue(new BigDecimal("20.00"));
        request.setItems(List.of(line));

        PurchaseResponse created = purchaseService.create(request);

        // Regression (live 404 on GET /api/purchases/{id} for company
        // purchases): the created entity still sits in the first-level cache
        // inside this transaction, which is how the defect hid from the older
        // tests. Flush and clear so the detail read below is forced to load
        // the row from the database, exactly like a fresh HTTP request.
        entityManager.flush();
        entityManager.clear();

        PurchaseResponse found = purchaseService.findById(created.getId());

        assertEquals(created.getId(), found.getId());
        assertEquals("BRATATOUILLE", found.getPayerType().getValue());
        assertTrue(found.getPaidByPartnerId() == null);
    }

    @Test
    void createPurchaseWithLongNotePersistsSuccessfully() {
        // Regression (live 500 on POST /api/purchases): notes longer than the
        // old VARCHAR(255) column failed the insert with SQLState 22001.
        String longNote = "Invoice divergence settled by Pix refund at the store. ".repeat(10);
        assertTrue(longNote.length() > 255);

        PurchaseCreateRequest request = requestWithNewItem(
                "Long note herb", new BigDecimal("9.90"), new BigDecimal("7.50"));
        request.setNote(longNote);

        PurchaseResponse created = purchaseService.create(request);

        assertEquals(longNote, created.getNote());

        entityManager.flush();
        entityManager.clear();

        assertEquals(longNote, purchaseService.findById(created.getId()).getNote());
    }

    @Test
    void createPurchaseRejectsSupplierLongerThan255Characters() {
        PurchaseCreateRequest request = requestWithNewItem(
                "Supplier length herb", new BigDecimal("9.90"), new BigDecimal("7.50"));
        request.setSupplier("S".repeat(256));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class, () -> purchaseService.create(request));

        assertEquals("supplier must have at most 255 characters", exception.getMessage());
    }

    private PurchaseCreateRequest requestWithNewItem(String itemName, BigDecimal pricePf, BigDecimal pricePj) {
        PurchaseNewItemRequest newItem = new PurchaseNewItemRequest();
        newItem.setName(itemName);
        newItem.setType(PurchaseNewItemRequest.TypeEnum.INGREDIENT);
        newItem.setBaseUnit(PurchaseNewItemRequest.BaseUnitEnum.G);
        newItem.setPricePf(pricePf);
        newItem.setPricePj(pricePj);

        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setNewItem(newItem);
        purchaseItem.setQuantity(new BigDecimal("1000"));
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(new BigDecimal("20.00"));

        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE);
        request.setPurchaseDate(LocalDate.of(2026, 8, 19));
        request.setSupplier("Price rule supplier");
        request.setItems(List.of(purchaseItem));
        return request;
    }

    @Test
    void createPurchaseWithNewItemRejectsMissingPricePf() {
        long initialPurchaseCount = purchaseRepository.count();

        PurchaseCreateRequest request = requestWithNewItem("Priceless PF herb", null, new BigDecimal("7.50"));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class, () -> purchaseService.create(request));

        assertEquals("pricePf is required", exception.getMessage());
        assertEquals(initialPurchaseCount, purchaseRepository.count());
        assertTrue(itemRepository.findAll().stream()
                .noneMatch(item -> item.getName().equals("Priceless PF herb")));
    }

    @Test
    void createPurchaseWithNewItemRejectsMissingPricePj() {
        long initialPurchaseCount = purchaseRepository.count();

        PurchaseCreateRequest request = requestWithNewItem("Priceless PJ herb", new BigDecimal("9.90"), null);

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class, () -> purchaseService.create(request));

        assertEquals("pricePj is required", exception.getMessage());
        assertEquals(initialPurchaseCount, purchaseRepository.count());
        assertTrue(itemRepository.findAll().stream()
                .noneMatch(item -> item.getName().equals("Priceless PJ herb")));
    }

    @Test
    void createPurchaseWithNewItemPersistsPrices() {
        PurchaseCreateRequest request = requestWithNewItem(
                "Priced herb", new BigDecimal("35.00"), new BigDecimal("22.10"));

        PurchaseResponse response = purchaseService.create(request);

        assertEquals(1, response.getItems().size());
        Long createdItemId = response.getItems().get(0).getItemId();
        assertNotNull(createdItemId);

        Item createdItem = itemRepository.findById(createdItemId).orElseThrow();
        assertEquals(new BigDecimal("35.00"), createdItem.getPricePf());
        assertEquals(new BigDecimal("22.10"), createdItem.getPricePj());
    }
}
