package br.com.bratatouille.management.production.service;

import br.com.bratatouille.management.generated.model.TastingPotDistributeRequest;
import br.com.bratatouille.management.generated.model.TastingPotResponse;
import br.com.bratatouille.management.generated.model.TastingPotUpdateRequest;
import br.com.bratatouille.management.production.domain.TastingPotStatus;
import br.com.bratatouille.management.production.entity.Production;
import br.com.bratatouille.management.production.entity.TastingPot;
import br.com.bratatouille.management.production.mapper.TastingPotMapper;
import br.com.bratatouille.management.production.repository.TastingPotRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

@Service
public class TastingPotService {

    private final TastingPotRepository tastingPotRepository;
    private final TastingPotMapper tastingPotMapper;

    public TastingPotService(
            TastingPotRepository tastingPotRepository,
            TastingPotMapper tastingPotMapper
    ) {
        this.tastingPotRepository = tastingPotRepository;
        this.tastingPotMapper = tastingPotMapper;
    }

    /**
     * Registers the tasting pots of a production launch: a single record
     * holding the launched total, with no destination yet. Called by
     * ProductionService inside the production transaction; a quantity of
     * zero (or less) registers nothing. Tasting pots never touch stock,
     * lots, sales or money — this ledger is the only trace they leave.
     */
    @Transactional
    public void registerFromProduction(Production production, int quantity) {
        if (quantity <= 0) {
            return;
        }

        tastingPotRepository.save(TastingPot.create(production, quantity));
    }

    @Transactional(readOnly = true)
    public List<TastingPotResponse> findAll() {
        return tastingPotRepository.findAllWithDetails()
                .stream()
                .map(tastingPotMapper::toResponse)
                .toList();
    }

    @Transactional
    public TastingPotResponse update(Long id, TastingPotUpdateRequest request) {
        if (request == null || request.getStatus() == null) {
            throw new IllegalArgumentException("status is required");
        }

        TastingPot tastingPot = findTastingPot(id);

        tastingPot.update(
                request.getDestination(),
                TastingPotStatus.valueOf(request.getStatus().name()),
                request.getNote()
        );

        return tastingPotMapper.toResponse(tastingPotRepository.save(tastingPot));
    }

    /**
     * Sends part of a record to another destination: the source record
     * keeps the remainder and a new record is born with the distributed
     * quantity, so the production total never changes.
     */
    @Transactional
    public TastingPotResponse distribute(Long id, TastingPotDistributeRequest request) {
        if (request == null || request.getQuantity() == null) {
            throw new IllegalArgumentException("quantity is required");
        }

        if (request.getQuantity() > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("quantity is too large");
        }

        TastingPot source = findTastingPot(id);
        int distributedQuantity = request.getQuantity().intValue();

        source.splitOff(distributedQuantity);
        tastingPotRepository.save(source);

        TastingPot created = tastingPotRepository.save(TastingPot.createForDestination(
                source.getProduction(),
                distributedQuantity,
                request.getDestination(),
                request.getNote()
        ));

        return tastingPotMapper.toResponse(created);
    }

    @Transactional(readOnly = true)
    public long totalForProduction(Long productionId) {
        return tastingPotRepository.sumQuantityByProductionId(productionId);
    }

    @Transactional(readOnly = true)
    public Map<Long, Long> totalsForProductions(Collection<Long> productionIds) {
        if (productionIds == null || productionIds.isEmpty()) {
            return Map.of();
        }

        Map<Long, Long> totals = new HashMap<>();

        tastingPotRepository.sumQuantitiesByProductionIds(productionIds)
                .forEach(row -> totals.put((Long) row[0], ((Number) row[1]).longValue()));

        return totals;
    }

    private TastingPot findTastingPot(Long id) {
        return tastingPotRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new NoSuchElementException("Tasting pot not found"));
    }
}
