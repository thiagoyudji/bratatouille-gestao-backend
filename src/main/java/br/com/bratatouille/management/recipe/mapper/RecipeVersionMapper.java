package br.com.bratatouille.management.recipe.mapper;

import br.com.bratatouille.management.common.mapper.ApiResponseMapperSupport;
import br.com.bratatouille.management.generated.model.RecipeItemResponse;
import br.com.bratatouille.management.generated.model.RecipeVersionResponse;
import br.com.bratatouille.management.recipe.entity.RecipeVersion;
import br.com.bratatouille.management.recipe.entity.RecipeVersionItem;
import org.springframework.stereotype.Component;

@Component
public class RecipeVersionMapper {

    public RecipeVersionResponse toResponse(RecipeVersion version) {
        RecipeVersionResponse response = new RecipeVersionResponse();

        response.setVersionNumber(version.getVersionNumber());
        response.setName(version.getName());
        response.setOutputItemId(version.getOutputItemId());
        response.setOutputItemName(version.getOutputItemName());
        response.setYieldQuantity(version.getYieldQuantity());
        response.setChangedBy(version.getChangedBy());
        response.setCreatedAt(ApiResponseMapperSupport.toUtc(version.getCreatedAt()));

        response.setItems(
                version.getItems()
                        .stream()
                        .map(this::toItemResponse)
                        .toList()
        );

        return response;
    }

    private RecipeItemResponse toItemResponse(RecipeVersionItem versionItem) {
        RecipeItemResponse response = new RecipeItemResponse();

        response.setItemId(versionItem.getItemId());
        response.setItemName(versionItem.getItemName());
        response.setItemType("PACKAGING".equals(versionItem.getItemType())
                ? RecipeItemResponse.ItemTypeEnum.PACKAGING
                : RecipeItemResponse.ItemTypeEnum.INGREDIENT);
        response.setQuantity(versionItem.getQuantity());
        response.setUnit(versionItem.getUnit());

        return response;
    }
}
