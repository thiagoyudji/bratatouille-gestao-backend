package br.com.bratatouille.management.sellableStock.service;

import br.com.bratatouille.management.generated.model.SellableStockAdminResponse;
import br.com.bratatouille.management.generated.model.SellableStockCatalogResponse;
import br.com.bratatouille.management.generated.model.SellableStockUpsertRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.sellableStock.entity.SellableStock;
import br.com.bratatouille.management.sellableStock.mapper.SellableStockMapper;
import br.com.bratatouille.management.sellableStock.repository.SellableStockRepository;
import br.com.bratatouille.management.stock.entity.Stock;
import br.com.bratatouille.management.stock.repository.StockRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.NoSuchElementException;

@Service
public class SellableStockService {

    private final SellableStockRepository sellableStockRepository;
    private final ItemRepository itemRepository;
    private final StockRepository stockRepository;
    private final SellableStockMapper sellableStockMapper;

    public SellableStockService(
            SellableStockRepository sellableStockRepository,
            ItemRepository itemRepository,
            StockRepository stockRepository,
            SellableStockMapper sellableStockMapper
    ) {
        this.sellableStockRepository = sellableStockRepository;
        this.itemRepository = itemRepository;
        this.stockRepository = stockRepository;
        this.sellableStockMapper = sellableStockMapper;
    }

    public List<SellableStockCatalogResponse> findAllCatalog() {
        return sellableStockRepository.findAll()
                .stream()
                .map(sellableStockMapper::toCatalogResponse)
                .toList();
    }

    public SellableStockCatalogResponse findCatalogByItemId(Long itemId) {
        SellableStock sellableStock = sellableStockRepository.findByItemId(itemId)
                .orElseThrow(() -> new NoSuchElementException("Sellable stock not found"));

        return sellableStockMapper.toCatalogResponse(sellableStock);
    }

    public List<SellableStockAdminResponse> findAllAdmin() {
        return sellableStockRepository.findAll().stream().map(this::toAdminResponse).toList();
    }

    public SellableStockAdminResponse findAdminByItemId(Long itemId) {
        SellableStock sellableStock = sellableStockRepository.findByItemId(itemId)
                .orElseThrow(() -> new NoSuchElementException("Sellable stock not found"));
        return toAdminResponse(sellableStock);
    }

    @Transactional
    public SellableStockAdminResponse upsert(Long itemId, SellableStockUpsertRequest request) {
        validateRequest(request);

        Item item = itemRepository.findById(itemId)
                .orElseThrow(() -> new NoSuchElementException("Item not found"));

        validateFinishedProduct(item);

        Stock stock = stockRepository.findByItemId(itemId).orElse(null);

        SellableStock sellableStock = sellableStockRepository.findByItemId(itemId)
                .orElseGet(() -> SellableStock.create(
                        item,
                        request.getInfinite(),
                        request.getActive(),
                        item.getPricePf(),
                        item.getPricePj()
                ));

        sellableStock.update(
                request.getInfinite(),
                request.getActive(),
                item.getPricePf(),
                item.getPricePj()
        );

        sellableStock.changeImage(
                mergeImageField(request.getImageUrl(), sellableStock.getImageUrl()),
                mergeImageField(request.getImageUrlSecondary(), sellableStock.getImageUrlSecondary()),
                mergeImageField(request.getImageAlt(), sellableStock.getImageAlt())
        );

        SellableStock saved = sellableStockRepository.save(sellableStock);

        return sellableStockMapper.toAdminResponse(saved, stock);
    }

    /**
     * Guarantees the showcase (fake-stock) row exists for a finished product
     * that already has both sale prices, creating it as infinite + active with
     * the item prices copied. Idempotent: an existing row is left untouched,
     * so a manual admin configuration is never overwritten. A product that is
     * not finished or has no prices is rejected by the same validation used
     * by the admin upsert — it never enters the showcase price-less.
     */
    @Transactional
    public void ensureSellableStock(Item item) {
        validateFinishedProduct(item);

        if (sellableStockRepository.findByItemId(item.getId()).isPresent()) {
            return;
        }

        sellableStockRepository.save(SellableStock.create(
                item,
                true,
                true,
                item.getPricePf(),
                item.getPricePj()
        ));
    }

    private SellableStockAdminResponse toAdminResponse(SellableStock sellableStock) {
        Stock stock = stockRepository.findByItemId(sellableStock.getItem().getId()).orElse(null);

        return sellableStockMapper.toAdminResponse(sellableStock, stock);
    }

    /**
     * Partial-update convention for the image fields — the same one item
     * prices follow in ItemService.update: an absent/null field keeps the
     * current value. Because the generated request model cannot distinguish
     * "absent" from "explicit null", clearing is expressed with an empty
     * (or blank) string; any other value replaces the current one, trimmed.
     */
    private String mergeImageField(String requested, String current) {
        if (requested == null) {
            return current;
        }

        String trimmed = requested.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private void validateRequest(SellableStockUpsertRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("request body is required");
        }

        if (request.getInfinite() == null) {
            throw new IllegalArgumentException("infinite is required");
        }

        if (request.getActive() == null) {
            throw new IllegalArgumentException("active is required");
        }
    }

    private void validateFinishedProduct(Item item) {
        if (item.getType() != ItemType.FINISHED_PRODUCT) {
            throw new IllegalArgumentException("Only finished products can be sellable");
        }

        if (item.getPricePf() == null || item.getPricePj() == null) {
            throw new IllegalArgumentException("item prices are required for sellable stock");
        }
    }

    @Transactional
    public void decreaseAfterSale(Item item, BigDecimal quantity) {
        SellableStock sellableStock = sellableStockRepository.findByItemIdForUpdate(item.getId())
                .orElseThrow(() -> new NoSuchElementException(
                        "Sellable stock not configured for item: " + item.getName()
                ));

        if (!Boolean.TRUE.equals(sellableStock.getActive())) {
            throw new IllegalArgumentException("Sellable stock is inactive for item: " + item.getName());
        }
        if (!Boolean.TRUE.equals(sellableStock.getInfinite())) {
            throw new IllegalArgumentException("Sellable stock is not available for item: " + item.getName());
        }
    }

    /** Compatibility hook for operational-loss orchestration; losses do not reduce virtual stock. */
    @Transactional
    public void decreaseAfterLossIfConfigured(Item item, BigDecimal quantity) {
        if (item == null || quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) return;
        sellableStockRepository.findByItemId(item.getId()).ifPresent(stock -> {
            if (!Boolean.TRUE.equals(stock.getInfinite())) {
                // Physical loss is already recorded by StockService; virtual availability remains explicit.
            }
        });
    }
}
