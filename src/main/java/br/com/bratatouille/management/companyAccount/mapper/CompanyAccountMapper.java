package br.com.bratatouille.management.companyAccount.mapper;

import br.com.bratatouille.management.common.mapper.ApiResponseMapperSupport;
import br.com.bratatouille.management.companyAccount.domain.CompanyAccountSummaryData;
import br.com.bratatouille.management.companyAccount.entity.CompanyAccountMovement;
import br.com.bratatouille.management.generated.model.CompanyAccountMovementResponse;
import br.com.bratatouille.management.generated.model.CompanyAccountResponse;
import org.springframework.stereotype.Component;

@Component
public class CompanyAccountMapper {

    public CompanyAccountResponse toSummaryResponse(CompanyAccountSummaryData summary) {
        CompanyAccountResponse response = new CompanyAccountResponse();

        response.setBalance(summary.balance());
        response.setOpeningBalancePosted(summary.openingBalancePosted());
        response.setCurrentMonth(summary.currentMonth().toString());
        response.setCurrentMonthTotalEntries(summary.currentMonthTotalEntries());
        response.setCurrentMonthTotalExits(summary.currentMonthTotalExits());

        return response;
    }

    public CompanyAccountMovementResponse toMovementResponse(CompanyAccountMovement movement) {
        CompanyAccountMovementResponse response = new CompanyAccountMovementResponse();

        response.setId(movement.getId());
        response.setMovementDate(movement.getMovementDate());
        response.setDirection(CompanyAccountMovementResponse.DirectionEnum.valueOf(movement.getDirection().name()));
        response.setOrigin(CompanyAccountMovementResponse.OriginEnum.valueOf(movement.getOrigin().name()));
        response.setAmount(movement.getAmount());
        response.setReferenceType(movement.getReferenceType());
        response.setReferenceId(movement.getReferenceId());
        response.setDescription(movement.getDescription());
        response.setBalanceAfter(movement.getBalanceAfter());
        response.setCreatedAt(ApiResponseMapperSupport.toUtc(movement.getCreatedAt()));

        return response;
    }
}
