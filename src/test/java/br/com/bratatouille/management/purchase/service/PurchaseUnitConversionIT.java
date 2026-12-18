package br.com.bratatouille.management.purchase.service;

import br.com.bratatouille.management.generated.model.PurchaseCreateRequest;
import br.com.bratatouille.management.generated.model.PurchaseItemRequest;
import br.com.bratatouille.management.generated.model.PurchaseItemResponse;
import br.com.bratatouille.management.generated.model.PurchaseResponse;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.purchase.repository.PurchaseRepository;
import br.com.bratatouille.management.stock.entity.StockMovementType;
import br.com.bratatouille.management.stock.repository.StockMovementRepository;
import br.com.bratatouille.management.stock.repository.StockRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end proof of the purchase unit conversion: quantities typed in a
 * foreign unit (KG/L) land in stock in the item's base unit (G/ML), the
 * line total value is preserved untouched, and incompatible units are
 * refused before anything is persisted.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class PurchaseUnitConversionIT {

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private PurchaseRepository purchaseRepository;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private StockRepository stockRepository;

    @Autowired
    private StockMovementRepository stockMovementRepository;

    @Test
    void purchaseInLitersPersistsCanonicalMillilitersAndPreservesCost() {
        Item oil = itemRepository.save(new Item(
                "Liter oil", ItemType.INGREDIENT, UnitType.ML, null, null
        ));

        PurchaseResponse saved = purchaseService.create(requestWith(
                line(oil, "1.5", PurchaseItemRequest.UnitEnum.L, "42.00")
        ));

        assertEquals(0, new BigDecimal("1500").compareTo(saved.getItems().get(0).getQuantity()));
        assertEquals(PurchaseItemResponse.UnitEnum.ML, saved.getItems().get(0).getUnit());
        assertEquals(0, new BigDecimal("1500").compareTo(
                stockRepository.findByItemId(oil.getId()).orElseThrow().getQuantity()));
        assertEquals(0, new BigDecimal("42").compareTo(saved.getTotalAmount()));
        assertTrue(stockMovementRepository.findAll().stream()
                .anyMatch(m -> m.getItem().getId().equals(oil.getId())
                        && m.getType() == StockMovementType.PURCHASE_ENTRY
                        && m.getQuantity().compareTo(new BigDecimal("1500")) == 0));
    }

    @Test
    void purchaseWithIncompatibleUnitIsRefusedAndPersistsNothing() {
        Item oil = itemRepository.save(new Item(
                "Incompatible oil", ItemType.INGREDIENT, UnitType.ML, null, null
        ));
        long purchasesBefore = purchaseRepository.count();

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () ->
                purchaseService.create(requestWith(
                        line(oil, "1", PurchaseItemRequest.UnitEnum.KG, "10.00")
                )));

        assertTrue(error.getMessage().contains("ML or L"));
        assertEquals(purchasesBefore, purchaseRepository.count());
        assertTrue(stockRepository.findByItemId(oil.getId()).isEmpty());
    }

    @Test
    void mixedPurchaseConvertsOnlyTheForeignUnitLineAndTotalsCorrectly() {
        Item sugar = itemRepository.save(new Item(
                "Mixed sugar", ItemType.INGREDIENT, UnitType.G, null, null
        ));
        Item oil = itemRepository.save(new Item(
                "Mixed oil", ItemType.INGREDIENT, UnitType.ML, null, null
        ));

        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE);
        request.setPurchaseDate(LocalDate.of(2026, 10, 21));
        request.setSupplier("Unit conversion supplier");
        request.setItems(List.of(
                line(sugar, "2", PurchaseItemRequest.UnitEnum.KG, "20.00"),
                line(oil, "500", PurchaseItemRequest.UnitEnum.ML, "10.00")
        ));

        PurchaseResponse saved = purchaseService.create(request);

        assertEquals(0, new BigDecimal("2000").compareTo(saved.getItems().get(0).getQuantity()));
        assertEquals(0, new BigDecimal("500").compareTo(saved.getItems().get(1).getQuantity()));
        assertEquals(0, new BigDecimal("2000").compareTo(
                stockRepository.findByItemId(sugar.getId()).orElseThrow().getQuantity()));
        assertEquals(0, new BigDecimal("500").compareTo(
                stockRepository.findByItemId(oil.getId()).orElseThrow().getQuantity()));
        assertEquals(0, new BigDecimal("30").compareTo(saved.getTotalAmount()));
    }

    @Test
    void purchaseInSameUnitPassesThroughUnchanged() {
        Item flour = itemRepository.save(new Item(
                "Same unit flour", ItemType.INGREDIENT, UnitType.G, null, null
        ));

        PurchaseResponse saved = purchaseService.create(requestWith(
                line(flour, "750", PurchaseItemRequest.UnitEnum.G, "15.00")
        ));

        assertEquals(0, new BigDecimal("750").compareTo(saved.getItems().get(0).getQuantity()));
        assertEquals(0, new BigDecimal("750").compareTo(
                stockRepository.findByItemId(flour.getId()).orElseThrow().getQuantity()));
        assertEquals(0, new BigDecimal("15").compareTo(saved.getTotalAmount()));
    }

    private PurchaseCreateRequest requestWith(PurchaseItemRequest... lines) {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE);
        request.setPurchaseDate(LocalDate.of(2026, 10, 21));
        request.setSupplier("Unit conversion supplier");
        request.setItems(List.of(lines));
        return request;
    }

    private PurchaseItemRequest line(Item item, String quantity, PurchaseItemRequest.UnitEnum unit, String totalValue) {
        PurchaseItemRequest line = new PurchaseItemRequest();
        line.setItemId(item.getId());
        line.setQuantity(new BigDecimal(quantity));
        line.setUnit(unit);
        line.setTotalValue(new BigDecimal(totalValue));
        return line;
    }
}
