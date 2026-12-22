package dev.khmercraft.pos.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.khmercraft.common.api.LegacyTimestamp;
import dev.khmercraft.common.api.MoneyResponse;
import dev.khmercraft.pos.domain.KhqrMode;
import dev.khmercraft.pos.domain.PosCashMovement;
import dev.khmercraft.pos.domain.PosOrder;
import dev.khmercraft.pos.domain.PosPaymentMethod;
import dev.khmercraft.pos.domain.PosRefund;
import dev.khmercraft.pos.domain.PosRefundLine;
import dev.khmercraft.pos.domain.PosShift;
import dev.khmercraft.pos.service.KhqrService.Check;
import dev.khmercraft.pos.service.KhqrService.Issued;
import dev.khmercraft.pos.service.KhqrService.SettingsView;
import dev.khmercraft.pos.service.RefundService.RefundDetail;
import dev.khmercraft.pos.service.RegisterService.RegisterDetail;
import dev.khmercraft.pos.service.ReportService.Report;
import dev.khmercraft.pos.service.SaleService.Sale;
import dev.khmercraft.pos.service.SaleService.SalePage;
import dev.khmercraft.pos.service.SaleService.SaleRow;
import dev.khmercraft.pos.service.ShiftService.ShiftDetail;
import dev.khmercraft.pos.service.ShiftService.ShiftPage;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Response shapes of §20.10. Field names follow the legacy POS documents, and like them leave out what is not
 * set. Money is a plain number on legacy paths and {@code {"amount":"9.00","currency":"USD"}} on
 * {@code /api/v1} (C-9). No view carries base64 (A-15): a KHQR is its {@code qrString}.
 */
public final class PosViews {

    public static final Mapper<BigDecimal> LEGACY = new Mapper<>(Function.identity(), true);
    public static final Mapper<MoneyResponse> V1 = new Mapper<>(MoneyResponse::usd, false);

    static final String WALK_IN = "Walk-in Customer";
    static final String IN_STORE = "In-store";

    private PosViews() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RegisterView(
            UUID id,
            UUID storeId,
            String name,
            String registerNumber,
            String location,
            String status,
            UUID currentShiftId,
            UUID currentCashierId,
            Map<String, Object> settings,
            @LegacyTimestamp Instant createdAt,
            @LegacyTimestamp Instant updatedAt) {

        static RegisterView of(RegisterDetail detail) {
            var register = detail.register();
            return new RegisterView(register.getId(), register.getStoreId(), register.getName(), register.getRegisterNumber(),
                    register.getLocation(), register.getStatus().name(), register.getCurrentShiftId(),
                    register.getCurrentCashierId(), detail.settings(), register.getCreatedAt(), register.getUpdatedAt());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CashMovementView<M>(String type, M amount, String reason, @LegacyTimestamp Instant timestamp, String cashierName) {
    }

    /** A shift as the legacy shift document showed it, with its movements and sale ids. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ShiftView<M>(
            UUID id,
            UUID storeId,
            UUID sellerUserId,
            UUID registerId,
            String registerName,
            UUID cashierId,
            String cashierName,
            String status,
            @LegacyTimestamp Instant openedAt,
            @LegacyTimestamp Instant closedAt,
            M startingCash,
            M cashSales,
            M khqrSales,
            M totalSales,
            M cashIn,
            M cashOut,
            M refundsTotal,
            int returnsCount,
            int voidsCount,
            M expectedCash,
            M actualCash,
            M variance,
            String notes,
            List<CashMovementView<M>> cashMovements,
            List<UUID> orderIds,
            @LegacyTimestamp Instant createdAt,
            @LegacyTimestamp Instant updatedAt) {
    }

    public record ShiftPageView<M>(List<ShiftView<M>> shifts, long total, int page, int totalPages) {
    }

    public record ReceiptItemView<M>(String name, int qty, M price, M subtotal) {
    }

    /** The printed receipt. The store's tagline, address and phone are not known to pos-service (Q-106). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ReceiptView<M>(
            String receiptNumber,
            String storeName,
            @LegacyTimestamp Instant date,
            String cashier,
            String registerName,
            String customerName,
            String customerPhone,
            String paymentMethod,
            List<ReceiptItemView<M>> items,
            M subtotal,
            M discount,
            M tax,
            M total,
            M cashReceived,
            M change) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SaleOrderView<M>(
            UUID id, String orderNumber, M totalAmount, String paymentStatus, @LegacyTimestamp Instant createdAt,
            String khqrTranId) {
    }

    /** {@code khqr} is the QR to show while a KHQR sale waits for its payment (POS-4, Q-103). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SaleView<M>(SaleOrderView<M> order, ReceiptView<M> receipt, KhqrView<M> khqr) {
    }

    public record OrderItemView<M>(UUID productId, String productName, M price, int quantity, M subtotal) {
    }

    /** A row of the POS order list; {@code total} is the legacy {@code "$12.50"} text, legacy paths only. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record OrderRowView<M>(
            UUID id,
            String orderNumber,
            String buyerName,
            String buyerPhone,
            @LegacyTimestamp Instant date,
            String total,
            M totalAmount,
            String paymentMethod,
            String paymentStatus,
            String orderStatus,
            String refundStatus,
            M refundedAmount,
            @JsonProperty("isVoided") boolean isVoided,
            String cashierName,
            UUID shiftId,
            String registerName,
            int itemsCount,
            List<OrderItemView<M>> items) {
    }

    public record OrderPageView<M>(List<OrderRowView<M>> orders, long total, int page, int totalPages) {
    }

    /** Legacy answers {@code success}; §20.10 asks for the order with {@code isVoided}. Both are here. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record VoidView(
            boolean success,
            UUID orderId,
            String orderNumber,
            @JsonProperty("isVoided") boolean isVoided,
            String voidReason,
            @LegacyTimestamp Instant voidedAt) {

        static VoidView of(PosOrder order) {
            return new VoidView(true, order.getId(), order.getOrderNumber(), order.isVoided(), order.getVoidReason(),
                    order.getVoidedAt());
        }
    }

    public record RefundItemView<M>(UUID productId, String productName, int quantity, M refundAmount, boolean returnToInventory) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RefundView<M>(
            UUID id,
            UUID storeId,
            UUID orderId,
            String orderNumber,
            String refundNumber,
            UUID registerId,
            String registerName,
            UUID shiftId,
            UUID cashierId,
            String cashierName,
            List<RefundItemView<M>> items,
            M totalRefundAmount,
            String reason,
            String refundMethod,
            String status,
            @LegacyTimestamp Instant createdAt,
            @LegacyTimestamp Instant updatedAt) {
    }

    public record TopProductView<M>(String name, int units, M revenue) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RecentShiftView<M>(
            UUID id, String registerName, String cashierName, @LegacyTimestamp Instant openedAt,
            @LegacyTimestamp Instant closedAt, M startingCash, M totalSales, M expectedCash, M actualCash, M variance,
            String status) {
    }

    public record ReportView<M>(
            int totalOrders, M grossSales, M netSales, M totalRefunds, int refundsCount, M cashVolume, M khqrVolume,
            M totalDiscounts, M totalTax, List<TopProductView<M>> topProducts, List<RecentShiftView<M>> recentShifts) {
    }

    public record KhqrSettingsView(String bakongAccountId, String merchantName, String city, boolean configured,
            boolean paywayAvailable) {

        static KhqrSettingsView of(SettingsView settings) {
            return new KhqrSettingsView(settings.bakongAccountId(), settings.merchantName(), settings.city(),
                    settings.configured(), settings.paywayAvailable());
        }
    }

    /** A KHQR to show (§20.10 generate). No {@code qrImage}: the client renders {@code qrString} (A-15, Q-103). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record KhqrView<M>(
            KhqrMode mode,
            String tranId,
            M amount,
            String currency,
            String qrString,
            String deeplink,
            @LegacyTimestamp Instant expiresAt,
            UUID storeId,
            String storeName,
            String payTo,
            String merchantName) {
    }

    public record KhqrCheckView(String tranId, String status, boolean paid, boolean manual) {

        static KhqrCheckView of(Check check) {
            return new KhqrCheckView(check.tranId(), check.status(), check.paid(), check.manual());
        }
    }

    public record KhqrSimulationView(String tranId, String status, boolean paid, boolean simulated) {

        static KhqrSimulationView of(Check check) {
            return new KhqrSimulationView(check.tranId(), check.status(), check.paid(), true);
        }
    }

    /** Builds the money-bearing views with one money shape. */
    public static final class Mapper<M> {

        private final Function<BigDecimal, M> money;
        private final boolean legacy;

        Mapper(Function<BigDecimal, M> money, boolean legacy) {
            this.money = money;
            this.legacy = legacy;
        }

        private M money(BigDecimal amount) {
            return amount == null ? null : money.apply(amount);
        }

        public ShiftView<M> shift(ShiftDetail detail) {
            PosShift s = detail.shift();
            List<CashMovementView<M>> movements = detail.movements().stream().map(this::movement).toList();
            return new ShiftView<>(s.getId(), s.getStoreId(), s.getSellerUserId(), s.getRegisterId(), s.getRegisterName(),
                    s.getCashierId(), s.getCashierName(), s.getStatus().name(), s.getOpenedAt(), s.getClosedAt(),
                    money(s.getStartingCash()), money(s.getCashSales()), money(s.getKhqrSales()), money(s.getTotalSales()),
                    money(s.getCashIn()), money(s.getCashOut()), money(s.getRefundsTotal()), s.getReturnsCount(),
                    s.getVoidsCount(), money(s.getExpectedCash()), money(s.getActualCash()), money(s.getVariance()),
                    s.getNotes(), movements, detail.orderIds(), s.getCreatedAt(), s.getUpdatedAt());
        }

        public ShiftPageView<M> shifts(ShiftPage page) {
            return new ShiftPageView<>(page.shifts().stream().map(this::shift).toList(), page.total(), page.page(),
                    page.totalPages());
        }

        private CashMovementView<M> movement(PosCashMovement m) {
            return new CashMovementView<>(m.getType().name(), money(m.getAmount()), m.getReason(), m.getCreatedAt(),
                    m.getCashierName());
        }

        public SaleView<M> sale(Sale sale) {
            PosOrder o = sale.order();
            boolean cash = o.getPaymentMethod() == PosPaymentMethod.POS_CASH;
            List<ReceiptItemView<M>> items = sale.lines().stream()
                    .map(l -> new ReceiptItemView<>(l.getProductName(), l.getQuantity(), money(l.getUnitPrice()),
                            money(l.getLineTotal())))
                    .toList();
            ReceiptView<M> receipt = new ReceiptView<>(o.getOrderNumber(), sale.store().name(), o.getCreatedAt(),
                    o.getCashierName(), o.getRegisterName(), o.getCustomerName() == null ? WALK_IN : o.getCustomerName(),
                    o.getCustomerPhone(), cash ? "CASH" : "KHQR", items, money(o.getSubtotal()), money(o.getDiscountAmount()),
                    money(o.getTaxAmount()), money(o.getTotalAmount()),
                    money(cash ? o.getCashReceived() : o.getTotalAmount()),
                    money(cash ? o.getChangeDue() : BigDecimal.ZERO.setScale(2)));
            SaleOrderView<M> order = new SaleOrderView<>(o.getId(), o.getOrderNumber(), money(o.getTotalAmount()),
                    o.getPaymentStatus().name(), o.getCreatedAt(), o.getKhqrTranId());
            return new SaleView<>(order, receipt, sale.khqr() == null ? null : khqr(sale.khqr()));
        }

        public OrderPageView<M> orders(SalePage page) {
            return new OrderPageView<>(page.orders().stream().map(this::row).toList(), page.total(), page.page(),
                    page.totalPages());
        }

        private OrderRowView<M> row(SaleRow row) {
            PosOrder o = row.order();
            BigDecimal refunded = row.refund() == null ? BigDecimal.ZERO.setScale(2) : row.refund().getAmount();
            String refundStatus = row.refund() == null ? "NONE"
                    : refunded.compareTo(o.getTotalAmount()) >= 0 ? "FULL" : "PARTIAL";
            String orderStatus = o.isVoided() ? "CANCELLED" : o.isPaid() ? "DELIVERED" : "PENDING";
            List<OrderItemView<M>> items = row.lines().stream()
                    .map(l -> new OrderItemView<>(l.getProductId(), l.getProductName(), money(l.getUnitPrice()),
                            l.getQuantity(), money(l.getLineTotal())))
                    .toList();
            return new OrderRowView<>(o.getId(), o.getOrderNumber(),
                    o.getCustomerName() == null ? WALK_IN : o.getCustomerName(),
                    o.getCustomerPhone() == null ? IN_STORE : o.getCustomerPhone(), o.getCreatedAt(),
                    legacy ? "$" + o.getTotalAmount().toPlainString() : null, money(o.getTotalAmount()),
                    o.getPaymentMethod() == PosPaymentMethod.POS_KHQR ? "KHQR" : "CASH", o.getPaymentStatus().name(),
                    orderStatus, refundStatus, money(refunded), o.isVoided(), o.getCashierName(), o.getShiftId(),
                    o.getRegisterName(), items.size(), items);
        }

        public RefundView<M> refund(RefundDetail detail) {
            PosRefund r = detail.refund();
            PosOrder order = detail.order();
            List<RefundItemView<M>> items = detail.lines().stream().map(this::refundItem).toList();
            return new RefundView<>(r.getId(), r.getStoreId(), r.getOrderId(), order == null ? null : order.getOrderNumber(),
                    r.getRefundNumber(), order == null ? null : order.getRegisterId(),
                    order == null ? null : order.getRegisterName(), r.getShiftId(), r.getCreatedBy(), r.getCashierName(),
                    items, money(r.getAmount()), r.getReason(), r.getRefundMethod().name(), r.getStatus(), r.getCreatedAt(),
                    r.getCreatedAt());
        }

        public List<RefundView<M>> refunds(List<RefundDetail> details) {
            return details.stream().map(this::refund).toList();
        }

        private RefundItemView<M> refundItem(PosRefundLine l) {
            return new RefundItemView<>(l.getProductId(), l.getProductName(), l.getQuantity(), money(l.getLineTotal()),
                    l.isReturnToInventory());
        }

        public ReportView<M> report(Report report) {
            List<TopProductView<M>> top = report.topProducts().stream()
                    .map(p -> new TopProductView<>(p.name(), p.units(), money(p.revenue())))
                    .toList();
            List<RecentShiftView<M>> recent = report.recentShifts().stream()
                    .map(s -> new RecentShiftView<>(s.getId(), s.getRegisterName(), s.getCashierName(), s.getOpenedAt(),
                            s.getClosedAt(), money(s.getStartingCash()), money(s.getTotalSales()), money(s.getExpectedCash()),
                            money(s.getActualCash()), money(s.getVariance()), s.getStatus().name()))
                    .toList();
            return new ReportView<>(report.totalOrders(), money(report.grossSales()), money(report.netSales()),
                    money(report.totalRefunds()), report.refundsCount(), money(report.cashVolume()),
                    money(report.khqrVolume()), money(report.totalDiscounts()), money(report.totalTax()), top, recent);
        }

        public KhqrView<M> khqr(Issued issued) {
            var t = issued.transaction();
            return new KhqrView<>(t.mode(), t.tranId(), money(t.amount()), t.currency() == null ? "USD" : t.currency(),
                    t.qrString(), t.deeplink(), t.expiresAt(), issued.storeId(), issued.storeName(), issued.payTo(),
                    issued.merchantName());
        }
    }
}
