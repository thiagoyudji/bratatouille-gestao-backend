package br.com.bratatouille.management.companyAccount.service;

import br.com.bratatouille.management.auth.entity.AuthUser;
import br.com.bratatouille.management.auth.entity.UserRole;
import br.com.bratatouille.management.auth.repository.AuthUserRepository;
import br.com.bratatouille.management.companyAccount.repository.CompanyAccountMovementRepository;
import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovement;
import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovementOrigin;
import br.com.bratatouille.management.generated.model.OperationalCostCreateRequest;
import br.com.bratatouille.management.generated.model.OperationalCostSplitRequest;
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
import br.com.bratatouille.management.operationalCost.service.OperationalCostService;
import br.com.bratatouille.management.partner.entity.Partner;
import br.com.bratatouille.management.partner.entity.PartnerRole;
import br.com.bratatouille.management.partner.repository.PartnerRepository;
import br.com.bratatouille.management.purchase.service.PurchaseService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Conta da Empresa hooks: the movements are posted by the owning module in
 * the same transaction as the event. A company purchase is cash out at once;
 * a partner purchase only touches the account when the company reimburses
 * the partner; a split conversion never touches it (a split is between
 * partners); a partner-paid operational cost never touches it.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class CompanyAccountHooksIT {

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private OperationalCostService operationalCostService;

    @Autowired
    private CompanyAccountMovementRepository movementRepository;

    @Autowired
    private PartnerRepository partnerRepository;

    @Autowired
    private AuthUserRepository authUserRepository;

    @Autowired
    private ItemRepository itemRepository;

    private Partner eligiblePartner(String name, String username) {
        return eligiblePartner(name, username, "25.00");
    }

    private Partner eligiblePartner(String name, String username, String defaultPercentage) {
        AuthUser admin = authUserRepository.save(new AuthUser(username, "hash", UserRole.ADMIN));
        Partner partner = new Partner(
                name, true, new BigDecimal(defaultPercentage),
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
        request.setSupplier("Hooks supplier");
        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(new BigDecimal("1000"));
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(new BigDecimal(totalValue));
        request.setItems(List.of(purchaseItem));
        return request;
    }

    private List<CompanyAccountMovement> movements() {
        return movementRepository.findStatement(null, null);
    }

    @Test
    void companyPurchaseDebitsTheAccountOnThePurchaseDate() {
        Item item = ingredient("Hooks flour company");

        PurchaseResponse purchase = purchaseService.create(
                purchaseRequest(null, item, "100.00", LocalDate.of(2026, 12, 9)));

        List<CompanyAccountMovement> movements = movements();
        assertEquals(1, movements.size());
        CompanyAccountMovement movement = movements.get(0);
        assertEquals(CompanyAccountMovementOrigin.COMPANY_PURCHASE, movement.getOrigin());
        assertEquals(LocalDate.of(2026, 12, 9), movement.getMovementDate());
        assertEquals(0, movement.getAmount().compareTo(new BigDecimal("100.00")));
        assertEquals(0, movement.getBalanceAfter().compareTo(new BigDecimal("-100.00")));
        assertEquals(purchase.getId(), movement.getReferenceId());
        assertEquals("PURCHASE", movement.getReferenceType());
    }

    @Test
    void partnerPurchaseOnlyTouchesTheAccountWhenReimbursed() {
        Partner payer = eligiblePartner("Hooks Payer", "hooks-payer");
        Item item = ingredient("Hooks flour partner");

        PurchaseResponse purchase = purchaseService.create(
                purchaseRequest(payer, item, "100.00", LocalDate.of(2026, 12, 10)));
        assertTrue(movements().isEmpty());

        PurchaseReimbursementRequest first = new PurchaseReimbursementRequest();
        first.setReimbursementDate(LocalDate.of(2026, 12, 12));
        first.setAmount(new BigDecimal("40.00"));
        purchaseService.registerReimbursement(purchase.getId(), first);

        List<CompanyAccountMovement> afterFirst = movements();
        assertEquals(1, afterFirst.size());
        assertEquals(CompanyAccountMovementOrigin.PARTNER_REIMBURSEMENT, afterFirst.get(0).getOrigin());
        assertEquals(LocalDate.of(2026, 12, 12), afterFirst.get(0).getMovementDate());
        assertEquals(0, afterFirst.get(0).getAmount().compareTo(new BigDecimal("40.00")));
        assertEquals(0, afterFirst.get(0).getBalanceAfter().compareTo(new BigDecimal("-40.00")));

        PurchaseReimbursementRequest second = new PurchaseReimbursementRequest();
        second.setReimbursementDate(LocalDate.of(2026, 12, 13));
        second.setAmount(new BigDecimal("60.00"));
        purchaseService.registerReimbursement(purchase.getId(), second);

        List<CompanyAccountMovement> afterSecond = movements();
        assertEquals(2, afterSecond.size());
        assertEquals(0, afterSecond.get(0).getBalanceAfter().compareTo(new BigDecimal("-100.00")));
    }

    @Test
    void splitConversionPostsNoMovement() {
        Partner payer = eligiblePartner("Hooks Split Payer", "hooks-split-payer", "50.00");
        Partner other = eligiblePartner("Hooks Split Other", "hooks-split-other", "50.00");
        Item item = ingredient("Hooks flour split");

        PurchaseResponse purchase = purchaseService.create(
                purchaseRequest(payer, item, "80.00", LocalDate.of(2026, 12, 10)));

        // Explicit splits: the default-percentage path reads every active
        // partner in the shared test database, which is not hermetic.
        PurchaseSplitRequest splitA = new PurchaseSplitRequest();
        splitA.setPartnerId(payer.getId());
        splitA.setPercentage(new BigDecimal("50.00"));
        PurchaseSplitRequest splitB = new PurchaseSplitRequest();
        splitB.setPartnerId(other.getId());
        splitB.setPercentage(new BigDecimal("50.00"));

        PurchaseConvertRequest convert = new PurchaseConvertRequest();
        convert.setConvertedByPartnerId(payer.getId());
        convert.setSplits(List.of(splitA, splitB));
        purchaseService.convertToSplit(purchase.getId(), convert);

        assertTrue(movements().isEmpty());
    }

    @Test
    void partnerPaidOperationalCostPostsNoMovement() {
        Partner payer = eligiblePartner("Hooks Cost Payer", "hooks-cost-payer");
        Partner other = eligiblePartner("Hooks Cost Other", "hooks-cost-other");

        OperationalCostCreateRequest request = new OperationalCostCreateRequest();
        request.setCostDate(LocalDate.of(2026, 12, 10));
        request.setCategory(OperationalCostCreateRequest.CategoryEnum.FIXED);
        request.setPaidByPartnerId(payer.getId());
        request.setAmount(new BigDecimal("90.00"));
        request.setDescription("Hooks rent");

        OperationalCostSplitRequest splitA = new OperationalCostSplitRequest();
        splitA.setPartnerId(payer.getId());
        splitA.setAmount(new BigDecimal("45.00"));
        OperationalCostSplitRequest splitB = new OperationalCostSplitRequest();
        splitB.setPartnerId(other.getId());
        splitB.setAmount(new BigDecimal("45.00"));
        request.setSplits(List.of(splitA, splitB));

        operationalCostService.create(request);

        assertTrue(movements().isEmpty());
    }
}
