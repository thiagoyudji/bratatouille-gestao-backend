package br.com.bratatouille.management.lot.mapper;

import br.com.bratatouille.management.common.util.MoneyUtils;
import br.com.bratatouille.management.generated.model.LotExpiryResponse;
import br.com.bratatouille.management.generated.model.LotResponse;
import br.com.bratatouille.management.common.mapper.ApiResponseMapperSupport;
import br.com.bratatouille.management.lot.entity.Lot;
import br.com.bratatouille.management.stockLot.entity.StockLot;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;


@Component
public class LotMapper {

    public LotResponse toResponse(Lot lot) {
        LotResponse response = new LotResponse();

        response.setId(lot.getId());
        response.setProductionId(lot.getProduction().getId());
        response.setItemId(lot.getItem().getId());
        response.setItemName(lot.getItem().getName());
        response.setProductionDate(lot.getProductionDate());
        response.setExpirationDate(lot.getExpirationDate());
        response.setQuantity(lot.getQuantity());
        response.setCreatedAt(ApiResponseMapperSupport.toUtc(lot.getCreatedAt()));

        return response;
    }

    /**
     * Expiry view of a production lot: the validity data comes from the lot,
     * the quantity still on hand and its real cost come from the production's
     * stock lot (PR-B), and the incomplete-cost flag comes from the production
     * itself - an incomplete cost is shown as a floor, never disguised.
     */
    public LotExpiryResponse toExpiryResponse(Lot lot, StockLot stockLot, LocalDate referenceDate) {
        LotExpiryResponse response = new LotExpiryResponse();

        response.setLotId(lot.getId());
        response.setProductionId(lot.getProduction().getId());
        response.setItemId(lot.getItem().getId());
        response.setItemName(lot.getItem().getName());
        response.setProductionDate(lot.getProductionDate());
        response.setExpirationDate(lot.getExpirationDate());
        response.setDaysRemaining(ChronoUnit.DAYS.between(referenceDate, lot.getExpirationDate()));
        response.setExpired(lot.getExpirationDate().isBefore(referenceDate));
        response.setProducedQuantity(lot.getQuantity());
        response.setQuantityOnHand(stockLot.getRemainingQuantity());
        response.setUnitCost(stockLot.getUnitPrice());
        response.setTotalCostValue(MoneyUtils.normalize(stockLot.remainingValue()));
        response.setCostIncomplete(lot.getProduction().isCostIncomplete());

        return response;
    }
}