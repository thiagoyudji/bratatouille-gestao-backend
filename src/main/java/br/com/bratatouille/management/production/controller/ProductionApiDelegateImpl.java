package br.com.bratatouille.management.production.controller;

import br.com.bratatouille.management.generated.api.ProductionsApiDelegate;
import br.com.bratatouille.management.generated.model.ProductionCreateRequest;
import br.com.bratatouille.management.generated.model.ProductionResponse;
import br.com.bratatouille.management.generated.model.TastingPotDistributeRequest;
import br.com.bratatouille.management.generated.model.TastingPotResponse;
import br.com.bratatouille.management.generated.model.TastingPotUpdateRequest;
import br.com.bratatouille.management.production.service.ProductionService;
import br.com.bratatouille.management.production.service.TastingPotService;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class ProductionApiDelegateImpl implements ProductionsApiDelegate {

    private final ProductionService productionService;
    private final TastingPotService tastingPotService;

    public ProductionApiDelegateImpl(
            ProductionService productionService,
            TastingPotService tastingPotService
    ) {
        this.productionService = productionService;
        this.tastingPotService = tastingPotService;
    }

    @Override
    public ResponseEntity<ProductionResponse> createProduction(ProductionCreateRequest request) {
        return ResponseEntity.ok(productionService.create(request));
    }

    @Override
    public ResponseEntity<List<ProductionResponse>> findAllProductions() {
        return ResponseEntity.ok(productionService.findAll());
    }

    @Override
    public ResponseEntity<ProductionResponse> findProductionById(Long id) {
        return ResponseEntity.ok(productionService.findById(id));
    }

    @Override
    public ResponseEntity<List<TastingPotResponse>> findAllTastingPots() {
        return ResponseEntity.ok(tastingPotService.findAll());
    }

    @Override
    public ResponseEntity<TastingPotResponse> updateTastingPot(Long id, TastingPotUpdateRequest request) {
        return ResponseEntity.ok(tastingPotService.update(id, request));
    }

    @Override
    public ResponseEntity<TastingPotResponse> distributeTastingPot(Long id, TastingPotDistributeRequest request) {
        return ResponseEntity.ok(tastingPotService.distribute(id, request));
    }
}
