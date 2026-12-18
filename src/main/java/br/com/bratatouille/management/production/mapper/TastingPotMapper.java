package br.com.bratatouille.management.production.mapper;

import br.com.bratatouille.management.common.mapper.ApiResponseMapperSupport;
import br.com.bratatouille.management.generated.model.TastingPotResponse;
import br.com.bratatouille.management.production.entity.Production;
import br.com.bratatouille.management.production.entity.TastingPot;
import org.springframework.stereotype.Component;

@Component
public class TastingPotMapper {

    public TastingPotResponse toResponse(TastingPot tastingPot) {
        TastingPotResponse response = new TastingPotResponse();

        Production production = tastingPot.getProduction();

        response.setId(tastingPot.getId());
        response.setProductionId(production.getId());
        response.setProductionDate(production.getProductionDate());
        response.setRecipeName(production.getRecipe().getName());
        response.setOutputItemName(production.getRecipe().getOutputItem().getName());
        response.setQuantity((long) tastingPot.getQuantity());
        response.setDestination(tastingPot.getDestination());
        response.setStatus(br.com.bratatouille.management.generated.model.TastingPotStatus.fromValue(
                tastingPot.getStatus().name()));
        response.setNote(tastingPot.getNote());
        response.setCreatedAt(ApiResponseMapperSupport.toUtc(tastingPot.getCreatedAt()));
        response.setUpdatedAt(ApiResponseMapperSupport.toUtc(tastingPot.getUpdatedAt()));

        return response;
    }
}
