package br.com.bratatouille.management.lot.service;

import br.com.bratatouille.management.common.util.MoneyUtils;
import br.com.bratatouille.management.generated.model.LotExpiryReportResponse;
import br.com.bratatouille.management.generated.model.LotExpiryResponse;
import br.com.bratatouille.management.generated.model.LotResponse;
import br.com.bratatouille.management.lot.entity.Lot;
import br.com.bratatouille.management.lot.mapper.LotMapper;
import br.com.bratatouille.management.lot.repository.LotRepository;
import br.com.bratatouille.management.stockLot.entity.StockLot;
import br.com.bratatouille.management.stockLot.repository.StockLotRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class LotService {

    public static final int DEFAULT_EXPIRY_HORIZON_DAYS = 60;

    private final LotRepository lotRepository;
    private final LotMapper lotMapper;
    private final StockLotRepository stockLotRepository;

    public LotService(
            LotRepository lotRepository,
            LotMapper lotMapper,
            StockLotRepository stockLotRepository
    ) {
        this.lotRepository = lotRepository;
        this.lotMapper = lotMapper;
        this.stockLotRepository = stockLotRepository;
    }

    public List<LotResponse> findAll() {
        return lotRepository.findAll()
                .stream()
                .map(lotMapper::toResponse)
                .toList();
    }

    public LotResponse findById(Long id) {
        Lot lot = lotRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Lot not found"));

        return lotMapper.toResponse(lot);
    }

    public LotResponse findByProductionId(Long productionId) {
        Lot lot = lotRepository.findByProductionId(productionId)
                .orElseThrow(() -> new NoSuchElementException("Lot not found for production"));

        return lotMapper.toResponse(lot);
    }

    public List<LotResponse> findByItemId(Long itemId) {
        return lotRepository.findByItemIdOrderByExpirationDateAsc(itemId)
                .stream()
                .map(lotMapper::toResponse)
                .toList();
    }

    public List<LotResponse> findExpiringBetween(LocalDate startDate, LocalDate endDate) {
        validatePeriod(startDate, endDate);

        return lotRepository.findByExpirationDateBetweenOrderByExpirationDateAsc(startDate, endDate)
                .stream()
                .map(lotMapper::toResponse)
                .toList();
    }

    /**
     * Expiry report: every production lot already expired or expiring within
     * the horizon that still has stock on hand, soonest to expire first, with
     * the money sitting in each lot at its real cost (PR-B stock lots).
     * Read-only: nothing is written off here - launching a loss is a separate,
     * explicit operation.
     */
    @Transactional(readOnly = true)
    public LotExpiryReportResponse findExpiringSoon(Integer days) {
        int horizonDays = days == null ? DEFAULT_EXPIRY_HORIZON_DAYS : days;
        if (horizonDays < 0) {
            throw new IllegalArgumentException("days cannot be negative");
        }

        LocalDate today = LocalDate.now();
        LocalDate limit = today.plusDays(horizonDays);

        List<Lot> candidates = lotRepository
                .findByExpirationDateLessThanEqualOrderByExpirationDateAsc(limit);

        List<Long> productionIds = candidates.stream()
                .map(lot -> lot.getProduction().getId())
                .toList();

        Map<Long, StockLot> stockLotByProductionId = productionIds.isEmpty()
                ? Map.of()
                : stockLotRepository.findByProductionIdIn(productionIds).stream()
                        .collect(Collectors.toMap(
                                stockLot -> stockLot.getProduction().getId(),
                                Function.identity()
                        ));

        List<LotExpiryResponse> entries = new ArrayList<>();
        for (Lot lot : candidates) {
            StockLot stockLot = stockLotByProductionId.get(lot.getProduction().getId());
            if (stockLot == null || stockLot.getRemainingQuantity().compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            entries.add(lotMapper.toExpiryResponse(lot, stockLot, today));
        }

        BigDecimal totalQuantity = BigDecimal.ZERO;
        BigDecimal totalValue = BigDecimal.ZERO;
        BigDecimal expiredQuantity = BigDecimal.ZERO;
        BigDecimal expiredValue = BigDecimal.ZERO;
        boolean hasCostIncomplete = false;

        for (LotExpiryResponse entry : entries) {
            totalQuantity = totalQuantity.add(entry.getQuantityOnHand());
            totalValue = totalValue.add(entry.getTotalCostValue());
            if (Boolean.TRUE.equals(entry.getExpired())) {
                expiredQuantity = expiredQuantity.add(entry.getQuantityOnHand());
                expiredValue = expiredValue.add(entry.getTotalCostValue());
            }
            hasCostIncomplete = hasCostIncomplete || Boolean.TRUE.equals(entry.getCostIncomplete());
        }

        LotExpiryReportResponse report = new LotExpiryReportResponse();
        report.setReferenceDate(today);
        report.setHorizonDays(horizonDays);
        report.setTotalQuantityOnHand(totalQuantity);
        report.setTotalValueAtRisk(MoneyUtils.normalize(totalValue));
        report.setExpiredQuantity(expiredQuantity);
        report.setExpiredValue(MoneyUtils.normalize(expiredValue));
        report.setHasCostIncomplete(hasCostIncomplete);
        report.setLots(entries);

        return report;
    }

    private void validatePeriod(LocalDate startDate, LocalDate endDate) {
        if (startDate == null) {
            throw new IllegalArgumentException("startDate is required");
        }

        if (endDate == null) {
            throw new IllegalArgumentException("endDate is required");
        }

        if (startDate.isAfter(endDate)) {
            throw new IllegalArgumentException("startDate cannot be after endDate");
        }
    }
}
