package br.com.bratatouille.management.purchase.service;

import br.com.bratatouille.management.auth.entity.AuthUser;
import br.com.bratatouille.management.auth.entity.UserRole;
import br.com.bratatouille.management.auth.repository.AuthUserRepository;
import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovement;
import br.com.bratatouille.management.companyAccount.repository.CompanyAccountMovementRepository;
import br.com.bratatouille.management.generated.model.PurchaseCreateRequest;
import br.com.bratatouille.management.generated.model.PurchaseDetailsUpdateRequest;
import br.com.bratatouille.management.generated.model.PurchaseItemRequest;
import br.com.bratatouille.management.generated.model.PurchaseItemResponse;
import br.com.bratatouille.management.generated.model.PurchaseResponse;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.partner.entity.Partner;
import br.com.bratatouille.management.partner.entity.PartnerRole;
import br.com.bratatouille.management.partner.repository.PartnerRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Update-details operation (PATCH /api/purchases/{id}/details): corrects
 * only the descriptive fields of a purchase — supplier and note. The real
 * case is purchase #4 (2026-12-18, R$ 77.92, paid by Thiago), whose
 * supplier was recorded as unidentified because the receipt header was
 * illegible, and later confirmed as Assaí. A field absent from the request
 * keeps its value; a field present replaces it. Money, items, payer and
 * date are unreachable by construction (the request schema has no such
 * fields), and no period closing blocks the correction, because it moves
 * no money and changes no aggregate.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class PurchaseUpdateDetailsIT {

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private CompanyAccountMovementRepository movementRepository;

    @Autowired
    private PartnerRepository partnerRepository;

    @Autowired
    private AuthUserRepository authUserRepository;

    @Autowired
    private ItemRepository itemRepository;

    private Partner eligiblePartner(String name, String username) {
        AuthUser admin = authUserRepository.save(new AuthUser(username, "hash", UserRole.ADMIN));
        Partner partner = new Partner(
                name, true, new BigDecimal("25.00"),
                LocalDateTime.of(2026, 8, 1, 10, 0), Set.of(PartnerRole.ADMIN));
        partner.associateAuthUser(admin);
        return partnerRepository.save(partner);
    }

    private Item ingredient(String name) {
        return itemRepository.save(new Item(
                name, ItemType.INGREDIENT, UnitType.G,
                new BigDecimal("1.000"), new BigDecimal("1.000"),
                new BigDecimal("18.50"), new BigDecimal("24.90")));
    }

    private PurchaseCreateRequest purchaseRequest(Partner payer, Item item) {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(payer == null
                ? PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE
                : PurchaseCreateRequest.PayerTypeEnum.PARTNER);
        if (payer != null) {
            request.setPaidByPartnerId(payer.getId());
        }
        request.setPurchaseDate(LocalDate.of(2026, 12, 18));
        request.setSupplier("Compra avulsa (fornecedor nao identificado na nota)");
        request.setNote("NFC-e SP 18/12/2026, cabecalho da nota nao legivel na foto.");
        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(new BigDecimal("1800"));
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(new BigDecimal("77.92"));
        request.setItems(List.of(purchaseItem));
        return request;
    }

    private List<CompanyAccountMovement> movementsOf(Long purchaseId) {
        return movementRepository.findStatement(null, null).stream()
                .filter(m -> purchaseId.equals(m.getReferenceId())
                        && "PURCHASE".equals(m.getReferenceType()))
                .toList();
    }

    @Test
    void supplierOnlyChangePersistsAndReturnsAndNoteIsUntouched() {
        Item item = ingredient("Update details olives");
        PurchaseResponse created = purchaseService.create(purchaseRequest(null, item));

        PurchaseDetailsUpdateRequest update = new PurchaseDetailsUpdateRequest();
        update.setSupplier("Assaí");
        PurchaseResponse updated = purchaseService.updateDetails(created.getId(), update);

        assertEquals("Assaí", updated.getSupplier());
        assertEquals(created.getNote(), updated.getNote());

        PurchaseResponse found = purchaseService.findById(created.getId());
        assertEquals("Assaí", found.getSupplier());
        assertEquals("NFC-e SP 18/12/2026, cabecalho da nota nao legivel na foto.", found.getNote());
    }

    @Test
    void noteOnlyChangePersistsAndSupplierIsUntouched() {
        Item item = ingredient("Update details garlic");
        PurchaseResponse created = purchaseService.create(purchaseRequest(null, item));

        PurchaseDetailsUpdateRequest update = new PurchaseDetailsUpdateRequest();
        update.setNote("Fornecedor confirmado pelo Thiago em 18/12/2026: Assaí.");
        PurchaseResponse updated = purchaseService.updateDetails(created.getId(), update);

        assertEquals("Fornecedor confirmado pelo Thiago em 18/12/2026: Assaí.", updated.getNote());
        assertEquals(created.getSupplier(), updated.getSupplier());

        PurchaseResponse found = purchaseService.findById(created.getId());
        assertEquals("Fornecedor confirmado pelo Thiago em 18/12/2026: Assaí.", found.getNote());
        assertEquals("Compra avulsa (fornecedor nao identificado na nota)", found.getSupplier());
    }

    @Test
    void bothFieldsChangeTogether() {
        Item item = ingredient("Update details capers");
        PurchaseResponse created = purchaseService.create(purchaseRequest(null, item));

        PurchaseDetailsUpdateRequest update = new PurchaseDetailsUpdateRequest();
        update.setSupplier("Assaí");
        update.setNote("Compra nº 4 corrigida: fornecedor Assaí.");
        PurchaseResponse updated = purchaseService.updateDetails(created.getId(), update);

        assertEquals("Assaí", updated.getSupplier());
        assertEquals("Compra nº 4 corrigida: fornecedor Assaí.", updated.getNote());

        PurchaseResponse found = purchaseService.findById(created.getId());
        assertEquals("Assaí", found.getSupplier());
        assertEquals("Compra nº 4 corrigida: fornecedor Assaí.", found.getNote());
    }

    @Test
    void noteCanBeEmptiedWithAnExplicitEmptyString() {
        Item item = ingredient("Update details oil");
        PurchaseResponse created = purchaseService.create(purchaseRequest(null, item));

        PurchaseDetailsUpdateRequest update = new PurchaseDetailsUpdateRequest();
        update.setNote("");
        PurchaseResponse updated = purchaseService.updateDetails(created.getId(), update);

        assertEquals("", updated.getNote());
        assertEquals(created.getSupplier(), updated.getSupplier());

        PurchaseResponse found = purchaseService.findById(created.getId());
        assertEquals("", found.getNote());
    }

    @Test
    void blankSupplierIsRefusedAndNothingPersists() {
        Item item = ingredient("Update details almonds");
        PurchaseResponse created = purchaseService.create(purchaseRequest(null, item));

        // The request also carries a new note: the refusal must be atomic —
        // validation runs before any mutation, so the note must not change
        // either.
        PurchaseDetailsUpdateRequest update = new PurchaseDetailsUpdateRequest();
        update.setSupplier("   ");
        update.setNote("This note must not be persisted");
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> purchaseService.updateDetails(created.getId(), update));
        assertEquals("supplier is required", exception.getMessage());

        PurchaseResponse found = purchaseService.findById(created.getId());
        assertEquals("Compra avulsa (fornecedor nao identificado na nota)", found.getSupplier());
        assertEquals("NFC-e SP 18/12/2026, cabecalho da nota nao legivel na foto.", found.getNote());
    }

    @Test
    void supplierLongerThan255IsRefusedAndNothingPersists() {
        Item item = ingredient("Update details salt");
        PurchaseResponse created = purchaseService.create(purchaseRequest(null, item));

        PurchaseDetailsUpdateRequest update = new PurchaseDetailsUpdateRequest();
        update.setSupplier("x".repeat(256));
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> purchaseService.updateDetails(created.getId(), update));
        assertEquals("supplier must have at most 255 characters", exception.getMessage());

        PurchaseResponse found = purchaseService.findById(created.getId());
        assertEquals("Compra avulsa (fornecedor nao identificado na nota)", found.getSupplier());
    }

    @Test
    void emptyRequestIsRefusedAndNothingPersists() {
        Item item = ingredient("Update details herb");
        PurchaseResponse created = purchaseService.create(purchaseRequest(null, item));

        PurchaseDetailsUpdateRequest update = new PurchaseDetailsUpdateRequest();
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> purchaseService.updateDetails(created.getId(), update));
        assertEquals("at least one of supplier or note must be provided", exception.getMessage());

        PurchaseResponse found = purchaseService.findById(created.getId());
        assertEquals("Compra avulsa (fornecedor nao identificado na nota)", found.getSupplier());
        assertEquals("NFC-e SP 18/12/2026, cabecalho da nota nao legivel na foto.", found.getNote());
    }

    @Test
    void unknownPurchaseIsNotFound() {
        PurchaseDetailsUpdateRequest update = new PurchaseDetailsUpdateRequest();
        update.setSupplier("Assaí");

        NoSuchElementException exception = assertThrows(NoSuchElementException.class,
                () -> purchaseService.updateDetails(999_999L, update));
        assertEquals("Purchase not found", exception.getMessage());
    }

    @Test
    void detailsEditLeavesMoneyPayerItemsAndDateUntouched() {
        Partner thiago = eligiblePartner("Update Details Thiago", "update-details-thiago");
        Item item = ingredient("Update details black olives");
        PurchaseResponse created = purchaseService.create(purchaseRequest(thiago, item));
        int movementsBefore = movementsOf(created.getId()).size();

        PurchaseDetailsUpdateRequest update = new PurchaseDetailsUpdateRequest();
        update.setSupplier("Assaí");
        update.setNote("Fornecedor corrigido: Assaí.");
        PurchaseResponse updated = purchaseService.updateDetails(created.getId(), update);

        assertEquals("Assaí", updated.getSupplier());
        assertEquals("Fornecedor corrigido: Assaí.", updated.getNote());

        // Everything that is not supplier/note reads back exactly as created.
        assertEquals(created.getId(), updated.getId());
        assertEquals(created.getPurchaseDate(), updated.getPurchaseDate());
        assertEquals(created.getPayerType(), updated.getPayerType());
        assertEquals(created.getPaidByPartnerId(), updated.getPaidByPartnerId());
        assertEquals(created.getPaidByPartnerName(), updated.getPaidByPartnerName());
        assertEquals(0, created.getTotalAmount().compareTo(updated.getTotalAmount()));
        assertEquals(created.getReimbursementStatus(), updated.getReimbursementStatus());
        assertEquals(0, created.getReimbursedAmount().compareTo(updated.getReimbursedAmount()));
        assertEquals(0, created.getPendingReimbursementAmount()
                .compareTo(updated.getPendingReimbursementAmount()));
        assertEquals(created.getSplits().size(), updated.getSplits().size());
        assertEquals(created.getReimbursements().size(), updated.getReimbursements().size());

        assertEquals(created.getItems().size(), updated.getItems().size());
        PurchaseItemResponse createdItem = created.getItems().get(0);
        PurchaseItemResponse updatedItem = updated.getItems().get(0);
        assertEquals(createdItem.getId(), updatedItem.getId());
        assertEquals(createdItem.getItemId(), updatedItem.getItemId());
        assertEquals(createdItem.getItemName(), updatedItem.getItemName());
        assertEquals(0, createdItem.getQuantity().compareTo(updatedItem.getQuantity()));
        assertEquals(createdItem.getUnit(), updatedItem.getUnit());
        assertEquals(0, createdItem.getTotalValue().compareTo(updatedItem.getTotalValue()));

        // No company-account movement is born from a descriptive correction.
        assertEquals(movementsBefore, movementsOf(created.getId()).size());

        // And the persisted state (fresh read) carries the same untouched fields.
        PurchaseResponse found = purchaseService.findById(created.getId());
        assertEquals(0, created.getTotalAmount().compareTo(found.getTotalAmount()));
        assertEquals(created.getPurchaseDate(), found.getPurchaseDate());
        assertEquals(thiago.getId(), found.getPaidByPartnerId());
    }
}
