package br.com.bratatouille.management.recipe.mapper;

import br.com.bratatouille.management.generated.model.RecipeItemResponse;
import br.com.bratatouille.management.generated.model.RecipeResponse;
import br.com.bratatouille.management.common.mapper.ApiResponseMapperSupport;
import br.com.bratatouille.management.recipe.entity.Recipe;
import br.com.bratatouille.management.recipe.entity.RecipeItem;
import org.springframework.stereotype.Component;


@Component
public class RecipeMapper {

    public RecipeResponse toResponse(Recipe recipe) {
        RecipeResponse response = new RecipeResponse();

        response.setId(recipe.getId());
        response.setName(recipe.getName());
        response.setOutputItemId(recipe.getOutputItem().getId());
        response.setOutputItemName(recipe.getOutputItem().getName());
        response.setYieldQuantity(recipe.getYieldQuantity());
        response.setActive(recipe.getActive());

        response.setItems(
                recipe.getItems()
                        .stream()
                        .map(this::toItemResponse)
                        .toList()
        );

        response.setCreatedAt(ApiResponseMapperSupport.toUtc(recipe.getCreatedAt()));
        response.setUpdatedAt(ApiResponseMapperSupport.toUtc(recipe.getUpdatedAt()));

        return response;
    }

    private RecipeItemResponse toItemResponse(RecipeItem recipeItem) {
        RecipeItemResponse response = new RecipeItemResponse();

        response.setItemId(recipeItem.getItem().getId());
        response.setItemName(recipeItem.getItem().getName());
        response.setItemType(recipeItem.getItem().getType() == br.com.bratatouille.management.item.entity.ItemType.PACKAGING
                ? RecipeItemResponse.ItemTypeEnum.PACKAGING
                : RecipeItemResponse.ItemTypeEnum.INGREDIENT);
        response.setQuantity(recipeItem.getQuantity());
        response.setUnit(recipeItem.getItem().getBaseUnit().name());

        return response;
    }
}
