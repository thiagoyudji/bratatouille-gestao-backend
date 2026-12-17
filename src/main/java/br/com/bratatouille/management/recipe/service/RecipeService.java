package br.com.bratatouille.management.recipe.service;

import br.com.bratatouille.management.generated.model.RecipeCreateRequest;
import br.com.bratatouille.management.generated.model.RecipeItemRequest;
import br.com.bratatouille.management.generated.model.RecipeResponse;
import br.com.bratatouille.management.generated.model.RecipeUpdateRequest;
import br.com.bratatouille.management.generated.model.RecipeVersionResponse;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.recipe.domain.ItemQuantityData;
import br.com.bratatouille.management.recipe.entity.Recipe;
import br.com.bratatouille.management.recipe.entity.RecipeVersion;
import br.com.bratatouille.management.recipe.mapper.RecipeMapper;
import br.com.bratatouille.management.recipe.mapper.RecipeVersionMapper;
import br.com.bratatouille.management.recipe.repository.RecipeRepository;
import br.com.bratatouille.management.recipe.repository.RecipeVersionRepository;
import br.com.bratatouille.management.sellableStock.service.SellableStockService;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.NoSuchElementException;

@Service
public class RecipeService {

    private final RecipeRepository recipeRepository;
    private final ItemRepository itemRepository;
    private final RecipeMapper recipeMapper;
    private final SellableStockService sellableStockService;
    private final RecipeVersionRepository recipeVersionRepository;
    private final RecipeVersionMapper recipeVersionMapper;

    public RecipeService(
            RecipeRepository recipeRepository,
            ItemRepository itemRepository,
            RecipeMapper recipeMapper,
            SellableStockService sellableStockService,
            RecipeVersionRepository recipeVersionRepository,
            RecipeVersionMapper recipeVersionMapper
    ) {
        this.recipeRepository = recipeRepository;
        this.itemRepository = itemRepository;
        this.recipeMapper = recipeMapper;
        this.sellableStockService = sellableStockService;
        this.recipeVersionRepository = recipeVersionRepository;
        this.recipeVersionMapper = recipeVersionMapper;
    }

    @Transactional
    public RecipeResponse create(RecipeCreateRequest request) {
        Item outputItem = resolveOutputItem(request);

        validateOutputItem(outputItem);

        ensureSellableStockIfPriced(outputItem);

        List<ItemQuantityData> itemsData = buildItemsData(request.getItems());

        Recipe recipe = Recipe.create(
                request.getName(),
                outputItem,
                request.getYieldQuantity(),
                itemsData
        );

        Recipe saved = recipeRepository.save(recipe);

        recordVersion(saved, 1);

        return recipeMapper.toResponse(saved);
    }

    @Transactional(readOnly = true)
    public List<RecipeResponse> findAll() {
        return recipeRepository.findAll()
                .stream()
                .map(recipeMapper::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public RecipeResponse findById(Long id) {
        Recipe recipe = findRecipe(id);

        return recipeMapper.toResponse(recipe);
    }

    @Transactional
    public RecipeResponse update(Long id, RecipeUpdateRequest request) {
        Recipe recipe = findRecipe(id);

        Item outputItem = findItem(request.getOutputItemId());

        validateOutputItem(outputItem);

        List<ItemQuantityData> itemsData = buildItemsData(request.getItems());

        recipe.update(
                request.getName(),
                outputItem,
                request.getYieldQuantity(),
                itemsData
        );

        Integer maxVersion = recipeVersionRepository.findMaxVersionNumber(recipe.getId());
        recordVersion(recipe, maxVersion == null ? 1 : maxVersion + 1);

        return recipeMapper.toResponse(recipe);
    }

    @Transactional(readOnly = true)
    public List<RecipeVersionResponse> findVersions(Long id) {
        Recipe recipe = findRecipe(id);

        return recipeVersionRepository.findByRecipeIdOrderByVersionNumberDesc(recipe.getId())
                .stream()
                .map(recipeVersionMapper::toResponse)
                .toList();
    }

    private void recordVersion(Recipe recipe, int versionNumber) {
        recipeVersionRepository.save(
                RecipeVersion.snapshotOf(recipe, versionNumber, currentUsername())
        );
    }

    private String currentUsername() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        if (authentication == null
                || authentication instanceof AnonymousAuthenticationToken
                || !authentication.isAuthenticated()
                || authentication.getName() == null
                || authentication.getName().isBlank()) {
            return null;
        }

        return authentication.getName();
    }

    @Transactional
    public RecipeResponse activate(Long id) {
        Recipe recipe = findRecipe(id);

        recipe.activate();

        return recipeMapper.toResponse(recipe);
    }

    @Transactional
    public RecipeResponse deactivate(Long id) {
        Recipe recipe = findRecipe(id);

        recipe.deactivate();

        return recipeMapper.toResponse(recipe);
    }

    private void ensureSellableStockIfPriced(Item item) {
        // Recipe outputs are born without prices on purpose: they only
        // enter the showcase once they have both prices (at birth when an
        // already-priced item is reused, or later via ItemService.update).
        if (item.getPricePf() != null && item.getPricePj() != null) {
            sellableStockService.ensureSellableStock(item);
        }
    }

    private Recipe findRecipe(Long id) {
        return recipeRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Recipe not found"));
    }

    private Item findItem(Long id) {
        return itemRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Item not found"));
    }

    private Item resolveOutputItem(RecipeCreateRequest request) {
        if (request.getOutputItemId() != null) {
            return findItem(request.getOutputItemId());
        }

        String outputItemName = request.getOutputItemName();
        if (outputItemName == null || outputItemName.isBlank()) {
            outputItemName = request.getName();
        }
        if (outputItemName == null || outputItemName.isBlank()) {
            throw new IllegalArgumentException("outputItemName is required when outputItemId is not provided");
        }

        Item existingItem = itemRepository.findByNameIgnoreCase(outputItemName.trim()).orElse(null);
        if (existingItem != null) {
            validateOutputItem(existingItem);
            return existingItem;
        }

        return itemRepository.save(new Item(
                outputItemName.trim(),
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                null,
                null,
                null,
                null
        ));
    }

    private List<ItemQuantityData> buildItemsData(List<RecipeItemRequest> items) {
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("recipe must have at least one item");
        }

        return items.stream()
                .map(itemRequest -> {
                    Item item = findItem(itemRequest.getItemId());

                    if (item.getType() == ItemType.FINISHED_PRODUCT) {
                        throw new IllegalArgumentException("finished products cannot be recipe inputs");
                    }

                    if (!Boolean.TRUE.equals(item.isActive())) {
                        throw new IllegalArgumentException("inactive items cannot be recipe inputs");
                    }

                    return new ItemQuantityData(
                            item,
                            itemRequest.getQuantity()
                    );
                })
                .toList();
    }

    private void validateOutputItem(Item outputItem) {
        if (outputItem.getType() != ItemType.FINISHED_PRODUCT) {
            throw new IllegalArgumentException("output item must be a finished product");
        }
    }
}
