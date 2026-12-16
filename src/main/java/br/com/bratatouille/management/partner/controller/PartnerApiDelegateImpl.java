package br.com.bratatouille.management.partner.controller;

import br.com.bratatouille.management.generated.api.PartnersApiDelegate;
import br.com.bratatouille.management.generated.model.AssociatePartnerUserRequest;
import br.com.bratatouille.management.generated.model.CreatePartnerRequest;
import br.com.bratatouille.management.generated.model.UpdatePartnerRequest;
import br.com.bratatouille.management.generated.model.PartnerResponse;
import br.com.bratatouille.management.partner.service.PartnerService;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Component
public class PartnerApiDelegateImpl implements PartnersApiDelegate {

    private final PartnerService partnerService;

    public PartnerApiDelegateImpl(PartnerService partnerService) {
        this.partnerService = partnerService;
    }

    @Override
    public ResponseEntity<PartnerResponse> createPartner(CreatePartnerRequest request) {
        return ResponseEntity.ok(partnerService.create(request));
    }

    @Override
    public ResponseEntity<List<PartnerResponse>> findAllPartners() {
        return ResponseEntity.ok(partnerService.findAll());
    }

    @Override
    public ResponseEntity<PartnerResponse> updatePartner(Long id, UpdatePartnerRequest request) {
        return ResponseEntity.ok(partnerService.update(id, request));
    }

    @Override
    public ResponseEntity<PartnerResponse> findPartnerById(Long id) {
        return ResponseEntity.ok(partnerService.findById(id));
    }

    @Override
    public ResponseEntity<PartnerResponse> associatePartnerUser(
            Long id,
            AssociatePartnerUserRequest request
    ) {
        return ResponseEntity.ok(partnerService.associateUser(id, request.getAuthUserId()));
    }
}
