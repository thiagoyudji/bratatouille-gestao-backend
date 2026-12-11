package br.com.bratatouille.management.financialClosing.service;

import br.com.bratatouille.management.cost.service.OverheadRateService;
import br.com.bratatouille.management.financial.service.FinancialService;
import br.com.bratatouille.management.financialClosing.entity.FinancialClosing;
import br.com.bratatouille.management.financialClosing.repository.FinancialClosingRepository;
import br.com.bratatouille.management.generated.model.FinancialSummaryResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.NoSuchElementException;

@Service
public class FinancialClosingService {

    private final FinancialService financialService;
    private final FinancialClosingRepository repository;
    private final ObjectMapper objectMapper;
    private final OverheadRateService overheadRateService;

    public FinancialClosingService(
            FinancialService financialService,
            FinancialClosingRepository repository,
            ObjectMapper objectMapper,
            OverheadRateService overheadRateService
    ) {
        this.financialService = financialService;
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.overheadRateService = overheadRateService;
    }

    @Transactional
    public Long closePeriod(LocalDate startDate, LocalDate endDate) {
        validatePeriod(startDate, endDate);

        if (repository.existsOverlapping(startDate, endDate)) {
            throw new IllegalArgumentException("period already closed or overlapping");
        }

        // PR-B rule 2: closing the period records the month's general costs
        // on each production of the period (rate x pots). This is only a
        // reading of where those costs live per pot — the costs themselves
        // are already counted once, as operational costs, in the summary.
        overheadRateService.allocateMonthlyOverhead(startDate, endDate);

        FinancialSummaryResponse summary =
                financialService.getFinancialSummaryByPeriod(startDate, endDate);

        String json = toJson(summary);

        FinancialClosing closing = new FinancialClosing(startDate, endDate, json);

        return repository.save(closing).getId();
    }

    @Transactional(readOnly = true)
    public FinancialSummaryResponse getClosedSummary(Long id) {
        FinancialClosing closing = repository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Financial closing not found"));

        return fromJson(closing.getSummaryJson());
    }

    private String toJson(FinancialSummaryResponse summary) {
        try {
            return objectMapper.writeValueAsString(summary);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("serialization error", e);
        }
    }

    private FinancialSummaryResponse fromJson(String json) {
        try {
            return objectMapper.readValue(json, FinancialSummaryResponse.class);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("deserialization error", e);
        }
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
