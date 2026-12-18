package br.com.bratatouille.management.sales.controller;

import br.com.bratatouille.management.auth.dto.LoginRequest;
import br.com.bratatouille.management.auth.entity.AuthUser;
import br.com.bratatouille.management.auth.entity.UserRole;
import br.com.bratatouille.management.auth.repository.AuthUserRepository;
import br.com.bratatouille.management.generated.model.SalesOrderCreateRequest;
import br.com.bratatouille.management.generated.model.SalesOrderItemRequest;
import br.com.bratatouille.management.generated.model.SalesOrderResponse;
import br.com.bratatouille.management.generated.model.SellableStockUpsertRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.sales.repository.SalesOrderRepository;
import br.com.bratatouille.management.sales.service.SalesOrderService;
import br.com.bratatouille.management.sellableStock.repository.SellableStockRepository;
import br.com.bratatouille.management.sellableStock.service.SellableStockService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.fail;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Regression for the production LazyInitializationException on the sales read
 * path (2026-12-18): SalesOrder.items is LAZY, open-in-view is off and the read
 * service methods used to run without a transaction, so the mapper touched the
 * collection with no session open and every GET /api/sales-orders answered 500
 * as soon as a real sale existed.
 *
 * This class deliberately has NO @Transactional: a test-managed transaction
 * would keep a session bound to the thread and mask the bug, exactly like the
 * existing @Transactional service ITs did. Setup goes through the services
 * (each commits on its own), the reads go through MockMvc (the real request
 * cycle), and the created rows are removed in @AfterEach.
 */
@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class SalesOrderReadApiIT {

    private static final String USERNAME = "salesreadadmin";
    private static final String PASSWORD = "secret123";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AuthUserRepository authUserRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private SellableStockService sellableStockService;

    @Autowired
    private SellableStockRepository sellableStockRepository;

    @Autowired
    private SalesOrderService salesOrderService;

    @Autowired
    private SalesOrderRepository salesOrderRepository;

    private Long createdOrderId;
    private Long createdItemId;

    @AfterEach
    void cleanup() {
        if (createdOrderId != null) {
            salesOrderRepository.deleteById(createdOrderId);
        }
        if (createdItemId != null) {
            sellableStockRepository.findByItemId(createdItemId)
                    .ifPresent(sellableStockRepository::delete);
            itemRepository.deleteById(createdItemId);
        }
        authUserRepository.findByUsername(USERNAME)
                .ifPresent(authUserRepository::delete);
    }

    @Test
    void approvedSaleCanBeReadBackThroughTheApi() throws Exception {
        String token = createAdminAndLogin();

        Item item = itemRepository.save(new Item(
                "Read Path Regression Pot",
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));
        createdItemId = item.getId();

        SellableStockUpsertRequest sellableStockRequest = new SellableStockUpsertRequest();
        sellableStockRequest.setInfinite(true);
        sellableStockRequest.setActive(true);
        sellableStockService.upsert(item.getId(), sellableStockRequest);

        SalesOrderItemRequest itemRequest = new SalesOrderItemRequest();
        itemRequest.setItemId(item.getId());
        itemRequest.setQuantity(new BigDecimal("2"));

        SalesOrderCreateRequest request = new SalesOrderCreateRequest();
        request.setSaleDate(LocalDate.of(2026, 8, 4));
        request.setCustomerName("Read path customer");
        request.setItems(List.of(itemRequest));

        SalesOrderResponse created = salesOrderService.create(request);
        createdOrderId = created.getId();
        assertNotNull(createdOrderId);

        salesOrderService.approve(createdOrderId);

        mockMvc.perform(get("/api/sales-orders/{id}", createdOrderId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(createdOrderId))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].itemId").value(item.getId()))
                .andExpect(jsonPath("$.items[0].quantity").value(2));

        String listBody = mockMvc.perform(get("/api/sales-orders")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode mine = null;
        for (JsonNode order : objectMapper.readTree(listBody)) {
            if (order.get("id").asLong() == createdOrderId) {
                mine = order;
                break;
            }
        }
        if (mine == null) {
            fail("created sales order " + createdOrderId + " not present in GET /api/sales-orders");
        }
        assertEquals(1, mine.get("items").size());
        assertEquals(item.getId().longValue(), mine.get("items").get(0).get("itemId").asLong());
    }

    private String createAdminAndLogin() throws Exception {
        authUserRepository.save(new AuthUser(
                USERNAME,
                passwordEncoder.encode(PASSWORD),
                UserRole.ADMIN
        ));

        String responseBody = mockMvc.perform(post("/api/auth/dashboard/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(USERNAME, PASSWORD))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        return objectMapper.readTree(responseBody).get("token").asText();
    }
}
