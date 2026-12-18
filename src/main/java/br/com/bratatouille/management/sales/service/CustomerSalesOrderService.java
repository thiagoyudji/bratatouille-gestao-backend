package br.com.bratatouille.management.sales.service;

import br.com.bratatouille.management.customer.entity.CustomerAddress;
import br.com.bratatouille.management.customer.entity.CustomerProfile;
import br.com.bratatouille.management.customer.repository.CustomerProfileRepository;
import br.com.bratatouille.management.generated.model.CustomerSalesOrderCreateRequest;
import br.com.bratatouille.management.generated.model.CustomerSalesOrderResponse;
import br.com.bratatouille.management.generated.model.GuestSalesOrderCreateRequest;
import br.com.bratatouille.management.generated.model.SalesOrderCreateRequest;
import br.com.bratatouille.management.generated.model.SalesOrderCustomerAddress;
import br.com.bratatouille.management.generated.model.SalesOrderCustomerType;
import br.com.bratatouille.management.generated.model.SalesOrderResponse;
import br.com.bratatouille.management.sales.entity.SalesOrder;
import br.com.bratatouille.management.sales.entity.SalesOrderItem;
import br.com.bratatouille.management.sales.mapper.SalesOrderMapper;
import br.com.bratatouille.management.sales.repository.SalesOrderRepository;
import br.com.bratatouille.management.stock.service.StockService;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * Customer-facing order surface of the store ("/api/customers/me/orders").
 *
 * The authenticated customer is the only source of identity: type (PF/PJ),
 * name, e-mail and phone are copied from the customer profile, the sale date
 * is today and prices are computed by the regular sales creation path from
 * the catalog - the request carries items, an optional delivery address and
 * a note only. Creation delegates to {@link SalesOrderService} with the
 * profile stamped as owner, so a store order is the same aggregate, in the
 * same book, under the same invariants as a dashboard sale; only the view
 * differs (no cost/margin fields leave through this surface).
 *
 * Ownership is enforced on every read by filtering on the owning profile:
 * an order of another customer answers "not found", exactly like the
 * internal find-by-id convention, so existence is never leaked.
 *
 * Stock seam (site orders only): a store order consumes the SELLABLE (fake)
 * stock - that is the gate applied by the shared creation path - and may
 * legitimately exceed the REAL stock, because the store sells make-to-order.
 * At creation, each item records the PROJECTED real x fake split: how much of
 * the ordered quantity is covered by the real stock available at that moment
 * (fulfilledQuantity) and how much is left to produce (missingQuantity). The
 * split at creation is a projection only - creation never refuses for lack
 * of real stock and never moves real stock. The real draw-down is realized
 * where it already lives, in the partners' manual approval step, which
 * recomputes the split against the stock of that moment and decrements what
 * exists; the excess stays flagged as production need.
 *
 * Guest checkout ("/api/customers/guest/orders", no login): the buyer sends
 * the cart plus basic data (name, e-mail, optional phone, delivery address).
 * The order is born GUEST, priced as PF from the catalog. The data is
 * captured into a BASIC customer record - a PF profile with no login user
 * attached, so it cannot authenticate and grants access to nothing - and the
 * order is linked to that record. Collision rule: if the e-mail already
 * belongs to a registered customer account, the order is created UNLINKED
 * (snapshot data only); nothing is attached to, read from or exposed from
 * the existing account. No credentials are ever created on this path.
 */
@Service
public class CustomerSalesOrderService {

    private final CustomerProfileRepository customerProfileRepository;
    private final SalesOrderService salesOrderService;
    private final SalesOrderRepository salesOrderRepository;
    private final SalesOrderMapper salesOrderMapper;
    private final StockService stockService;

    public CustomerSalesOrderService(
            CustomerProfileRepository customerProfileRepository,
            SalesOrderService salesOrderService,
            SalesOrderRepository salesOrderRepository,
            SalesOrderMapper salesOrderMapper,
            StockService stockService
    ) {
        this.customerProfileRepository = customerProfileRepository;
        this.salesOrderService = salesOrderService;
        this.salesOrderRepository = salesOrderRepository;
        this.salesOrderMapper = salesOrderMapper;
        this.stockService = stockService;
    }

    @Transactional
    public CustomerSalesOrderResponse create(CustomerSalesOrderCreateRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("request body is required");
        }

        CustomerProfile profile = findCurrentProfile();

        SalesOrderCreateRequest internalRequest = new SalesOrderCreateRequest();
        internalRequest.setSaleDate(LocalDate.now());
        internalRequest.setCustomerType(SalesOrderCustomerType.valueOf(profile.getCustomerType().name()));
        internalRequest.setCustomerName(profile.getFullName());
        internalRequest.setCustomerEmail(profile.getEmail());
        internalRequest.setCustomerPhone(profile.getPhone());
        internalRequest.setDeliveryAddress(request.getDeliveryAddress());
        internalRequest.setNote(request.getNote());
        internalRequest.setItems(request.getItems());

        return createOrder(internalRequest, profile);
    }

    @Transactional
    public CustomerSalesOrderResponse createGuest(GuestSalesOrderCreateRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("request body is required");
        }

        if (request.getCustomerName() == null || request.getCustomerName().isBlank()) {
            throw new IllegalArgumentException("customerName is required");
        }

        if (request.getCustomerEmail() == null || request.getCustomerEmail().isBlank()) {
            throw new IllegalArgumentException("customerEmail is required");
        }

        if (request.getItems() == null || request.getItems().isEmpty()) {
            throw new IllegalArgumentException("items are required");
        }

        CustomerProfile basicProfile = resolveBasicProfile(request);

        SalesOrderCreateRequest internalRequest = new SalesOrderCreateRequest();
        internalRequest.setSaleDate(LocalDate.now());
        internalRequest.setCustomerType(SalesOrderCustomerType.GUEST);
        internalRequest.setCustomerName(request.getCustomerName());
        internalRequest.setCustomerEmail(request.getCustomerEmail());
        internalRequest.setCustomerPhone(request.getCustomerPhone());
        internalRequest.setDeliveryAddress(request.getDeliveryAddress());
        internalRequest.setNote(request.getNote());
        internalRequest.setItems(request.getItems());

        return createOrder(internalRequest, basicProfile);
    }

    private CustomerSalesOrderResponse createOrder(SalesOrderCreateRequest internalRequest, CustomerProfile owner) {
        SalesOrderResponse created = salesOrderService.create(internalRequest, owner);

        SalesOrder salesOrder = salesOrderRepository.findById(created.getId())
                .orElseThrow(() -> new NoSuchElementException("Sales order not found"));

        recordRealStockSplit(salesOrder);

        return salesOrderMapper.toCustomerResponse(salesOrder);
    }

    /**
     * Finds or creates the BASIC record for a guest buyer, keyed by e-mail.
     * Returns null - order unlinked - when the e-mail already belongs to a
     * registered account: a guest checkout never attaches to, reads from or
     * exposes an existing account.
     */
    private CustomerProfile resolveBasicProfile(GuestSalesOrderCreateRequest request) {
        List<CustomerProfile> byEmail = customerProfileRepository.findAllByEmail(request.getCustomerEmail());

        boolean belongsToRegisteredAccount = byEmail.stream().anyMatch(profile -> !profile.isBasicRegistration());
        if (belongsToRegisteredAccount) {
            return null;
        }

        return byEmail.stream()
                .filter(CustomerProfile::isBasicRegistration)
                .findFirst()
                .orElseGet(() -> customerProfileRepository.save(CustomerProfile.createBasic(
                        request.getCustomerName(),
                        request.getCustomerEmail(),
                        request.getCustomerPhone(),
                        toCustomerAddresses(request.getDeliveryAddress())
                )));
    }

    private List<CustomerAddress> toCustomerAddresses(SalesOrderCustomerAddress deliveryAddress) {
        if (deliveryAddress == null) {
            return List.of();
        }

        return List.of(new CustomerAddress(
                deliveryAddress.getLabel(),
                deliveryAddress.getZipCode(),
                deliveryAddress.getStreet(),
                deliveryAddress.getNumber(),
                deliveryAddress.getNeighborhood(),
                deliveryAddress.getState(),
                deliveryAddress.getCity(),
                deliveryAddress.getComplement(),
                true
        ));
    }

    /**
     * Records, per item, the PROJECTED split between the quantity covered by
     * the real stock available now and the quantity left to produce.
     * Projection only: no real stock is moved here - the approval step
     * recomputes the split and decrements what exists, under the existing
     * internal flow.
     */
    private void recordRealStockSplit(SalesOrder salesOrder) {
        for (SalesOrderItem orderItem : salesOrder.getItems()) {
            BigDecimal available = stockService.findAvailableQuantity(orderItem.getItem());
            BigDecimal coveredByRealStock = available.min(orderItem.getQuantity());
            BigDecimal toProduce = orderItem.getQuantity().subtract(coveredByRealStock);
            orderItem.recordFulfillment(coveredByRealStock, toProduce);
        }
    }

    @Transactional(readOnly = true)
    public List<CustomerSalesOrderResponse> findMine() {
        CustomerProfile profile = findCurrentProfile();

        return salesOrderRepository.findByCustomer_IdOrderByIdDesc(profile.getId())
                .stream()
                .map(salesOrderMapper::toCustomerResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public CustomerSalesOrderResponse findMineById(Long id) {
        CustomerProfile profile = findCurrentProfile();

        SalesOrder salesOrder = salesOrderRepository.findByIdAndCustomer_Id(id, profile.getId())
                .orElseThrow(() -> new NoSuchElementException("Sales order not found"));

        return salesOrderMapper.toCustomerResponse(salesOrder);
    }

    private CustomerProfile findCurrentProfile() {
        return customerProfileRepository.findByAuthUserUsername(currentUsername())
                .orElseThrow(() -> new NoSuchElementException("Customer profile not found"));
    }

    private String currentUsername() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            throw new IllegalStateException("authenticated user is required");
        }

        return authentication.getName();
    }
}
