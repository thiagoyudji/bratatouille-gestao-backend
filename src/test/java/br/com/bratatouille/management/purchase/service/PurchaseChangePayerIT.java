package br.com.bratatouille.management.purchase.service;

import br.com.bratatouille.management.auth.entity.AuthUser;
import br.com.bratatouille.management.auth.entity.UserRole;
import br.com.bratatouille.management.auth.repository.AuthUserRepository;
import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovement;
import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovementDirection;
import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovementOrigin;
import br.com.bratatouille.management.companyAccount.repository.CompanyAccountMovementRepository;
import br.com.bratatouille.management.generated.model.PurchaseChangePayerRequest;
import br.com.bratatouille.management.generated.model.PurchaseConvertRequest;
import br.com.bratatouille.management.generated.model.PurchaseCreateRequest;
import br.com.bratatouille.management.generated.model.PurchaseItemRequest;
import br.com.bratatouille.management.generated.model.PurchaseReimbursementRequest;
import br.com.bratatouille.management.generated.model.PurchaseResponse;
import br.com.bratatouille.management.generated.model.PurchaseSplitRequest;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Change-payer operation (PATCH /api/purchases/{id}/payer): corrects a
 * purchase registered with the wrong payer — the real case is purchase #1
 * (Mercantil), recorded as company-paid but actually paid by Thiago
 * personally. The correction is refused once money moved (reimbursements or
 * splits), and crossing the company boundary compensates the company
 * account in the same transaction: taking over debits it, handing over
 * reverses the original debit when that debit exists in the ledger.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class PurchaseChangePayerIT {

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

    private PurchaseCreateRequest purchaseRequest(Partner payer, Item item, String totalValue, LocalDate date) {
        PurchaseCreateRequest request = new PurchaseCreateRequest();
        request.setPayerType(payer == null
                ? PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE
                : PurchaseCreateRequest.PayerTypeEnum.PARTNER);
        if (payer != null) {
            request.setPaidByPartnerId(payer.getId());
        }
        request.setPurchaseDate(date);
        request.setSupplier("Change payer supplier");
        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(new BigDecimal("1000"));
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(new BigDecimal(totalValue));
        request.setItems(List.of(purchaseItem));
        return request;
    }

    private PurchaseChangePayerRequest changeToPartner(Partner partner) {
        PurchaseChangePayerRequest request = new PurchaseChangePayerRequest();
        request.setPayerType(PurchaseChangePayerRequest.PayerTypeEnum.PARTNER);
        if (partner != null) {
            request.setPaidByPartnerId(partner.getId());
        }
        return request;
    }

    private PurchaseChangePayerRequest changeToCompany() {
        PurchaseChangePayerRequest request = new PurchaseChangePayerRequest();
        request.setPayerType(PurchaseChangePayerRequest.PayerTypeEnum.BRATATOUILLE);
        return request;
    }

    private List<CompanyAccountMovement> movementsOf(Long purchaseId) {
        return movementRepository.findStatement(null, null).stream()
                .filter(m -> purchaseId.equals(m.getReferenceId())
                        && "PURCHASE".equals(m.getReferenceType()))
                .toList();
    }

    private BigDecimal accountBalance() {
        return movementRepository.findStatement(null, null).stream()
                .map(CompanyAccountMovement::signedAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Test
    void companyToPartnerPostsReversalAndReadsBackWithNewPayer() {
        Partner thiago = eligiblePartner("Change Payer Thiago", "change-payer-thiago");
        Item item = ingredient("Change payer olives");
        BigDecimal balanceBefore = accountBalance();

        PurchaseResponse created = purchaseService.create(
                purchaseRequest(null, item, "977.54", LocalDate.of(2026, 12, 12)));
        assertEquals(1, movementsOf(created.getId()).size());
        assertEquals(0, accountBalance().compareTo(balanceBefore.subtract(new BigDecimal("977.54"))));

        PurchaseResponse changed = purchaseService.changePayer(created.getId(), changeToPartner(thiago));

        assertEquals(PurchaseResponse.PayerTypeEnum.PARTNER, changed.getPayerType());
        assertEquals(thiago.getId(), changed.getPaidByPartnerId());
        // The company now owes the partner: the purchase is born again as a
        // pending reimbursement of the full amount.
        assertEquals(PurchaseResponse.ReimbursementStatusEnum.PENDING, changed.getReimbursementStatus());
        assertEquals(0, changed.getPendingReimbursementAmount().compareTo(new BigDecimal("977.54")));

        List<CompanyAccountMovement> movements = movementsOf(created.getId());
        assertEquals(2, movements.size());
        CompanyAccountMovement reversal = movements.stream()
                .filter(m -> m.getDirection() == CompanyAccountMovementDirection.ENTRY)
                .findFirst().orElseThrow();
        assertEquals(CompanyAccountMovementOrigin.COMPANY_PURCHASE, reversal.getOrigin());
        assertEquals(LocalDate.of(2026, 12, 12), reversal.getMovementDate());
        assertEquals(0, reversal.getAmount().compareTo(new BigDecimal("977.54")));
        // The reversal brings the account back to where it was.
        assertEquals(0, accountBalance().compareTo(balanceBefore));

        PurchaseResponse found = purchaseService.findById(created.getId());
        assertEquals(PurchaseResponse.PayerTypeEnum.PARTNER, found.getPayerType());
        assertEquals(thiago.getId(), found.getPaidByPartnerId());
    }

    @Test
    void partnerToCompanyPostsTheExitOnThePurchaseDate() {
        Partner payer = eligiblePartner("Change Payer Partner", "change-payer-partner");
        Item item = ingredient("Change payer pots");
        BigDecimal balanceBefore = accountBalance();

        PurchaseResponse created = purchaseService.create(
                purchaseRequest(payer, item, "250.00", LocalDate.of(2026, 12, 10)));
        assertTrue(movementsOf(created.getId()).isEmpty());

        PurchaseResponse changed = purchaseService.changePayer(created.getId(), changeToCompany());

        assertEquals(PurchaseResponse.PayerTypeEnum.BRATATOUILLE, changed.getPayerType());
        assertNull(changed.getPaidByPartnerId());
        assertNull(changed.getReimbursementStatus());

        List<CompanyAccountMovement> movements = movementsOf(created.getId());
        assertEquals(1, movements.size());
        CompanyAccountMovement exit = movements.get(0);
        assertEquals(CompanyAccountMovementDirection.EXIT, exit.getDirection());
        assertEquals(CompanyAccountMovementOrigin.COMPANY_PURCHASE, exit.getOrigin());
        assertEquals(LocalDate.of(2026, 12, 10), exit.getMovementDate());
        assertEquals(0, exit.getAmount().compareTo(new BigDecimal("250.00")));
        assertEquals(0, accountBalance().compareTo(balanceBefore.subtract(new BigDecimal("250.00"))));
    }

    @Test
    void changeIsRefusedWhenAReimbursementExists() {
        Partner payer = eligiblePartner("Change Payer Reimbursed", "change-payer-reimbursed");
        Item item = ingredient("Change payer capers");

        PurchaseResponse created = purchaseService.create(
                purchaseRequest(payer, item, "100.00", LocalDate.of(2026, 12, 10)));

        PurchaseReimbursementRequest reimbursement = new PurchaseReimbursementRequest();
        reimbursement.setReimbursementDate(LocalDate.of(2026, 12, 11));
        reimbursement.setAmount(new BigDecimal("40.00"));
        purchaseService.registerReimbursement(created.getId(), reimbursement);
        BigDecimal balanceBefore = accountBalance();

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> purchaseService.changePayer(created.getId(), changeToCompany()));
        assertEquals("purchase payer cannot be changed after reimbursements have been registered",
                exception.getMessage());

        PurchaseResponse found = purchaseService.findById(created.getId());
        assertEquals(PurchaseResponse.PayerTypeEnum.PARTNER, found.getPayerType());
        assertEquals(payer.getId(), found.getPaidByPartnerId());
        assertEquals(0, accountBalance().compareTo(balanceBefore));
    }

    @Test
    void changeIsRefusedWhenThePurchaseWasSplit() {
        Partner payer = eligiblePartner("Change Payer Split A", "change-payer-split-a");
        Partner other = eligiblePartner("Change Payer Split B", "change-payer-split-b");
        Item item = ingredient("Change payer oil");

        PurchaseResponse created = purchaseService.create(
                purchaseRequest(payer, item, "80.00", LocalDate.of(2026, 12, 10)));

        PurchaseSplitRequest splitA = new PurchaseSplitRequest();
        splitA.setPartnerId(payer.getId());
        splitA.setPercentage(new BigDecimal("50.00"));
        PurchaseSplitRequest splitB = new PurchaseSplitRequest();
        splitB.setPartnerId(other.getId());
        splitB.setPercentage(new BigDecimal("50.00"));
        PurchaseConvertRequest convert = new PurchaseConvertRequest();
        convert.setConvertedByPartnerId(payer.getId());
        convert.setSplits(List.of(splitA, splitB));
        purchaseService.convertToSplit(created.getId(), convert);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> purchaseService.changePayer(created.getId(), changeToCompany()));
        assertEquals("purchase payer cannot be changed after the purchase has been split between partners",
                exception.getMessage());

        PurchaseResponse found = purchaseService.findById(created.getId());
        assertEquals(PurchaseResponse.PayerTypeEnum.PARTNER, found.getPayerType());
        assertEquals(payer.getId(), found.getPaidByPartnerId());
        assertTrue(movementsOf(created.getId()).isEmpty());
    }

    @Test
    void changeToPartnerWithoutPartnerIdIsRefused() {
        Item item = ingredient("Change payer garlic");

        PurchaseResponse created = purchaseService.create(
                purchaseRequest(null, item, "60.00", LocalDate.of(2026, 12, 9)));

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> purchaseService.changePayer(created.getId(), changeToPartner(null)));
        assertEquals("paidByPartnerId is required when payerType is PARTNER", exception.getMessage());

        PurchaseResponse found = purchaseService.findById(created.getId());
        assertEquals(PurchaseResponse.PayerTypeEnum.BRATATOUILLE, found.getPayerType());
        // Only the original debit exists; no reversal was posted.
        assertEquals(1, movementsOf(created.getId()).size());
    }

    @Test
    void changeToPartnerWithIneligiblePartnerIsRefused() {
        // A partner with no linked ADMIN dashboard user cannot be a payer
        // (the same eligibility rule as purchase creation).
        Partner ineligible = partnerRepository.save(new Partner(
                "Change Payer Ineligible", true, new BigDecimal("25.00"),
                LocalDateTime.of(2026, 8, 1, 10, 0), Set.of(PartnerRole.ADMIN)));
        Item item = ingredient("Change payer almonds");

        PurchaseResponse created = purchaseService.create(
                purchaseRequest(null, item, "45.00", LocalDate.of(2026, 12, 9)));

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> purchaseService.changePayer(created.getId(), changeToPartner(ineligible)));
        assertEquals("partner must be associated with an active ADMIN dashboard user",
                exception.getMessage());

        PurchaseResponse found = purchaseService.findById(created.getId());
        assertEquals(PurchaseResponse.PayerTypeEnum.BRATATOUILLE, found.getPayerType());
        assertEquals(1, movementsOf(created.getId()).size());
    }

    @Test
    void changeToPartnerWithUnknownPartnerIsRefused() {
        Item item = ingredient("Change payer salt");

        PurchaseResponse created = purchaseService.create(
                purchaseRequest(null, item, "30.00", LocalDate.of(2026, 12, 9)));

        PurchaseChangePayerRequest request = changeToPartner(null);
        request.setPaidByPartnerId(999_999L);
        NoSuchElementException exception = assertThrows(NoSuchElementException.class,
                () -> purchaseService.changePayer(created.getId(), request));
        assertEquals("Partner not found", exception.getMessage());
    }

    @Test
    void companyToPartnerWithoutLedgerDebitPostsNoReversal() {
        // A purchase that predates the company account ledger: it is
        // company-paid but its debit was never posted. The payer change
        // still applies; there is simply nothing to reverse.
        Partner partner = eligiblePartner("Change Payer Legacy", "change-payer-legacy");
        Item item = ingredient("Change payer legacy herb");

        PurchaseResponse created = purchaseService.create(
                purchaseRequest(null, item, "75.00", LocalDate.of(2026, 12, 9)));
        movementsOf(created.getId()).forEach(movementRepository::delete);
        assertTrue(movementsOf(created.getId()).isEmpty());
        BigDecimal balanceBefore = accountBalance();

        PurchaseResponse changed = purchaseService.changePayer(created.getId(), changeToPartner(partner));

        assertEquals(PurchaseResponse.PayerTypeEnum.PARTNER, changed.getPayerType());
        assertEquals(partner.getId(), changed.getPaidByPartnerId());
        assertTrue(movementsOf(created.getId()).isEmpty());
        assertEquals(0, accountBalance().compareTo(balanceBefore));
    }
}
