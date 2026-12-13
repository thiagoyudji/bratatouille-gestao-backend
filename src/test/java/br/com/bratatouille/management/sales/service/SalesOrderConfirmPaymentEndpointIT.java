package br.com.bratatouille.management.sales.service;

import br.com.bratatouille.management.auth.dto.LoginRequest;
import br.com.bratatouille.management.auth.dto.RegisterCustomerRequest;
import br.com.bratatouille.management.auth.entity.AuthUser;
import br.com.bratatouille.management.auth.entity.UserRole;
import br.com.bratatouille.management.auth.repository.AuthUserRepository;
import br.com.bratatouille.management.customer.dto.CustomerProfileRequest;
import br.com.bratatouille.management.customer.entity.CustomerType;
import br.com.bratatouille.management.generated.model.SalesOrderCreateRequest;
import br.com.bratatouille.management.generated.model.SalesOrderItemRequest;
import br.com.bratatouille.management.generated.model.SalesOrderResponse;
import br.com.bratatouille.management.generated.model.SellableStockUpsertRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.sellableStock.service.SellableStockService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Transactional
class SalesOrderConfirmPaymentEndpointIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SalesOrderService salesOrderService;

    @Autowired
    private SellableStockService sellableStockService;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private AuthUserRepository authUserRepository;

    @Autowired
    private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;

    @Test
    void anonymousConfirmPaymentIsUnauthorized() throws Exception {
        SalesOrderResponse order = createPendingOrder("Pizza Endpoint Anonymous");

        mockMvc.perform(patch("/api/sales-orders/" + order.getId() + "/confirm-payment"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void customerConfirmPaymentIsForbidden() throws Exception {
        SalesOrderResponse order = createPendingOrder("Pizza Endpoint Customer");
        String customerToken = registerCustomerToken();

        mockMvc.perform(patch("/api/sales-orders/" + order.getId() + "/confirm-payment")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void employeeConfirmPaymentSucceeds() throws Exception {
        SalesOrderResponse order = createPendingOrder("Pizza Endpoint Employee");
        String employeeToken = dashboardToken("employee-confirm", UserRole.EMPLOYEE);

        mockMvc.perform(patch("/api/sales-orders/" + order.getId() + "/confirm-payment")
                        .header("Authorization", "Bearer " + employeeToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentStatus").value("APPROVED"))
                .andExpect(jsonPath("$.paymentProvider").value("MANUAL"))
                .andExpect(jsonPath("$.paidAt").isNotEmpty());
    }

    @Test
    void adminConfirmPaymentSucceedsAndSecondAttemptConflicts() throws Exception {
        SalesOrderResponse order = createPendingOrder("Pizza Endpoint Admin");
        String adminToken = dashboardToken("admin-confirm", UserRole.ADMIN);

        mockMvc.perform(patch("/api/sales-orders/" + order.getId() + "/confirm-payment")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentStatus").value("APPROVED"));

        mockMvc.perform(patch("/api/sales-orders/" + order.getId() + "/confirm-payment")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isConflict());
    }

    private SalesOrderResponse createPendingOrder(String itemName) {
        Item item = itemRepository.save(new Item(
                itemName,
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));

        SellableStockUpsertRequest sellableStockRequest = new SellableStockUpsertRequest();
        sellableStockRequest.setInfinite(true);
        sellableStockRequest.setActive(true);
        sellableStockService.upsert(item.getId(), sellableStockRequest);

        SalesOrderCreateRequest request = new SalesOrderCreateRequest();
        request.setSaleDate(LocalDate.of(2026, 9, 15));
        request.setCustomerName("Endpoint customer");

        SalesOrderItemRequest itemRequest = new SalesOrderItemRequest();
        itemRequest.setItemId(item.getId());
        itemRequest.setQuantity(new BigDecimal("1"));
        request.setItems(List.of(itemRequest));

        return salesOrderService.create(request);
    }

    // Users are created straight in the repository because the bootstrap
    // endpoint refuses to run once any user exists in the shared test
    // database (other ITs commit users), which made the token setup depend
    // on test class execution order.
    private String dashboardToken(String username, UserRole role) throws Exception {
        authUserRepository.save(new AuthUser(username, passwordEncoder.encode("secret123"), role));

        String body = mockMvc.perform(post("/api/auth/dashboard/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(username, "secret123"))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        return objectMapper.readTree(body).get("token").asText();
    }

    private String registerCustomerToken() throws Exception {
        CustomerProfileRequest profile = new CustomerProfileRequest(
                CustomerType.PF,
                "Endpoint Customer",
                "customer-confirm@example.com",
                "11999999999",
                List.of(new br.com.bratatouille.management.customer.dto.CustomerAddressRequest(
                        "home",
                        "01001000",
                        "Street",
                        "123",
                        "Center",
                        "SP",
                        "Sao Paulo",
                        null,
                        true
                ))
        );

        String body = mockMvc.perform(post("/api/auth/ecommerce/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new RegisterCustomerRequest("customer-confirm", "secret123", profile))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        return objectMapper.readTree(body).get("token").asText();
    }
}
