package dev.khmercraft.pos.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.pos.client.StoreClient.StoreSummary;
import dev.khmercraft.pos.domain.PosNumbers;
import dev.khmercraft.pos.domain.PosOrder;
import dev.khmercraft.pos.domain.PosOrderLine;
import dev.khmercraft.pos.domain.PosPaymentMethod;
import dev.khmercraft.pos.domain.PosRefund;
import dev.khmercraft.pos.domain.PosRefundLine;
import dev.khmercraft.pos.domain.PosRefundMethod;
import dev.khmercraft.pos.domain.PosSalePricing;
import dev.khmercraft.pos.domain.PosShift;
import dev.khmercraft.pos.domain.PosShiftStatus;
import dev.khmercraft.pos.domain.ShiftReconciliation;
import dev.khmercraft.pos.repo.PosOrderLineRepository;
import dev.khmercraft.pos.repo.PosOrderRepository;
import dev.khmercraft.pos.repo.PosRefundLineRepository;
import dev.khmercraft.pos.repo.PosRefundRepository;
import dev.khmercraft.pos.repo.PosShiftRepository;
import dev.khmercraft.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Refunds of POS sales (§20.10, P11-T7). One completed refund per sale, enforced by the partial unique index
 * {@code ux_pos_refund_completed} (POS-5). The amount is worked out from the returned lines, never taken from
 * the request (A-10). Returned goods go back on the shelf through {@code pos.refund.completed.v1}, which
 * catalog-service consumes (Q-104).
 */
@Service
public class RefundService {

    private static final String COMPLETED = "COMPLETED";
    private static final int REASON_MAX = 500;

    private final PosRefundRepository refunds;
    private final PosRefundLineRepository refundLines;
    private final PosOrderRepository orders;
    private final PosOrderLineRepository orderLines;
    private final PosShiftRepository shifts;
    private final ShiftService shiftService;
    private final PosStores stores;
    private final PosEvents events;
    private final PosNumbers numbers;
    private final IdGenerator ids;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public RefundService(PosRefundRepository refunds, PosRefundLineRepository refundLines, PosOrderRepository orders,
            PosOrderLineRepository orderLines, PosShiftRepository shifts, ShiftService shiftService, PosStores stores,
            PosEvents events, PosNumbers numbers, IdGenerator ids, Clock clock, PlatformTransactionManager transactionManager) {
        this.refunds = refunds;
        this.refundLines = refundLines;
        this.orders = orders;
        this.orderLines = orderLines;
        this.shifts = shifts;
        this.shiftService = shiftService;
        this.stores = stores;
        this.events = events;
        this.numbers = numbers;
        this.ids = ids;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public record RefundItem(String productId, Integer quantity, Boolean returnToInventory) {
    }

    public record RefundInput(List<RefundItem> items, String reason, String refundMethod) {
    }

    public record RefundDetail(PosRefund refund, List<PosRefundLine> lines, PosOrder order) {
    }

    private record Returned(UUID productId, int quantity, boolean returnToInventory) {
    }

    private record Sold(String name, int quantity, BigDecimal unitPrice) {
    }

    public RefundDetail refund(CurrentUser caller, UUID storeId, UUID orderId, RefundInput input) {
        StoreSummary store = stores.owned(caller, storeId);
        PosOrder order = orders.findByIdAndStoreId(orderId, storeId)
                .orElseThrow(() -> new PlatformException(ErrorCode.NOT_FOUND, "Order not found"));
        if (order.isVoided()) {
            throw new PlatformException(ErrorCode.ORDER_VOIDED, "Cannot refund a voided order");
        }
        if (!order.isPaid()) {
            throw new PlatformException(ErrorCode.ILLEGAL_TRANSITION, "This sale is not paid yet; void it instead");
        }
        if (refunds.findByOrderIdAndStatus(orderId, COMPLETED).isPresent()) {
            throw alreadyRefunded();
        }
        Problems problems = new Problems();
        String reason = problems.required("reason", input.reason(), 1, REASON_MAX);
        PosRefundMethod method = order.getPaymentMethod() == PosPaymentMethod.POS_KHQR ? PosRefundMethod.KHQR : PosRefundMethod.CASH;
        if (input.refundMethod() != null) {
            method = Problems.parseEnum(PosRefundMethod.class, input.refundMethod());
            if (method == null) {
                problems.add("refundMethod", "must be CASH, KHQR or STORE_CREDIT");
            }
        }
        Map<UUID, Sold> sold = sold(orderLines.findByOrderIdOrderByIdAsc(orderId));
        List<Returned> returned = returned(problems, input.items(), sold);
        problems.throwIfAny();

        Map<UUID, Integer> returnedByProduct = new LinkedHashMap<>();
        returned.forEach(line -> returnedByProduct.merge(line.productId(), line.quantity(), Integer::sum));
        returnedByProduct.forEach((productId, quantity) -> {
            if (quantity > sold.get(productId).quantity()) {
                throw new PlatformException(ErrorCode.REFUND_LIMIT_EXCEEDED, "Cannot return more "
                        + sold.get(productId).name() + " than was sold (" + sold.get(productId).quantity() + ")");
            }
        });
        List<BigDecimal> grosses = returned.stream()
                .map(line -> new PosSalePricing.PricedLine(sold.get(line.productId()).unitPrice(), line.quantity()).lineTotal())
                .toList();
        BigDecimal returnedGross = grosses.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean everything = sold.entrySet().stream()
                .allMatch(entry -> returnedByProduct.getOrDefault(entry.getKey(), 0) == entry.getValue().quantity());
        BigDecimal amount = PosSalePricing.refundAmount(returnedGross, order.getSubtotal(), order.getTotalAmount(), everything);
        if (amount.signum() <= 0) {
            throw new PlatformException(ErrorCode.INVALID_AMOUNT, "Refund amount must be greater than zero");
        }
        PosShift shift = drawerShift(order);
        List<BigDecimal> shares = PosSalePricing.allocate(grosses, amount);
        PosRefundMethod refundMethod = method;
        try {
            return transaction.execute(tx -> {
                PosOrder lockedOrder = orders.lockById(orderId).orElseThrow();
                if (refunds.findByOrderIdAndStatus(orderId, COMPLETED).isPresent()) {
                    throw alreadyRefunded();
                }
                PosShift locked = shifts.lockById(shift.getId()).orElseThrow();
                if (!locked.isOpen()) {
                    throw noShift();
                }
                Instant now = clock.instant();
                PosRefund refund = refunds.saveAndFlush(new PosRefund(ids.nextId(), numbers.nextRefundNumber(), lockedOrder,
                        locked.getId(), amount, reason, refundMethod, caller.id(), PosStores.cashierName(store), now));
                List<PosRefundLine> saved = new ArrayList<>(returned.size());
                for (int i = 0; i < returned.size(); i++) {
                    Returned line = returned.get(i);
                    saved.add(new PosRefundLine(ids.nextId(), refund.getId(), line.productId(), sold.get(line.productId()).name(),
                            line.quantity(), shares.get(i), line.returnToInventory()));
                }
                refundLines.saveAll(saved);
                locked.apply(ShiftReconciliation.refund(locked.drawer(), refundMethod, amount), now);
                locked.countReturn();
                events.refundCompleted(refund, saved);
                return new RefundDetail(refund, saved, lockedOrder);
            });
        } catch (DataIntegrityViolationException raced) {
            throw alreadyRefunded();
        }
    }

    /** The store's 50 latest refunds (legacy). */
    public List<RefundDetail> list(CurrentUser caller, UUID storeId) {
        stores.owned(caller, storeId);
        List<PosRefund> latest = refunds.findTop50ByStoreIdOrderByCreatedAtDesc(storeId);
        if (latest.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<PosRefundLine>> linesByRefund = refundLines.findByRefundIdIn(latest.stream().map(PosRefund::getId).toList())
                .stream().collect(Collectors.groupingBy(PosRefundLine::getRefundId));
        Map<UUID, PosOrder> ordersById = orders.findAllById(latest.stream().map(PosRefund::getOrderId).distinct().toList())
                .stream().collect(Collectors.toMap(PosOrder::getId, Function.identity()));
        return latest.stream()
                .map(refund -> new RefundDetail(refund, linesByRefund.getOrDefault(refund.getId(), List.of()),
                        ordersById.get(refund.getOrderId())))
                .toList();
    }

    /** The cash comes out of an open drawer: the sale's register if it is open, else the store's latest shift. */
    private PosShift drawerShift(PosOrder order) {
        return shifts.findFirstByStoreIdAndRegisterIdAndStatusOrderByOpenedAtDesc(
                        order.getStoreId(), order.getRegisterId(), PosShiftStatus.OPEN)
                .or(() -> shiftService.latestOpen(order.getStoreId()))
                .orElseThrow(RefundService::noShift);
    }

    private static Map<UUID, Sold> sold(List<PosOrderLine> lines) {
        Map<UUID, Sold> sold = new LinkedHashMap<>();
        for (PosOrderLine line : lines) {
            sold.merge(line.getProductId(), new Sold(line.getProductName(), line.getQuantity(), line.getUnitPrice()),
                    (first, more) -> new Sold(first.name(), first.quantity() + more.quantity(), first.unitPrice()));
        }
        return sold;
    }

    private static List<Returned> returned(Problems problems, List<RefundItem> items, Map<UUID, Sold> sold) {
        if (items == null || items.isEmpty()) {
            problems.add("items", "must name at least one item");
            return List.of();
        }
        List<Returned> returned = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            RefundItem item = items.get(i);
            String path = "items[" + i + "]";
            UUID productId = item == null ? null : ShiftService.uuidOrNull(item.productId());
            if (productId == null || !sold.containsKey(productId)) {
                problems.add(path + ".productId", "is not in this sale");
            }
            Integer quantity = item == null ? null : item.quantity();
            if (quantity == null || quantity < 1) {
                problems.add(path + ".quantity", "must be a whole number of at least 1");
            }
            if (productId != null && sold.containsKey(productId) && quantity != null && quantity >= 1) {
                returned.add(new Returned(productId, quantity, item.returnToInventory() == null || item.returnToInventory()));
            }
        }
        return returned;
    }

    private static PlatformException alreadyRefunded() {
        return new PlatformException(ErrorCode.ALREADY_REFUNDED, "This sale has already been refunded");
    }

    private static PlatformException noShift() {
        return new PlatformException(ErrorCode.NOT_FOUND, "No active shift found. Open a shift first.");
    }
}
