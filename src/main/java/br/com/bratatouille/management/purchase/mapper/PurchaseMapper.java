package br.com.bratatouille.management.purchase.mapper;

import br.com.bratatouille.management.generated.model.PendingReimbursementResponse;
import br.com.bratatouille.management.generated.model.PurchaseItemResponse;
import br.com.bratatouille.management.generated.model.PurchaseReimbursementResponse;
import br.com.bratatouille.management.generated.model.PurchaseResponse;
import br.com.bratatouille.management.generated.model.PurchaseSplitResponse;
import br.com.bratatouille.management.common.mapper.ApiResponseMapperSupport;
import br.com.bratatouille.management.purchase.entity.Purchase;
import br.com.bratatouille.management.purchase.entity.PurchaseItem;
import br.com.bratatouille.management.purchase.entity.PurchaseReimbursement;
import br.com.bratatouille.management.purchase.entity.PurchaseSplit;
import org.springframework.stereotype.Component;

@Component
public class PurchaseMapper {

    public PurchaseResponse toResponse(Purchase purchase) {
        PurchaseResponse response = new PurchaseResponse();

        response.setId(purchase.getId());
        response.setPurchaseDate(purchase.getPurchaseDate());
        response.setPayerType(PurchaseResponse.PayerTypeEnum.fromValue(purchase.getPayerType().name()));
        if (purchase.getPaidBy() != null) {
            response.setPaidByPartnerId(purchase.getPaidBy().getId());
            response.setPaidByPartnerName(purchase.getPaidBy().getName());
        }
        response.setTotalAmount(purchase.getTotalAmount());
        response.setNote(purchase.getNote());
        response.setCreatedAt(ApiResponseMapperSupport.toUtc(purchase.getCreatedAt()));
        response.setSupplier(purchase.getSupplier());
        response.setItems(
                purchase.getItems()
                        .stream()
                        .map(this::toItemResponse)
                        .toList()
        );

        response.setSplits(
                purchase.getSplits()
                        .stream()
                        .map(this::toSplitResponse)
                        .toList()
        );

        if (purchase.getReimbursementStatus() != null) {
            response.setReimbursementStatus(PurchaseResponse.ReimbursementStatusEnum
                    .fromValue(purchase.getReimbursementStatus().name()));
        }
        response.setReimbursedAmount(purchase.getReimbursedAmount());
        response.setPendingReimbursementAmount(purchase.getPendingReimbursementAmount());
        response.setReimbursements(
                purchase.getReimbursements()
                        .stream()
                        .map(this::toReimbursementResponse)
                        .toList()
        );
        if (purchase.getConvertedAt() != null) {
            response.setConvertedAt(ApiResponseMapperSupport.toUtc(purchase.getConvertedAt()));
        }
        if (purchase.getConvertedBy() != null) {
            response.setConvertedByPartnerId(purchase.getConvertedBy().getId());
            response.setConvertedByPartnerName(purchase.getConvertedBy().getName());
        }

        return response;
    }

    public PurchaseReimbursementResponse toReimbursementResponse(PurchaseReimbursement reimbursement) {
        PurchaseReimbursementResponse response = new PurchaseReimbursementResponse();

        response.setId(reimbursement.getId());
        response.setReimbursementDate(reimbursement.getReimbursementDate());
        response.setAmount(reimbursement.getAmount());

        return response;
    }

    public PendingReimbursementResponse toPendingReimbursementResponse(Purchase purchase) {
        PendingReimbursementResponse response = new PendingReimbursementResponse();

        response.setPurchaseId(purchase.getId());
        if (purchase.getPaidBy() != null) {
            response.setPartnerId(purchase.getPaidBy().getId());
            response.setPartnerName(purchase.getPaidBy().getName());
        }
        response.setPurchaseDate(purchase.getPurchaseDate());
        response.setSupplier(purchase.getSupplier());
        response.setTotalAmount(purchase.getTotalAmount());
        response.setReimbursedAmount(purchase.getReimbursedAmount());
        response.setPendingAmount(purchase.getPendingReimbursementAmount());

        return response;
    }

    public PurchaseItemResponse toItemResponse(PurchaseItem item) {
        PurchaseItemResponse response = new PurchaseItemResponse();

        response.setId(item.getId());
        response.setItemId(item.getItem().getId());
        response.setItemName(item.getItem().getName());
        response.setQuantity(item.getQuantity());
        response.setUnit(PurchaseItemResponse.UnitEnum.valueOf((item.getUnit().toString())));
        response.setTotalValue(item.getTotalValue());

        return response;
    }

    public PurchaseSplitResponse toSplitResponse(PurchaseSplit split) {
        PurchaseSplitResponse response = new PurchaseSplitResponse();
        response.setPercentage(split.getPercentage());
        response.setId(split.getId());
        response.setPartnerId(split.getPartner().getId());
        response.setPartnerName(split.getPartner().getName());
        response.setOwedAmount(split.getOwedAmount());

        return response;
    }
}
