package br.com.bratatouille.management.purchase.service;

import br.com.bratatouille.management.common.util.MoneyUtils;
import br.com.bratatouille.management.companyAccount.service.CompanyAccountService;
import br.com.bratatouille.management.generated.model.PurchaseCreateRequest;
import br.com.bratatouille.management.generated.model.PurchaseItemRequest;
import br.com.bratatouille.management.generated.model.PurchaseNewItemRequest;
import br.com.bratatouille.management.generated.model.PurchaseResponse;
import br.com.bratatouille.management.generated.model.PurchaseSplitRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.domain.QuantityUnitConverter;
import br.com.bratatouille.management.financialClosing.service.FinancialClosingValidationService;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.partner.entity.Partner;
import br.com.bratatouille.management.partner.repository.PartnerRepository;
import br.com.bratatouille.management.purchase.domain.PartnerAmountData;
import br.com.bratatouille.management.purchase.domain.PurchaseItemData;
import br.com.bratatouille.management.purchase.domain.PurchaseSplitCalculator;
import br.com.bratatouille.management.purchase.domain.PurchaseSplitData;
import br.com.bratatouille.management.purchase.entity.Purchase;
import br.com.bratatouille.management.purchase.entity.PurchaseItem;
import br.com.bratatouille.management.purchase.entity.PurchasePayerType;
import br.com.bratatouille.management.purchase.mapper.PurchaseMapper;
import br.com.bratatouille.management.purchase.repository.PurchaseRepository;
import br.com.bratatouille.management.generated.model.PendingReimbursementResponse;
import br.com.bratatouille.management.generated.model.PurchaseChangePayerRequest;
import br.com.bratatouille.management.generated.model.PurchaseConvertRequest;
import br.com.bratatouille.management.generated.model.PurchaseReimbursementRequest;
import br.com.bratatouille.management.purchase.domain.PartnerPercentageData;
import br.com.bratatouille.management.purchase.entity.PurchaseReimbursement;
import br.com.bratatouille.management.stock.service.StockService;
import br.com.bratatouille.management.stockLot.service.StockLotService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.NoSuchElementException;

@Service
public class PurchaseService {

    private final PurchaseRepository purchaseRepository;
    private final PurchaseMapper purchaseMapper;
    private final PartnerRepository partnerRepository;
    private final ItemRepository itemRepository;
    private final StockService stockService;
    private final FinancialClosingValidationService closingValidationService;
    private final StockLotService stockLotService;
    private final CompanyAccountService companyAccountService;

    public PurchaseService(
            PurchaseRepository purchaseRepository,
            PurchaseMapper purchaseMapper,
            PartnerRepository partnerRepository,
            ItemRepository itemRepository,
            StockService stockService,
            FinancialClosingValidationService closingValidationService,
            StockLotService stockLotService,
            CompanyAccountService companyAccountService
    ) {
        this.purchaseRepository = purchaseRepository;
        this.purchaseMapper = purchaseMapper;
        this.partnerRepository = partnerRepository;
        this.itemRepository = itemRepository;
        this.stockService = stockService;
        this.closingValidationService = closingValidationService;
        this.stockLotService = stockLotService;
        this.companyAccountService = companyAccountService;
    }

    @Transactional
    public PurchaseResponse create(PurchaseCreateRequest request) {
        validate(request);

        closingValidationService.validateNotClosed(request.getPurchaseDate());

        Partner payer = resolvePayer(request);

        if (payer != null && !Boolean.TRUE.equals(payer.getActive())) {
            throw new IllegalArgumentException("payer partner must be active");
        }

        List<PurchaseItemData> items = request.getItems()
                .stream()
                .map(this::toItemData)
                .toList();

        BigDecimal totalAmount = calculateTotalAmount(items);

        // PR-B rule 5: splits are never accepted at creation. A purchase paid
        // by Bratatouille never carries splits (explicit error, audit S4);
        // a purchase paid by a partner is born as a pending reimbursement and
        // its splits are only born if it is later converted into a split.
        if (request.getSplits() != null && !request.getSplits().isEmpty()) {
            if (toPayerType(request.getPayerType()) == PurchasePayerType.BRATATOUILLE) {
                throw new IllegalArgumentException(
                        "splits are not allowed for purchases paid by Bratatouille");
            }
            throw new IllegalArgumentException(
                    "splits are not accepted when creating a partner purchase: "
                            + "it starts as a pending reimbursement and splits are "
                            + "only created when it is converted into a split");
        }

        Purchase purchase = Purchase.create(
                request.getPurchaseDate(),
                toPayerType(request.getPayerType()),
                payer,
                request.getSupplier(),
                request.getNote(),
                items,
                List.of()
        );

        Purchase saved = purchaseRepository.save(purchase);

        registerStockEntries(saved);

        // Conta da Empresa: a purchase paid by the company itself is company
        // cash out, in the same transaction. A partner purchase only touches
        // the account later, when the company reimburses the partner.
        if (saved.getPayerType() == PurchasePayerType.BRATATOUILLE) {
            companyAccountService.recordCompanyPurchase(saved);
        }

        return purchaseMapper.toResponse(saved);
    }

    private Partner resolvePayer(PurchaseCreateRequest request) {
        PurchaseCreateRequest.PayerTypeEnum payerType = request.getPayerType();

        if (payerType == PurchaseCreateRequest.PayerTypeEnum.BRATATOUILLE
                || (payerType == null && request.getPaidByPartnerId() == null)) {
            return null;
        }

        if (payerType == PurchaseCreateRequest.PayerTypeEnum.PARTNER
                && request.getPaidByPartnerId() == null) {
            throw new IllegalArgumentException("paidByPartnerId is required when payerType is PARTNER");
        }

        Partner partner = partnerRepository.findById(request.getPaidByPartnerId())
                .orElseThrow(() -> new NoSuchElementException("Partner not found"));

        validateEligiblePartner(partner);
        return partner;
    }

    private PurchasePayerType toPayerType(PurchaseCreateRequest.PayerTypeEnum payerType) {
        return payerType == PurchaseCreateRequest.PayerTypeEnum.PARTNER
                ? PurchasePayerType.PARTNER
                : PurchasePayerType.BRATATOUILLE;
    }

    private void validateEligiblePartner(Partner partner) {
        if (!Boolean.TRUE.equals(partner.getActive())) {
            throw new IllegalArgumentException("payer partner must be active");
        }

        if (partner.getAuthUser() == null
                || partner.getAuthUser().getRole() != br.com.bratatouille.management.auth.entity.UserRole.ADMIN
                || !Boolean.TRUE.equals(partner.getAuthUser().getActive())) {
            throw new IllegalArgumentException("partner must be associated with an active ADMIN dashboard user");
        }
    }

    @Transactional(readOnly = true)
    public List<PurchaseResponse> findAll() {
        return purchaseRepository.findAll()
                .stream()
                .map(purchaseMapper::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public PurchaseResponse findById(Long id) {
        Purchase purchase = purchaseRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Purchase not found"));

        return purchaseMapper.toResponse(purchase);
    }

    /**
     * Registers one payback of a pending partner purchase (partial paybacks
     * are allowed). Paybacks never change any period result: the expense was
     * the purchase itself (PR-B rule 5).
     */
    @Transactional
    public PurchaseResponse registerReimbursement(Long purchaseId, PurchaseReimbursementRequest request) {
        if (request == null || request.getReimbursementDate() == null) {
            throw new IllegalArgumentException("reimbursementDate is required");
        }
        if (request.getAmount() == null || request.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("amount must be greater than zero");
        }

        Purchase purchase = purchaseRepository.findById(purchaseId)
                .orElseThrow(() -> new NoSuchElementException("Purchase not found"));

        PurchaseReimbursement reimbursement = purchase.registerReimbursement(
                request.getReimbursementDate(), request.getAmount());

        Purchase saved = purchaseRepository.save(purchase);

        // Conta da Empresa: the payback is company cash out to the partner,
        // in the same transaction.
        companyAccountService.recordPartnerReimbursement(saved, reimbursement);

        return purchaseMapper.toResponse(saved);
    }

    /**
     * Converts a pending partner purchase into a split between the partners.
     * Without explicit splits, the partners' default percentages are used —
     * this is where PurchaseSplitCalculator.calculateFromDefaultPercentages
     * stops being dead code (PR-B rule 5).
     */
    @Transactional
    public PurchaseResponse convertToSplit(Long purchaseId, PurchaseConvertRequest request) {
        if (request == null || request.getConvertedByPartnerId() == null) {
            throw new IllegalArgumentException("convertedByPartnerId is required");
        }

        Purchase purchase = purchaseRepository.findById(purchaseId)
                .orElseThrow(() -> new NoSuchElementException("Purchase not found"));

        closingValidationService.validateNotClosed(purchase.getPurchaseDate());

        Partner convertedBy = partnerRepository.findById(request.getConvertedByPartnerId())
                .orElseThrow(() -> new NoSuchElementException("Partner not found"));
        validateEligiblePartner(convertedBy);

        List<PurchaseSplitData> splits = resolveConversionSplits(request, purchase.getTotalAmount());

        purchase.convertToSplit(splits, convertedBy, java.time.LocalDateTime.now());

        return purchaseMapper.toResponse(purchaseRepository.save(purchase));
    }

    /**
     * Corrects who paid a purchase that was registered with the wrong payer
     * (the real case: purchase #1, recorded as company-paid, was actually
     * paid by Thiago personally). The domain refuses the change once
     * reimbursements or splits exist — after money moved, the payer is part
     * of the settlement history. When the change crosses the company
     * boundary, the company account is compensated in the same transaction
     * (CompanyAccountService.recordPurchasePayerChange).
     */
    @Transactional
    public PurchaseResponse changePayer(Long purchaseId, PurchaseChangePayerRequest request) {
        if (request == null || request.getPayerType() == null) {
            throw new IllegalArgumentException("payerType is required");
        }

        Purchase purchase = purchaseRepository.findById(purchaseId)
                .orElseThrow(() -> new NoSuchElementException("Purchase not found"));

        closingValidationService.validateNotClosed(purchase.getPurchaseDate());

        PurchasePayerType newPayerType = request.getPayerType()
                == PurchaseChangePayerRequest.PayerTypeEnum.PARTNER
                ? PurchasePayerType.PARTNER
                : PurchasePayerType.BRATATOUILLE;

        Partner newPayer = null;
        if (newPayerType == PurchasePayerType.PARTNER) {
            if (request.getPaidByPartnerId() == null) {
                throw new IllegalArgumentException(
                        "paidByPartnerId is required when payerType is PARTNER");
            }
            newPayer = partnerRepository.findById(request.getPaidByPartnerId())
                    .orElseThrow(() -> new NoSuchElementException("Partner not found"));
            validateEligiblePartner(newPayer);
        }

        PurchasePayerType previousPayerType = purchase.getPayerType();

        purchase.changePayer(newPayerType, newPayer);

        Purchase saved = purchaseRepository.save(purchase);

        // Conta da Empresa: crossing the company boundary either debits the
        // account (company takes over) or reverses the original debit
        // (partner takes over), in the same transaction.
        companyAccountService.recordPurchasePayerChange(saved, previousPayerType);

        return purchaseMapper.toResponse(saved);
    }

    private List<PurchaseSplitData> resolveConversionSplits(
            PurchaseConvertRequest request,
            BigDecimal totalAmount
    ) {
        if (request.getSplits() == null || request.getSplits().isEmpty()) {
            return PurchaseSplitCalculator.calculateFromDefaultPercentages(
                    totalAmount,
                    partnerRepository.findByActiveTrue()
            );
        }

        boolean hasAmounts = request.getSplits().stream()
                .anyMatch(split -> split.getAmount() != null);
        if (hasAmounts) {
            List<PartnerAmountData> amounts = request.getSplits()
                    .stream()
                    .map(split -> toPartnerAmountData(split, totalAmount))
                    .toList();
            return PurchaseSplitCalculator.calculateFromAmounts(totalAmount, amounts);
        }

        List<PartnerPercentageData> percentages = request.getSplits()
                .stream()
                .map(split -> {
                    Partner partner = partnerRepository.findById(split.getPartnerId())
                            .orElseThrow(() -> new NoSuchElementException("Partner not found"));
                    validateEligiblePartner(partner);
                    return new PartnerPercentageData(partner, split.getPercentage());
                })
                .toList();
        return PurchaseSplitCalculator.calculateFromCustomPercentages(totalAmount, percentages);
    }

    /** Purchases the company still has to pay back to partners, oldest first. */
    @Transactional(readOnly = true)
    public List<PendingReimbursementResponse> findPendingReimbursements() {
        return purchaseRepository.findAll()
                .stream()
                .filter(Purchase::isPendingReimbursement)
                .sorted(java.util.Comparator.comparing(Purchase::getPurchaseDate)
                        .thenComparing(Purchase::getId))
                .map(purchaseMapper::toPendingReimbursementResponse)
                .toList();
    }

    private PartnerAmountData toPartnerAmountData(PurchaseSplitRequest request, BigDecimal totalAmount) {
        Partner partner = partnerRepository.findById(request.getPartnerId())
                .orElseThrow(() -> new NoSuchElementException("Partner not found"));
        validateEligiblePartner(partner);
        BigDecimal amount = request.getAmount();
        if (amount == null && request.getPercentage() != null) {
            amount = totalAmount.multiply(request.getPercentage())
                    .divide(new BigDecimal("100"), 6, java.math.RoundingMode.HALF_UP);
        }
        return new PartnerAmountData(partner, amount);
    }

    private PurchaseItemData toItemData(PurchaseItemRequest request) {
        Item item;
        if (request.getItemId() != null) {
            item = itemRepository.findById(request.getItemId())
                    .orElseThrow(() -> new NoSuchElementException("Item not found"));
        } else if (request.getNewItem() != null) {
            PurchaseNewItemRequest newItem = request.getNewItem();
            if (itemRepository.existsByNameIgnoreCase(newItem.getName())) {
                throw new IllegalArgumentException("item name already exists");
            }
            // Same decided rule as ItemService.create (Thiago, 2026-12-09):
            // an item born through a purchase must be born with its prices —
            // a price-less item silently behaves as R$ 0 and breaks
            // simulation, production and sale calculations.
            if (newItem.getPricePf() == null) {
                throw new IllegalArgumentException("pricePf is required");
            }
            if (newItem.getPricePj() == null) {
                throw new IllegalArgumentException("pricePj is required");
            }
            item = itemRepository.save(new Item(
                    newItem.getName(),
                    ItemType.valueOf(newItem.getType().name()),
                    UnitType.valueOf(newItem.getBaseUnit().name()),
                    newItem.getLowStockThreshold(),
                    newItem.getCriticalStockThreshold(),
                    newItem.getPricePf(),
                    newItem.getPricePj()
            ));
        } else {
            throw new IllegalArgumentException("itemId or newItem is required");
        }

        if (item.getType() == ItemType.FINISHED_PRODUCT) {
            throw new IllegalArgumentException("finished products cannot be purchased");
        }

        return new PurchaseItemData(
                item,
                QuantityUnitConverter.toBase(request.getQuantity(),
                        request.getUnit() == null ? null : request.getUnit().name(), item.getBaseUnit()),
                item.getBaseUnit().name(),
                request.getTotalValue()
        );
    }

    private BigDecimal calculateTotalAmount(List<PurchaseItemData> items) {
        return MoneyUtils.normalize(
                items.stream()
                        .map(PurchaseItemData::totalValue)
                        .reduce(BigDecimal.ZERO, BigDecimal::add)
        );
    }

    private void validate(PurchaseCreateRequest request) {
        if (request.getPurchaseDate() == null) {
            throw new IllegalArgumentException("purchaseDate is required");
        }

        if (request.getSupplier() == null || request.getSupplier().isBlank()) {
            throw new IllegalArgumentException("supplier is required");
        }

        if (request.getSupplier().length() > 255) {
            throw new IllegalArgumentException("supplier must have at most 255 characters");
        }

        if (request.getItems() == null || request.getItems().isEmpty()) {
            throw new IllegalArgumentException("items are required");
        }
    }

    private void registerStockEntries(Purchase purchase) {
        for (PurchaseItem item : purchase.getItems()) {
            stockService.addFromPurchase(
                    item.getItem(),
                    item.getQuantity(),
                    purchase.getId()
            );

            // Every purchase entry is born as a stock lot at the price really
            // paid for it (PR-B rule 1).
            stockLotService.createPurchaseLot(item, purchase.getPurchaseDate());
        }
    }
}
