package br.com.bratatouille.management.item.service;

import br.com.bratatouille.management.generated.model.CreateItemRequest;
import br.com.bratatouille.management.generated.model.ItemResponse;
import br.com.bratatouille.management.generated.model.UpdateItemRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.mapper.ItemMapper;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.sellableStock.service.SellableStockService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.NoSuchElementException;

@Service
public class ItemService {

    private final ItemMapper itemMapper;
    private final ItemRepository itemRepository;
    private final SellableStockService sellableStockService;

    public ItemService(ItemRepository itemRepository,
                       ItemMapper itemMapper,
                       SellableStockService sellableStockService) {
        this.itemMapper = itemMapper;
        this.itemRepository = itemRepository;
        this.sellableStockService = sellableStockService;
    }

    @Transactional
    public ItemResponse create(CreateItemRequest request) {
        // Decided rule (Thiago, 2026-12-09): a FINISHED PRODUCT must be born
        // with both sale prices — a price-less finished product silently
        // behaves as R$ 0 and breaks simulation, production and sale
        // calculations. The only legitimate zero in the system is cost-side
        // (ZeroCostEntryReason.DONATION), not an item price.
        // Ingredients and packaging are different (Thiago, 2026-12-11): the
        // structural registration — items, packaging and recipes, with no
        // values — must be loadable before any price exists; their prices
        // arrive later, through purchases. This matches update(), which has
        // always been lenient for these types. Internal item births keep
        // their own flows (purchase new-item keeps its price guard; recipe
        // outputs are born price-less on purpose and only enter the showcase
        // once priced); the sale flow also rejects price-less items as a
        // backstop.
        ItemType type = ItemType.valueOf(request.getType().name());

        if (type == ItemType.FINISHED_PRODUCT) {
            if (request.getPricePf() == null) {
                throw new IllegalArgumentException("pricePf is required");
            }

            if (request.getPricePj() == null) {
                throw new IllegalArgumentException("pricePj is required");
            }
        }

        Item item = new Item(
                request.getName(),
                type,
                UnitType.valueOf(request.getBaseUnit().name()),
                request.getLowStockThreshold(),
                request.getCriticalStockThreshold(),
                request.getPricePf(),
                request.getPricePj()
        );
        if (request.getYieldPercentage() != null) {
            item.changeYieldPercentage(request.getYieldPercentage());
        }

        Item saved = itemRepository.save(item);

        if (saved.getType() == ItemType.FINISHED_PRODUCT) {
            sellableStockService.ensureSellableStock(saved);
        }

        return itemMapper.toResponse(saved);
    }

    public List<ItemResponse> findAll(String search) {
        List<Item> items = search == null || search.isBlank()
                ? itemRepository.findAll()
                : itemRepository.findByActiveTrueAndNameContainingIgnoreCase(search.trim());

        return items
            .stream()
            .map(itemMapper::toResponse)
            .toList();
    }

    public ItemResponse findById(Long id) {
        Item item = itemRepository.findById(id)
            .orElseThrow(() -> new NoSuchElementException("Item not found"));

        return itemMapper.toResponse(item);
    }

    @Transactional
    public ItemResponse update(Long id, UpdateItemRequest request) {
        Item item = itemRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Item not found"));

        BigDecimal mergedPricePf = request.getPricePf() == null ? item.getPricePf() : request.getPricePf();
        BigDecimal mergedPricePj = request.getPricePj() == null ? item.getPricePj() : request.getPricePj();

        // A finished product must never remain price-less after an edit:
        // recipe outputs are born without prices on purpose, and "empty
        // price" here means "keep current value" — which for them is none.
        // The first edit of a finished product must set both prices.
        // Ingredients and packaging keep the lenient behavior.
        if (item.getType() == ItemType.FINISHED_PRODUCT) {
            if (mergedPricePf == null) {
                throw new IllegalArgumentException("pricePf is required");
            }

            if (mergedPricePj == null) {
                throw new IllegalArgumentException("pricePj is required");
            }
        }

        item.update(
                request.getName(),
                request.getLowStockThreshold() == null ? item.getLowStockThreshold() : request.getLowStockThreshold(),
                request.getCriticalStockThreshold() == null ? item.getCriticalStockThreshold() : request.getCriticalStockThreshold(),
                request.getActive(),
                mergedPricePf,
                mergedPricePj
        );
        // An absent yield in the request means "keep the current one",
        // following the same merge rule as the prices above.
        if (request.getYieldPercentage() != null) {
            item.changeYieldPercentage(request.getYieldPercentage());
        }

        Item saved = itemRepository.save(item);

        if (saved.getType() == ItemType.FINISHED_PRODUCT) {
            sellableStockService.ensureSellableStock(saved);
        }

        return itemMapper.toResponse(saved);
    }

    public ItemResponse deactivate(Long id) {
        Item item = itemRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Item not found"));
        item.update(item.getName(), item.getLowStockThreshold(), item.getCriticalStockThreshold(), false,
                item.getPricePf(), item.getPricePj());
        return itemMapper.toResponse(itemRepository.save(item));
    }

}
