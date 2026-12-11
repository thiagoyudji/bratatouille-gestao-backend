package br.com.bratatouille.management.purchase.service;

import br.com.bratatouille.management.auth.entity.AuthUser;
import br.com.bratatouille.management.auth.entity.UserRole;
import br.com.bratatouille.management.auth.repository.AuthUserRepository;
import br.com.bratatouille.management.financial.service.FinancialService;
import br.com.bratatouille.management.generated.model.PendingReimbursementResponse;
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
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PR-B rule 4 (package section 9, tests 16-19): a partner purchase is born
 * as a pending reimbursement and leaves that state only by full repayment
 * or by conversion into a split. Splits are never accepted at creation,
 * and a company purchase never carries splits.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class PurchaseReimbursementIT {

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private FinancialService financialService;

    @Autowired
    private PartnerRepository partnerRepository;

    @Autowired
    private AuthUserRepository authUserRepository;

    @Autowired
    private ItemRepository itemRepository;

    private Partner eligiblePartner(String name, String username, String defaultPercentage) {
        AuthUser admin = authUserRepository.save(new AuthUser(username, "hash", UserRole.ADMIN));
        Partner partner = new Partner(
                name, true, new BigDecimal(defaultPercentage),
                LocalDateTime.of(2026, 8, 1, 10, 0), Set.of(PartnerRole.ADMIN));
        partner.associateAuthUser(admin);
        return partnerRepository.save(partner);
    }

    private Item flour(String name) {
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
        request.setSupplier("Reimbursement supplier");
        PurchaseItemRequest purchaseItem = new PurchaseItemRequest();
        purchaseItem.setItemId(item.getId());
        purchaseItem.setQuantity(new BigDecimal("1000"));
        purchaseItem.setUnit(PurchaseItemRequest.UnitEnum.G);
        purchaseItem.setTotalValue(new BigDecimal(totalValue));
        request.setItems(List.of(purchaseItem));
        return request;
    }

    private PurchaseSplitRequest split(Partner partner, String percentage) {
        PurchaseSplitRequest split = new PurchaseSplitRequest();
        split.setPartnerId(partner.getId());
        split.setPercentage(new BigDecimal(percentage));
        return split;
    }

    // Test 16 (9.16): a company purchase with splits is rejected.
    @Test
    void companyPurchaseWithSplitsIsRejected() {
        Partner partner = eligiblePartner("Company Split Partner", "prb-company-split", "25.00");
        Item item = flour("Company Split Flour");
        PurchaseCreateRequest request = purchaseRequest(null, item, "300.00", LocalDate.of(2026, 9, 6));
        request.setSplits(List.of(split(partner, "100.00")));

        assertThrows(IllegalArgumentException.class, () -> purchaseService.create(request));
    }

    // Test 16, partner side: a partner purchase with splits at creation is
    // rejected too — it must be born pending.
    @Test
    void partnerPurchaseWithSplitsAtCreationIsRejected() {
        Partner partner = eligiblePartner("Born Pending Partner", "prb-born-pending-split", "25.00");
        Item item = flour("Born Pending Flour");
        PurchaseCreateRequest request = purchaseRequest(partner, item, "300.00", LocalDate.of(2026, 9, 6));
        request.setSplits(List.of(split(partner, "100.00")));

        assertThrows(IllegalArgumentException.class, () -> purchaseService.create(request));
    }

    // Test 17 (9.17): a partner purchase is born pending, with no splits and
    // no partner balance movement.
    @Test
    void partnerPurchaseIsBornPendingWithoutSplitsOrBalances() {
        Partner partner = eligiblePartner("Pending Buyer", "prb-pending-buyer", "25.00");
        Item item = flour("Pending Flour");
        PurchaseResponse response = purchaseService.create(
                purchaseRequest(partner, item, "700.00", LocalDate.of(2026, 9, 5)));

        assertEquals(PurchaseResponse.ReimbursementStatusEnum.PENDING, response.getReimbursementStatus());
        assertEquals(0, response.getSplits().size());
        assertEquals(0, new BigDecimal("700.00").compareTo(response.getPendingReimbursementAmount()));
        assertEquals(0, new BigDecimal("0.00").compareTo(response.getReimbursedAmount()));

        List<PendingReimbursementResponse> pending = purchaseService.findPendingReimbursements();
        assertTrue(pending.stream().anyMatch(p -> p.getPurchaseId().equals(response.getId())
                && p.getPendingAmount().compareTo(new BigDecimal("700.00")) == 0));

        var balances = financialService.getBalancesByPeriod(
                LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30));
        assertTrue(balances.stream().allMatch(b -> b.getBalance().compareTo(BigDecimal.ZERO) == 0));
    }

    // Test 18 (9.18): partial repayment reduces the pending amount; the
    // final repayment closes it and removes it from the pending list.
    @Test
    void partialRepaymentReducesPendingAndFullRepaymentClosesIt() {
        Partner payer = eligiblePartner("Repaid Buyer", "prb-repaid-buyer", "25.00");
        Partner repayer = eligiblePartner("Repayer", "prb-repayer", "25.00");
        Item item = flour("Repayment Flour");
        PurchaseResponse purchase = purchaseService.create(
                purchaseRequest(payer, item, "700.00", LocalDate.of(2026, 9, 5)));

        PurchaseReimbursementRequest first = new PurchaseReimbursementRequest();
        first.setAmount(new BigDecimal("200.00"));
        first.setReimbursementDate(LocalDate.of(2026, 9, 10));
        PurchaseResponse afterFirst = purchaseService.registerReimbursement(purchase.getId(), first);

        assertEquals(PurchaseResponse.ReimbursementStatusEnum.PENDING, afterFirst.getReimbursementStatus());
        assertEquals(0, new BigDecimal("200.00").compareTo(afterFirst.getReimbursedAmount()));
        assertEquals(0, new BigDecimal("500.00").compareTo(afterFirst.getPendingReimbursementAmount()));
        assertEquals(1, afterFirst.getReimbursements().size());

        // Paying past the pending amount is not allowed.
        PurchaseReimbursementRequest excess = new PurchaseReimbursementRequest();
        excess.setAmount(new BigDecimal("600.00"));
        excess.setReimbursementDate(LocalDate.of(2026, 9, 11));
        assertThrows(IllegalArgumentException.class,
                () -> purchaseService.registerReimbursement(purchase.getId(), excess));

        PurchaseReimbursementRequest second = new PurchaseReimbursementRequest();
        second.setAmount(new BigDecimal("500.00"));
        second.setReimbursementDate(LocalDate.of(2026, 9, 12));
        PurchaseResponse afterSecond = purchaseService.registerReimbursement(purchase.getId(), second);

        assertEquals(PurchaseResponse.ReimbursementStatusEnum.REIMBURSED, afterSecond.getReimbursementStatus());
        assertEquals(0, BigDecimal.ZERO.compareTo(afterSecond.getPendingReimbursementAmount()));
        assertTrue(purchaseService.findPendingReimbursements().stream()
                .noneMatch(p -> p.getPurchaseId().equals(purchase.getId())));

        // Once reimbursed, the purchase is closed for new repayments.
        PurchaseReimbursementRequest extra = new PurchaseReimbursementRequest();
        extra.setAmount(new BigDecimal("1.00"));
        extra.setReimbursementDate(LocalDate.of(2026, 9, 13));
        assertThrows(IllegalStateException.class,
                () -> purchaseService.registerReimbursement(purchase.getId(), extra));
    }

    // Test 19 (9.19): conversion creates the splits, credits the payer for
    // the others' shares and removes the purchase from the pending list.
    @Test
    void conversionCreatesSplitsCreditsPayerAndClearsPending() {
        Partner a = eligiblePartner("Converter A", "prb-converter-a", "25.00");
        Partner b = eligiblePartner("Converter B", "prb-converter-b", "25.00");
        Partner c = eligiblePartner("Converter C", "prb-converter-c", "25.00");
        Partner d = eligiblePartner("Converter D", "prb-converter-d", "25.00");
        Item item = flour("Conversion Flour");
        PurchaseResponse purchase = purchaseService.create(
                purchaseRequest(a, item, "1000.00", LocalDate.of(2026, 9, 5)));

        PurchaseConvertRequest convert = new PurchaseConvertRequest();
        convert.setConvertedByPartnerId(a.getId());
        // Informed percentages (spec 9.19: default or informed). The shared
        // test database carries partners committed by other test classes, so
        // the default-percentage path cannot be asserted deterministically
        // here; it is covered by PurchaseSplitCalculatorPrbTest.
        convert.setSplits(List.of(split(a, "25.00"), split(b, "25.00"),
                split(c, "25.00"), split(d, "25.00")));
        PurchaseResponse converted = purchaseService.convertToSplit(purchase.getId(), convert);

        assertEquals(PurchaseResponse.ReimbursementStatusEnum.CONVERTED_TO_SPLIT,
                converted.getReimbursementStatus());
        assertEquals(4, converted.getSplits().size());
        assertTrue(converted.getSplits().stream()
                .allMatch(s -> s.getOwedAmount().compareTo(new BigDecimal("250.00")) == 0));
        assertTrue(purchaseService.findPendingReimbursements().stream()
                .noneMatch(p -> p.getPurchaseId().equals(purchase.getId())));

        var balances = financialService.getBalancesByPeriod(
                LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30));
        var balanceA = balances.stream().filter(x -> x.getPartnerId().equals(a.getId())).findFirst().orElseThrow();
        var balanceB = balances.stream().filter(x -> x.getPartnerId().equals(b.getId())).findFirst().orElseThrow();
        assertEquals(0, new BigDecimal("750.00").compareTo(balanceA.getBalance()));
        assertEquals(0, new BigDecimal("-250.00").compareTo(balanceB.getBalance()));

        // Conversion is irreversible, and a purchase with partial
        // reimbursements cannot be converted.
        assertThrows(IllegalStateException.class,
                () -> purchaseService.convertToSplit(purchase.getId(), convert));

        PurchaseResponse second = purchaseService.create(
                purchaseRequest(a, item, "400.00", LocalDate.of(2026, 9, 6)));
        PurchaseReimbursementRequest partial = new PurchaseReimbursementRequest();
        partial.setAmount(new BigDecimal("100.00"));
        partial.setReimbursementDate(LocalDate.of(2026, 9, 7));
        purchaseService.registerReimbursement(second.getId(), partial);
        assertThrows(IllegalStateException.class,
                () -> purchaseService.convertToSplit(second.getId(), convert));
    }
}
