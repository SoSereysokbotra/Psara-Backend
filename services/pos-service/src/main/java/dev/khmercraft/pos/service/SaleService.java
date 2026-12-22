package dev.khmercraft.pos.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.pos.client.CatalogClient;
import dev.khmercraft.pos.client.CatalogClient.Product;
import dev.khmercraft.pos.client.CatalogClient.ReservedLine;
import dev.khmercraft.pos.client.CatalogClient.StockLine;
import dev.khmercraft.pos.client.PaymentClient.KhqrTransaction;
import dev.khmercraft.pos.client.StoreClient.StoreSummary;
import dev.khmercraft.pos.domain.KhqrMode;
import dev.khmercraft.pos.domain.PosNumbers;
import dev.khmercraft.pos.domain.PosOrder;
import dev.khmercraft.pos.domain.PosOrderLine;
import dev.khmercraft.pos.domain.PosPaymentMethod;
import dev.khmercraft.pos.domain.PosPaymentStatus;
import dev.khmercraft.pos.domain.PosRefund;
import dev.khmercraft.pos.domain.PosSalePricing;
import dev.khmercraft.pos.domain.PosSalePricing.PricedLine;
import dev.khmercraft.pos.domain.PosSalePricing.Totals;
import dev.khmercraft.pos.domain.PosShift;
import dev.khmercraft.pos.domain.PosShiftStatus;
import dev.khmercraft.pos.domain.ShiftReconciliation;
import dev.khmercraft.pos.repo.PosOrderLineRepository;
import dev.khmercraft.pos.repo.PosOrderRepository;
import dev.khmercraft.pos.repo.PosRefundRepository;
import dev.khmercraft.pos.repo.PosShiftRepository;
import dev.khmercraft.pos.service.KhqrService.Issued;
import dev.khmercraft.security.CurrentUser;
import jakarta.persistence.criteria.Predicate;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * POS sales and voids (§20.10, P11-T5, T6, T8). Stock goes through catalog's reserve and release, keyed by
 * the sale id, exactly as for a marketplace order (§20.17); a sale is never a marketplace order, so it is
 * never settled (BR-22). A cash sale is paid at once; a KHQR sale waits for its payment (POS-4).
 */
@Service
public class SaleService {

    static final String WALK_IN = "Walk-in Customer";
    private static final int MAX_LINES = 100;
    private static final int MAX_QUANTITY = 10_000;
    private static final int DEFAULT_PAGE_SIZE = 30;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int TEXT_MAX = 500;

    private final PosOrderRepository orders;
    private final PosOrderLineRepository lines;
    private final PosShiftRepository shifts;
    private final PosRefundRepository refunds;
    private final CatalogClient catalog;
    private final KhqrService khqr;
    private final SaleCompletion completion;
    private final ShiftService shiftService;
    private final PosStores stores;
    private final PosEvents events;
    private final PosNumbers numbers;
    private final IdGenerator ids;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public SaleService(PosOrderRepository orders, PosOrderLineRepository lines, PosShiftRepository shifts,
            PosRefundRepository refunds, CatalogClient catalog, KhqrService khqr, SaleCompletion completion,
            ShiftService shiftService, PosStores stores, PosEvents events, PosNumbers numbers, IdGenerator ids, Clock clock,
            PlatformTransactionManager transactionManager) {
        this.orders = orders;
        this.lines = lines;
        this.shifts = shifts;
        this.refunds = refunds;
        this.catalog = catalog;
        this.khqr = khqr;
        this.completion = completion;
        this.shiftService = shiftService;
        this.stores = stores;
        this.events = events;
        this.numbers = numbers;
        this.ids = ids;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public record SaleItem(String productId, Integer quantity, String variant) {
    }

    public record SaleInput(
            List<SaleItem> items, String paymentMethod, BigDecimal cashReceived, BigDecimal discountAmount,
            String discountCode, BigDecimal taxAmount, String customerName, String customerPhone, String customerId,
            String registerId, String notes, String paymentTranId) {
    }

    /** A rung-up sale; {@code khqr} is the QR to show while a KHQR sale waits for payment. */
    public record Sale(PosOrder order, List<PosOrderLine> lines, StoreSummary store, Issued khqr) {
    }

    /** A sale as the order list shows it, with its completed refund if any. */
    public record SaleRow(PosOrder order, List<PosOrderLine> lines, PosRefund refund) {
    }

    public record SalePage(List<SaleRow> orders, long total, int page, int totalPages) {
    }

    public record SaleQuery(String search, String status, String shiftId, Integer page, Integer limit) {
    }

    private record Requested(UUID productId, int quantity, String variant) {
    }

    public Sale create(CurrentUser caller, UUID storeId, SaleInput input) {
        StoreSummary store = stores.owned(caller, storeId);
        if (input.items() == null || input.items().isEmpty()) {
            throw new PlatformException(ErrorCode.CART_EMPTY, "POS Cart is empty");
        }
        Problems problems = new Problems();
        PosPaymentMethod method = method(problems, input.paymentMethod());
        List<Requested> requested = requested(problems, input.items());
        String customerName = problems.text("customerName", input.customerName(), 160);
        String customerPhone = problems.text("customerPhone", input.customerPhone(), 30);
        String note = problems.text("notes", input.notes(), TEXT_MAX);
        String discountCode = problems.text("discountCode", input.discountCode(), 40);
        String tranId = problems.text("paymentTranId", input.paymentTranId(), 64);
        problems.throwIfAny();

        PosShift shift = openShift(storeId, ShiftService.uuidOrNull(input.registerId()));
        Map<UUID, Product> products = checkedProducts(storeId, requested);
        List<PricedLine> priced = requested.stream()
                .map(line -> new PricedLine(products.get(line.productId()).price(), line.quantity())).toList();
        Totals totals = PosSalePricing.totals(priced, input.discountAmount(), input.taxAmount());
        PosOrder.Customer customer = new PosOrder.Customer(customerName, customerPhone,
                ShiftService.uuidOrNull(input.customerId()), note);
        if (method == PosPaymentMethod.POS_CASH) {
            return cashSale(caller, store, shift, requested, totals, input.cashReceived(), discountCode, customer);
        }
        return khqrSale(caller, store, shift, requested, products, totals, discountCode, customer, tranId);
    }

    public SalePage list(CurrentUser caller, UUID storeId, SaleQuery query) {
        stores.owned(caller, storeId);
        int size = query.limit() == null || query.limit() < 1 ? DEFAULT_PAGE_SIZE : Math.min(query.limit(), MAX_PAGE_SIZE);
        int number = query.page() == null || query.page() < 1 ? 1 : query.page();
        String status = Problems.trimToNull(query.status());
        if (status != null && !List.of("PENDING", "DELIVERED", "CANCELLED").contains(status.toUpperCase(Locale.ROOT))) {
            throw Problems.single("status", "must be PENDING, DELIVERED or CANCELLED");
        }
        Page<PosOrder> found = orders.findAll(filter(storeId, query.search(), status, query.shiftId()),
                PageRequest.of(number - 1, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))));
        List<UUID> orderIds = found.getContent().stream().map(PosOrder::getId).toList();
        Map<UUID, List<PosOrderLine>> linesByOrder = orderIds.isEmpty() ? Map.of()
                : lines.findByOrderIdIn(orderIds).stream().collect(Collectors.groupingBy(PosOrderLine::getOrderId));
        Map<UUID, PosRefund> refundByOrder = orderIds.isEmpty() ? Map.of()
                : refunds.findByOrderIdInAndStatus(orderIds, "COMPLETED").stream()
                        .collect(Collectors.toMap(PosRefund::getOrderId, Function.identity()));
        List<SaleRow> rows = found.getContent().stream()
                .map(order -> new SaleRow(order, linesByOrder.getOrDefault(order.getId(), List.of()),
                        refundByOrder.get(order.getId())))
                .toList();
        int totalPages = (int) ((found.getTotalElements() + size - 1) / size);
        return new SalePage(rows, found.getTotalElements(), number, totalPages);
    }

    /**
     * Voids a sale (§21.4): an unpaid KHQR sale, or a cash sale while its shift is open. The totals are taken
     * back and the stock returned. Idempotent per sale: voiding again answers the voided sale and retries a
     * stock release that failed before.
     */
    public PosOrder voidSale(CurrentUser caller, UUID storeId, UUID orderId, String reason) {
        stores.owned(caller, storeId);
        Problems problems = new Problems();
        String why = problems.text("reason", reason, TEXT_MAX);
        problems.throwIfAny();
        PosOrder current = orders.findByIdAndStoreId(orderId, storeId)
                .orElseThrow(() -> new PlatformException(ErrorCode.NOT_FOUND, "Order not found"));
        if (current.isVoided()) {
            if (current.isPaid()) {
                catalog.release(orderId);
            }
            return current;
        }
        PosOrder voided = transaction.execute(tx -> {
            PosOrder order = orders.lockById(orderId).orElseThrow();
            if (order.isVoided()) {
                return order;
            }
            if (refunds.findByOrderIdAndStatus(orderId, "COMPLETED").isPresent()) {
                throw new PlatformException(ErrorCode.ORDER_REFUNDED, "Cannot void a refunded sale");
            }
            PosShift shift = shifts.lockById(order.getShiftId()).orElseThrow();
            boolean paidCash = order.isPaid() && order.getPaymentMethod() == PosPaymentMethod.POS_CASH;
            if (order.isPaid() && !(paidCash && shift.isOpen())) {
                throw new PlatformException(ErrorCode.VOID_NOT_ALLOWED, order.getPaymentMethod() == PosPaymentMethod.POS_KHQR
                        ? "A paid KHQR sale cannot be voided; refund it instead"
                        : "This sale's shift is closed; refund it instead");
            }
            Instant now = clock.instant();
            order.voidSale(why != null ? why : "Manager Void", caller.id(), now);
            if (order.isPaid()) {
                shift.apply(ShiftReconciliation.voidSale(shift.drawer(), order.getPaymentMethod(), order.getTotalAmount()), now);
            }
            if (shift.getStatus() == PosShiftStatus.OPEN) {
                shift.countVoid();
            }
            return order;
        });
        if (voided.isPaid()) {
            catalog.release(orderId);
        }
        return voided;
    }

    private Sale cashSale(CurrentUser caller, StoreSummary store, PosShift shift, List<Requested> requested, Totals priced,
            BigDecimal cashReceived, String discountCode, PosOrder.Customer customer) {
        BigDecimal received = PosSalePricing.received(cashReceived, priced.total());
        if (received.compareTo(priced.total()) < 0) {
            throw new PlatformException(ErrorCode.INVALID_AMOUNT, "Cash received is less than the total");
        }
        UUID orderId = ids.nextId();
        List<ReservedLine> reserved = catalog.reserve(orderId, stockLines(requested));
        try {
            Map<UUID, ReservedLine> byProduct = reserved.stream()
                    .collect(Collectors.toMap(ReservedLine::productId, Function.identity(), (first, second) -> first));
            List<PricedLine> priceLines = requested.stream()
                    .map(line -> new PricedLine(byProduct.get(line.productId()).price(), line.quantity())).toList();
            Totals totals = PosSalePricing.totals(priceLines, priced.discount(), priced.tax());
            if (received.compareTo(totals.total()) < 0) {
                throw new PlatformException(ErrorCode.INVALID_AMOUNT, "Cash received is less than the total");
            }
            PosOrder.Charge charge = new PosOrder.Charge(PosPaymentMethod.POS_CASH, totals, discountCode, received,
                    PosSalePricing.change(received, totals.total()), null);
            Map<UUID, String> names = reserved.stream()
                    .collect(Collectors.toMap(ReservedLine::productId, ReservedLine::name, (first, second) -> first));
            Map<UUID, BigDecimal> unitPrices = reserved.stream()
                    .collect(Collectors.toMap(ReservedLine::productId, ReservedLine::price, (first, second) -> first));
            return transaction.execute(tx -> {
                PosShift locked = lockOpen(shift.getId());
                Instant now = clock.instant();
                PosOrder order = orders.save(new PosOrder(orderId, numbers.nextSaleNumber(),
                        counter(caller, store, locked), charge, customer, now));
                List<PosOrderLine> saved = lines.saveAll(orderLines(orderId, requested, names, unitPrices));
                locked.apply(ShiftReconciliation.sale(locked.drawer(), PosPaymentMethod.POS_CASH, totals.total()), now);
                events.saleCompleted(order, saved);
                return new Sale(order, saved, store, null);
            });
        } catch (RuntimeException failed) {
            catalog.releaseQuietly(orderId);
            throw failed;
        }
    }

    private Sale khqrSale(CurrentUser caller, StoreSummary store, PosShift shift, List<Requested> requested,
            Map<UUID, Product> products, Totals totals, String discountCode, PosOrder.Customer customer, String tranId) {
        if (totals.total().signum() <= 0) {
            throw new PlatformException(ErrorCode.INVALID_AMOUNT, "A KHQR sale needs an amount above zero");
        }
        Issued issued = null;
        KhqrTransaction linked;
        if (tranId != null) {
            linked = khqr.find(store.id(), tranId)
                    .orElseThrow(() -> new PlatformException(ErrorCode.NOT_FOUND, "KHQR transaction not found"));
            Optional<PosOrder> replay = orders.findByKhqrTranId(tranId);
            if (replay.isPresent()) {
                return settleLinked(store, replay.get(), linked);
            }
            if (linked.amount().compareTo(totals.total()) != 0) {
                throw new PlatformException(ErrorCode.INVALID_AMOUNT, "The KHQR amount does not match this sale");
            }
            if ("EXPIRED".equals(linked.status())) {
                throw new PlatformException(ErrorCode.KHQR_EXPIRED, "This KHQR expired before it was paid");
            }
        } else {
            issued = khqr.issue(store, totals.total(), customer.name(), customer.phone());
            linked = issued.transaction();
        }
        UUID orderId = ids.nextId();
        PosOrder.Charge charge = new PosOrder.Charge(PosPaymentMethod.POS_KHQR, totals, discountCode, null, null,
                linked.tranId());
        Map<UUID, String> names = products.values().stream().collect(Collectors.toMap(Product::id, Product::name));
        Map<UUID, BigDecimal> prices = products.values().stream().collect(Collectors.toMap(Product::id, Product::price));
        PosOrder pending = transaction.execute(tx -> {
            PosShift locked = lockOpen(shift.getId());
            PosOrder order = orders.save(new PosOrder(orderId, numbers.nextSaleNumber(), counter(caller, store, locked),
                    charge, customer, clock.instant()));
            lines.saveAll(orderLines(orderId, requested, names, prices));
            return order;
        });
        if (tranId != null) {
            return settleLinked(store, pending, linked);
        }
        return new Sale(pending, lines.findByOrderIdOrderByIdAsc(orderId), store, issued);
    }

    /**
     * A sale rung up against a KHQR that was already shown: paid, it completes now; a Bakong transfer is
     * confirmed by the cashier ringing the sale up, as in the legacy POS (Q-103); a PayWay one waits.
     */
    private Sale settleLinked(StoreSummary store, PosOrder order, KhqrTransaction linked) {
        if (!order.isPaid() && !order.isVoided()) {
            if (!linked.paid() && linked.mode() == KhqrMode.BAKONG) {
                khqr.confirmManually(store.id(), linked.tranId());
                completion.complete(order.getId());
            } else if (linked.paid()) {
                completion.complete(order.getId());
            }
        }
        PosOrder current = orders.findById(order.getId()).orElseThrow();
        return new Sale(current, lines.findByOrderIdOrderByIdAsc(current.getId()), store, null);
    }

    private PosShift openShift(UUID storeId, UUID registerId) {
        Optional<PosShift> onRegister = registerId == null ? Optional.empty()
                : shifts.findFirstByStoreIdAndRegisterIdAndStatusOrderByOpenedAtDesc(storeId, registerId, PosShiftStatus.OPEN);
        return onRegister.or(() -> shiftService.latestOpen(storeId))
                .orElseThrow(() -> new PlatformException(ErrorCode.NOT_FOUND, "No active shift found. Open a shift first."));
    }

    private PosShift lockOpen(UUID shiftId) {
        PosShift shift = shifts.lockById(shiftId).orElseThrow();
        if (!shift.isOpen()) {
            throw new PlatformException(ErrorCode.NOT_FOUND, "No active shift found. Open a shift first.");
        }
        return shift;
    }

    /**
     * Every product must be this store's (another store's is {@code 404 PRODUCT_NOT_FOUND}), for sale
     * ({@code 409 PRODUCT_UNAVAILABLE}) and in stock ({@code 409 INSUFFICIENT_STOCK}, POS-8). Nothing changes
     * before these checks pass.
     */
    private Map<UUID, Product> checkedProducts(UUID storeId, List<Requested> requested) {
        Map<UUID, Integer> wanted = new LinkedHashMap<>();
        requested.forEach(line -> wanted.merge(line.productId(), line.quantity(), Integer::sum));
        Map<UUID, Product> found = catalog.products(wanted.keySet()).stream()
                .collect(Collectors.toMap(Product::id, Function.identity(), (first, second) -> first));
        for (Map.Entry<UUID, Integer> entry : wanted.entrySet()) {
            Product product = found.get(entry.getKey());
            if (product == null || !storeId.equals(product.sellerId())) {
                throw new PlatformException(ErrorCode.PRODUCT_NOT_FOUND, "Product not found: " + entry.getKey());
            }
            if (!"ACTIVE".equals(product.status())) {
                throw new PlatformException(ErrorCode.PRODUCT_UNAVAILABLE,
                        "\"" + product.name() + "\" is no longer for sale");
            }
            if (product.stock() < entry.getValue()) {
                throw new PlatformException(ErrorCode.INSUFFICIENT_STOCK,
                        "Insufficient stock for \"" + product.name() + "\". Only " + product.stock() + " available in inventory.",
                        Map.of("available", product.stock(), "requested", entry.getValue(), "productId", product.id().toString()));
            }
        }
        return found;
    }

    private static PosPaymentMethod method(Problems problems, String value) {
        String method = Problems.trimToNull(value);
        if ("POS_CASH".equals(method) || "CASH".equals(method)) {
            return PosPaymentMethod.POS_CASH;
        }
        if ("POS_KHQR".equals(method) || "KHQR".equals(method)) {
            return PosPaymentMethod.POS_KHQR;
        }
        problems.add("paymentMethod", "must be POS_CASH, POS_KHQR, CASH or KHQR");
        return null;
    }

    private static List<Requested> requested(Problems problems, List<SaleItem> items) {
        if (items.size() > MAX_LINES) {
            problems.add("items", "must have at most " + MAX_LINES + " lines");
            return List.of();
        }
        List<Requested> requested = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            SaleItem item = items.get(i);
            String path = "items[" + i + "]";
            UUID productId = item == null ? null : ShiftService.uuidOrNull(item.productId());
            if (productId == null) {
                problems.add(path + ".productId", "must be a product id");
            }
            Integer quantity = item == null ? null : item.quantity();
            if (quantity == null || quantity < 1 || quantity > MAX_QUANTITY) {
                problems.add(path + ".quantity", "must be a whole number from 1 to " + MAX_QUANTITY);
            }
            String variant = item == null ? null : problems.text(path + ".variant", item.variant(), 80);
            if (productId != null && quantity != null) {
                requested.add(new Requested(productId, quantity, variant));
            }
        }
        return requested;
    }

    private static List<StockLine> stockLines(List<Requested> requested) {
        return requested.stream().map(line -> new StockLine(line.productId(), line.quantity())).toList();
    }

    private List<PosOrderLine> orderLines(UUID orderId, List<Requested> requested, Map<UUID, String> names,
            Map<UUID, BigDecimal> prices) {
        List<PosOrderLine> made = new ArrayList<>(requested.size());
        for (Requested line : requested) {
            BigDecimal unit = prices.get(line.productId());
            String name = names.get(line.productId());
            String shown = line.variant() == null ? name : name + " (" + line.variant() + ")";
            made.add(new PosOrderLine(ids.nextId(), orderId, line.productId(), shown.length() > 200 ? shown.substring(0, 200) : shown,
                    line.quantity(), unit, new PricedLine(unit, line.quantity()).lineTotal()));
        }
        return made;
    }

    private static PosOrder.Counter counter(CurrentUser caller, StoreSummary store, PosShift shift) {
        return new PosOrder.Counter(store.id(), caller.id(), shift, caller.id(), PosStores.cashierName(store));
    }

    private static Specification<PosOrder> filter(UUID storeId, String search, String status, String shiftId) {
        return (root, query, cb) -> {
            List<Predicate> where = new ArrayList<>();
            where.add(cb.equal(root.get("storeId"), storeId));
            UUID shift = ShiftService.uuidOrNull(shiftId);
            if (shift != null) {
                where.add(cb.equal(root.get("shiftId"), shift));
            }
            String text = Problems.trimToNull(search);
            if (text != null) {
                String like = "%" + text.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
                where.add(cb.or(
                        cb.like(cb.lower(root.get("orderNumber")), like, '\\'),
                        cb.like(cb.lower(cb.coalesce(root.get("customerName"), WALK_IN)), like, '\\'),
                        cb.like(cb.lower(cb.coalesce(root.get("customerPhone"), "")), like, '\\')));
            }
            if (status != null) {
                switch (status.toUpperCase(Locale.ROOT)) {
                    case "CANCELLED" -> where.add(cb.isTrue(root.get("voided")));
                    case "PENDING" -> where.add(cb.and(cb.isFalse(root.get("voided")),
                            cb.equal(root.get("paymentStatus"), PosPaymentStatus.PENDING)));
                    default -> where.add(cb.and(cb.isFalse(root.get("voided")),
                            cb.equal(root.get("paymentStatus"), PosPaymentStatus.PAID)));
                }
            }
            return cb.and(where.toArray(Predicate[]::new));
        };
    }
}
