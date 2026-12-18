package br.com.bratatouille.management.sales.controller;

import br.com.bratatouille.management.auth.dto.BootstrapAdminRequest;
import br.com.bratatouille.management.auth.dto.CreateDashboardUserRequest;
import br.com.bratatouille.management.auth.dto.RegisterCustomerRequest;
import br.com.bratatouille.management.auth.entity.UserRole;
import br.com.bratatouille.management.customer.dto.CustomerAddressRequest;
import br.com.bratatouille.management.customer.dto.CustomerProfileRequest;
import br.com.bratatouille.management.customer.entity.CustomerProfile;
import br.com.bratatouille.management.customer.entity.CustomerType;
import br.com.bratatouille.management.customer.repository.CustomerProfileRepository;
import br.com.bratatouille.management.generated.model.SalesOrderCreateRequest;
import br.com.bratatouille.management.generated.model.SalesOrderItemRequest;
import br.com.bratatouille.management.generated.model.SalesOrderResponse;
import br.com.bratatouille.management.generated.model.SellableStockUpsertRequest;
import br.com.bratatouille.management.item.entity.Item;
import br.com.bratatouille.management.item.entity.ItemType;
import br.com.bratatouille.management.item.entity.UnitType;
import br.com.bratatouille.management.item.repository.ItemRepository;
import br.com.bratatouille.management.sales.entity.SalesOrder;
import br.com.bratatouille.management.sales.repository.SalesOrderRepository;
import br.com.bratatouille.management.sales.service.SalesOrderService;
import br.com.bratatouille.management.sellableStock.service.SellableStockService;
import br.com.bratatouille.management.stock.service.StockService;
import com.fasterxml.jackson.databind.JsonNode;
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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Transactional
class CustomerSalesOrderApiIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private SellableStockService sellableStockService;

    @Autowired
    private SalesOrderService salesOrderService;

    @Autowired
    private SalesOrderRepository salesOrderRepository;

    @Autowired
    private StockService stockService;

    @Autowired
    private CustomerProfileRepository customerProfileRepository;

    @Test
    void pfCustomerCreatesOrderWithCatalogPfPrices() throws Exception {
        // Bootstrap is first-user-only (409 once any user exists), so the
        // dashboard admin is created before any customer registration.
        String adminBody = mockMvc.perform(post("/api/auth/bootstrap/admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new BootstrapAdminRequest("admin-lista", "secret123"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String adminToken = objectMapper.readTree(adminBody).get("token").asText();

        String token = registerCustomer("pf-buyer", CustomerType.PF, "Maria PF", "maria@example.com");
        Item item = saveFinishedItem("Tapenade PF");
        upsertSellable(item.getId(), true, true);

        String body = mockMvc.perform(post("/api/customers/me/orders")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "note", "Primeiro pedido",
                                "items", List.of(Map.of("itemId", item.getId(), "quantity", 2))
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerType").value("PF"))
                .andExpect(jsonPath("$.customerName").value("Maria PF"))
                .andExpect(jsonPath("$.customerEmail").value("maria@example.com"))
                .andExpect(jsonPath("$.fulfillmentStatus").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.paymentStatus").value("PENDING"))
                .andReturn().getResponse().getContentAsString();

        JsonNode order = objectMapper.readTree(body);
        assertEquals(LocalDate.now().toString(), order.get("saleDate").asText());
        assertEquals(0, new BigDecimal("37.00").compareTo(order.get("totalAmount").decimalValue()));
        assertEquals(0, new BigDecimal("18.50").compareTo(order.get("items").get(0).get("unitPrice").decimalValue()));
        // No real stock seeded: the whole quantity is recorded as to-produce,
        // and the order is still accepted (the site sells make-to-order).
        assertEquals(0, BigDecimal.ZERO.compareTo(order.get("items").get(0).get("fulfilledQuantity").decimalValue()));
        assertEquals(0, new BigDecimal("2").compareTo(order.get("items").get(0).get("missingQuantity").decimalValue()));
        assertFalse(order.has("totalCost"), "customer view must not expose total cost");
        assertFalse(order.has("grossProfit"), "customer view must not expose gross profit");
        assertFalse(order.get("items").get(0).has("unitCost"), "customer view must not expose unit cost");

        long orderId = order.get("id").asLong();

        // Same book: the internal sales surface reads the very same order,
        // now stamped with the owning customer.
        SalesOrderResponse internal = salesOrderService.findById(orderId);
        assertEquals("Maria PF", internal.getCustomerName());
        SalesOrder entity = salesOrderRepository.findById(orderId).orElseThrow();
        assertNotNull(entity.getCustomer());
        assertEquals("maria@example.com", entity.getCustomer().getEmail());

        // And the ADMIN sales list over HTTP contains the store order.
        String listBody = mockMvc.perform(get("/api/sales-orders")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        boolean presentInAdminList = false;
        for (JsonNode listed : objectMapper.readTree(listBody)) {
            if (listed.get("id").asLong() == orderId) {
                presentInAdminList = true;
            }
        }
        assertTrue(presentInAdminList, "store order must appear in the ADMIN sales list");
    }

    @Test
    void pjCustomerCreatesOrderWithCatalogPjPrices() throws Exception {
        // PJ accounts are born only through the admin path (dashboard users).
        String token = createPjCustomerViaAdmin("pj-buyer", "Empresa PJ", "contato@empresa.com");
        Item item = saveFinishedItem("Tapenade PJ");
        upsertSellable(item.getId(), true, true);

        String body = mockMvc.perform(post("/api/customers/me/orders")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "items", List.of(Map.of("itemId", item.getId(), "quantity", 3))
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerType").value("PJ"))
                .andReturn().getResponse().getContentAsString();

        JsonNode order = objectMapper.readTree(body);
        assertEquals(0, new BigDecimal("24.90").compareTo(order.get("items").get(0).get("unitPrice").decimalValue()));
        assertEquals(0, new BigDecimal("74.70").compareTo(order.get("totalAmount").decimalValue()));
    }

    @Test
    void forgedIdentityAndPriceFieldsInPayloadAreIgnored() throws Exception {
        String token = registerCustomer("pf-victim", CustomerType.PF, "Nome Real", "real@example.com");
        Item item = saveFinishedItem("Tapenade Forged");
        upsertSellable(item.getId(), true, true);

        // A PF customer trying to pose as PJ (cheaper in this fixture would be
        // the reverse, but the point is the payload never wins) and to forge
        // name, e-mail, sale date and unit price: everything is ignored.
        String forgedJson = """
                {
                  "customerType": "PJ",
                  "customerName": "Forged Name",
                  "customerEmail": "forged@example.com",
                  "saleDate": "2020-01-01",
                  "items": [{"itemId": %d, "quantity": 1, "unitPrice": 0.01}]
                }
                """.formatted(item.getId());

        String body = mockMvc.perform(post("/api/customers/me/orders")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(forgedJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerType").value("PF"))
                .andExpect(jsonPath("$.customerName").value("Nome Real"))
                .andExpect(jsonPath("$.customerEmail").value("real@example.com"))
                .andReturn().getResponse().getContentAsString();

        JsonNode order = objectMapper.readTree(body);
        assertEquals(LocalDate.now().toString(), order.get("saleDate").asText());
        assertEquals(0, new BigDecimal("18.50").compareTo(order.get("items").get(0).get("unitPrice").decimalValue()));
    }

    @Test
    void orderWithinRealStockRecordsZeroToProduce() throws Exception {
        String token = registerCustomer("pf-stocked", CustomerType.PF, "Com Estoque", "estoque@example.com");
        Item item = saveFinishedItem("Tapenade Com Estoque Real");
        upsertSellable(item.getId(), true, true);
        stockService.adjustManually(item.getId(), new BigDecimal("5.000"));

        String body = mockMvc.perform(post("/api/customers/me/orders")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "items", List.of(Map.of("itemId", item.getId(), "quantity", 2))
                        ))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode orderItem = objectMapper.readTree(body).get("items").get(0);
        assertEquals(0, new BigDecimal("2").compareTo(orderItem.get("fulfilledQuantity").decimalValue()));
        assertEquals(0, BigDecimal.ZERO.compareTo(orderItem.get("missingQuantity").decimalValue()));

        // Creation records the split but does not move the real stock:
        // the decrement belongs to the manual approval step.
        assertEquals(0, new BigDecimal("5.000").compareTo(stockService.findAvailableQuantity(item)));
    }

    @Test
    void orderExceedingRealStockIsAcceptedWithToProduceRecorded() throws Exception {
        // Thiago's acceptance case: 20 ordered x 10 in real stock -> the order
        // is accepted, the projection covers 10 and flags 10 to produce.
        String token = registerCustomer("pf-make-to-order", CustomerType.PF, "Sob Encomenda", "encomenda@example.com");
        Item item = saveFinishedItem("Tapenade Sob Encomenda");
        upsertSellable(item.getId(), true, true);
        stockService.adjustManually(item.getId(), new BigDecimal("10.000"));

        String body = mockMvc.perform(post("/api/customers/me/orders")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "items", List.of(Map.of("itemId", item.getId(), "quantity", 20))
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fulfillmentStatus").value("PENDING_APPROVAL"))
                .andReturn().getResponse().getContentAsString();

        JsonNode order = objectMapper.readTree(body);
        JsonNode orderItem = order.get("items").get(0);
        assertEquals(0, new BigDecimal("10").compareTo(orderItem.get("fulfilledQuantity").decimalValue()));
        assertEquals(0, new BigDecimal("10").compareTo(orderItem.get("missingQuantity").decimalValue()));

        // The split is on the shared book: the internal view sees it too.
        SalesOrderResponse internal = salesOrderService.findById(order.get("id").asLong());
        assertEquals(0, new BigDecimal("10").compareTo(internal.getItems().get(0).getFulfilledQuantity()));
        assertEquals(0, new BigDecimal("10").compareTo(internal.getItems().get(0).getMissingQuantity()));

        // Real stock untouched at creation.
        assertEquals(0, new BigDecimal("10.000").compareTo(stockService.findAvailableQuantity(item)));
    }

    @Test
    void createOrderRejectsInactiveSellableStock() throws Exception {
        String token = registerCustomer("pf-inactive", CustomerType.PF, "Inativo", "inativo@example.com");
        Item item = saveFinishedItem("Tapenade Inativa");
        upsertSellable(item.getId(), true, false);

        mockMvc.perform(post("/api/customers/me/orders")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "items", List.of(Map.of("itemId", item.getId(), "quantity", 1))
                        ))))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void createOrderRejectsFiniteSellableStock() throws Exception {
        String token = registerCustomer("pf-finite", CustomerType.PF, "Finito", "finito@example.com");
        Item item = saveFinishedItem("Tapenade Finita");
        upsertSellable(item.getId(), false, true);

        mockMvc.perform(post("/api/customers/me/orders")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "items", List.of(Map.of("itemId", item.getId(), "quantity", 1))
                        ))))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void createOrderRejectsItemWithoutSellableStock() throws Exception {
        String token = registerCustomer("pf-nostock", CustomerType.PF, "Sem Estoque", "sem@example.com");
        Item item = saveFinishedItem("Tapenade Sem Sellable");

        mockMvc.perform(post("/api/customers/me/orders")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "items", List.of(Map.of("itemId", item.getId(), "quantity", 1))
                        ))))
                .andExpect(status().isNotFound());
    }

    @Test
    void customerListsAndReadsOnlyOwnOrders() throws Exception {
        Item item = saveFinishedItem("Tapenade Compartilhada");
        upsertSellable(item.getId(), true, true);

        String tokenA = registerCustomer("buyer-a", CustomerType.PF, "Buyer A", "a@example.com");
        String tokenB = registerCustomer("buyer-b", CustomerType.PF, "Buyer B", "b@example.com");

        long orderA = createOrderViaApi(tokenA, item.getId());
        long orderB = createOrderViaApi(tokenB, item.getId());

        String listBody = mockMvc.perform(get("/api/customers/me/orders")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode list = objectMapper.readTree(listBody);
        assertEquals(1, list.size());
        assertEquals(orderA, list.get(0).get("id").asLong());

        mockMvc.perform(get("/api/customers/me/orders/" + orderA)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(orderA));

        // Another customer's order is indistinguishable from a missing one.
        mockMvc.perform(get("/api/customers/me/orders/" + orderB)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNotFound());
    }

    @Test
    void internalOrderDoesNotAppearInCustomerOrders() throws Exception {
        Item item = saveFinishedItem("Tapenade Interna");
        upsertSellable(item.getId(), true, true);

        SalesOrderCreateRequest internalRequest = new SalesOrderCreateRequest();
        internalRequest.setSaleDate(LocalDate.now());
        internalRequest.setCustomerName("Dashboard sale");
        SalesOrderItemRequest itemRequest = new SalesOrderItemRequest();
        itemRequest.setItemId(item.getId());
        itemRequest.setQuantity(new BigDecimal("1"));
        internalRequest.setItems(List.of(itemRequest));
        SalesOrderResponse internal = salesOrderService.create(internalRequest);

        String token = registerCustomer("pf-late", CustomerType.PF, "Tardio", "tarde@example.com");

        String listBody = mockMvc.perform(get("/api/customers/me/orders")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertEquals(0, objectMapper.readTree(listBody).size());

        mockMvc.perform(get("/api/customers/me/orders/" + internal.getId())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    @Test
    void anonymousAccessIsRejected() throws Exception {
        mockMvc.perform(get("/api/customers/me/orders"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/customers/me/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\": [{\"itemId\": 1, \"quantity\": 1}]}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void dashboardAdminCannotUseCustomerOrderSurface() throws Exception {
        String adminBody = mockMvc.perform(post("/api/auth/bootstrap/admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new BootstrapAdminRequest("admin-orders", "secret123"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String adminToken = objectMapper.readTree(adminBody).get("token").asText();

        mockMvc.perform(get("/api/customers/me/orders")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/customers/me/orders")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\": [{\"itemId\": 1, \"quantity\": 1}]}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void publicRegistrationCannotCreatePjProfile() throws Exception {
        // Public self-registration is PF-only: asking for PJ is refused.
        mockMvc.perform(post("/api/auth/ecommerce/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterCustomerRequest(
                                "would-be-pj",
                                "secret123",
                                new CustomerProfileRequest(
                                        CustomerType.PJ,
                                        "Quase PJ",
                                        "quase@example.com",
                                        "11999999999",
                                        List.of(sampleAddress())
                                )
                        ))))
                .andExpect(status().isBadRequest());

        assertTrue(customerProfileRepository.findAllByEmail("quase@example.com").isEmpty());
    }

    @Test
    void guestCreatesOrderWithPfPricesAndBasicRegistration() throws Exception {
        Item item = saveFinishedItem("Tapenade Visitante");
        upsertSellable(item.getId(), true, true);

        String body = mockMvc.perform(post("/api/customers/guest/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "customerName", "Maria Visitante",
                                "customerEmail", "visitante@example.com",
                                "customerPhone", "11988887777",
                                "items", List.of(Map.of("itemId", item.getId(), "quantity", 2))
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerType").value("GUEST"))
                .andExpect(jsonPath("$.customerName").value("Maria Visitante"))
                .andExpect(jsonPath("$.fulfillmentStatus").value("PENDING_APPROVAL"))
                .andReturn().getResponse().getContentAsString();

        JsonNode order = objectMapper.readTree(body);
        // Guests always pay PF prices, computed from the catalog.
        assertEquals(0, new BigDecimal("18.50").compareTo(order.get("items").get(0).get("unitPrice").decimalValue()));
        assertEquals(0, new BigDecimal("37.00").compareTo(order.get("totalAmount").decimalValue()));
        // No real stock: projected split marks everything as to-produce.
        assertEquals(0, BigDecimal.ZERO.compareTo(order.get("items").get(0).get("fulfilledQuantity").decimalValue()));
        assertEquals(0, new BigDecimal("2").compareTo(order.get("items").get(0).get("missingQuantity").decimalValue()));

        // The basic registration: a PF profile with NO login user attached.
        SalesOrder entity = salesOrderRepository.findById(order.get("id").asLong()).orElseThrow();
        assertNotNull(entity.getCustomer());
        assertEquals(CustomerType.PF, entity.getCustomer().getCustomerType());
        assertTrue(entity.getCustomer().isBasicRegistration());
        assertEquals("visitante@example.com", entity.getCustomer().getEmail());
    }

    @Test
    void guestOrderWithRegisteredEmailDoesNotAttachExistingAccount() throws Exception {
        Item item = saveFinishedItem("Tapenade Colisao");
        upsertSellable(item.getId(), true, true);
        String accountToken = registerCustomer("dona-da-conta", CustomerType.PF, "Dona da Conta", "dona@example.com");

        String body = mockMvc.perform(post("/api/customers/guest/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "customerName", "Outra Pessoa",
                                "customerEmail", "dona@example.com",
                                "items", List.of(Map.of("itemId", item.getId(), "quantity", 1))
                        ))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        long guestOrderId = objectMapper.readTree(body).get("id").asLong();

        // The order exists in the book but is linked to NO profile...
        SalesOrder entity = salesOrderRepository.findById(guestOrderId).orElseThrow();
        assertNull(entity.getCustomer());

        // ...no basic record was created for that e-mail (only the account's
        // own profile exists)...
        List<CustomerProfile> byEmail = customerProfileRepository.findAllByEmail("dona@example.com");
        assertEquals(1, byEmail.size());
        assertFalse(byEmail.get(0).isBasicRegistration());

        // ...and the account owner does not see the guest order as hers.
        String listBody = mockMvc.perform(get("/api/customers/me/orders")
                        .header("Authorization", "Bearer " + accountToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertEquals(0, objectMapper.readTree(listBody).size());
    }

    @Test
    void guestOrdersReuseTheSameBasicRegistration() throws Exception {
        Item item = saveFinishedItem("Tapenade Repetida");
        upsertSellable(item.getId(), true, true);

        long first = createGuestOrderViaApi("repete@example.com", item.getId());
        long second = createGuestOrderViaApi("repete@example.com", item.getId());

        SalesOrder firstOrder = salesOrderRepository.findById(first).orElseThrow();
        SalesOrder secondOrder = salesOrderRepository.findById(second).orElseThrow();
        assertNotNull(firstOrder.getCustomer());
        assertEquals(firstOrder.getCustomer().getId(), secondOrder.getCustomer().getId());
        assertEquals(1, customerProfileRepository.findAllByEmail("repete@example.com").size());
    }

    @Test
    void guestOrderRequiresBasicData() throws Exception {
        Item item = saveFinishedItem("Tapenade Sem Email");
        upsertSellable(item.getId(), true, true);

        mockMvc.perform(post("/api/customers/guest/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "customerName", "Sem Email",
                                "items", List.of(Map.of("itemId", item.getId(), "quantity", 1))
                        ))))
                // Missing required contract field (customerEmail): bean
                // validation answers 400, the codebase-wide convention in
                // ApiExceptionHandler (422 is for domain rejections).
                .andExpect(status().isBadRequest());
    }

    private long createGuestOrderViaApi(String email, Long itemId) throws Exception {
        String body = mockMvc.perform(post("/api/customers/guest/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "customerName", "Comprador Guest",
                                "customerEmail", email,
                                "items", List.of(Map.of("itemId", itemId, "quantity", 1))
                        ))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("id").asLong();
    }

    private String createPjCustomerViaAdmin(String username, String fullName, String email) throws Exception {
        String adminBody = mockMvc.perform(post("/api/auth/bootstrap/admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new BootstrapAdminRequest("admin-pj", "secret123"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String adminToken = objectMapper.readTree(adminBody).get("token").asText();

        String body = mockMvc.perform(post("/api/auth/dashboard/users")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateDashboardUserRequest(
                                username,
                                "secret123",
                                UserRole.CUSTOMER,
                                new CustomerProfileRequest(
                                        CustomerType.PJ,
                                        fullName,
                                        email,
                                        "1133334444",
                                        List.of(sampleAddress())
                                )
                        ))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("token").asText();
    }

    private CustomerAddressRequest sampleAddress() {
        return new CustomerAddressRequest(
                "home",
                "01001000",
                "Street",
                "123",
                "Center",
                "SP",
                "Sao Paulo",
                null,
                true
        );
    }

    private long createOrderViaApi(String token, Long itemId) throws Exception {
        String body = mockMvc.perform(post("/api/customers/me/orders")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "items", List.of(Map.of("itemId", itemId, "quantity", 1))
                        ))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("id").asLong();
    }

    private String registerCustomer(String username, CustomerType type, String fullName, String email) throws Exception {
        String body = mockMvc.perform(post("/api/auth/ecommerce/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterCustomerRequest(
                                username,
                                "secret123",
                                new CustomerProfileRequest(
                                        type,
                                        fullName,
                                        email,
                                        "11999999999",
                                        List.of(new CustomerAddressRequest(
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
                                )
                        ))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("token").asText();
    }

    private Item saveFinishedItem(String name) {
        return itemRepository.save(new Item(
                name,
                ItemType.FINISHED_PRODUCT,
                UnitType.UN,
                new BigDecimal("10.000"),
                new BigDecimal("5.000"),
                new BigDecimal("18.50"),
                new BigDecimal("24.90")
        ));
    }

    private void upsertSellable(Long itemId, boolean infinite, boolean active) {
        SellableStockUpsertRequest request = new SellableStockUpsertRequest();
        request.setInfinite(infinite);
        request.setActive(active);
        sellableStockService.upsert(itemId, request);
    }
}
