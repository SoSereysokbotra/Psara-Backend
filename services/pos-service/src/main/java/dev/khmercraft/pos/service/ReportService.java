package dev.khmercraft.pos.service;

import dev.khmercraft.pos.domain.PosOrder;
import dev.khmercraft.pos.domain.PosOrderLine;
import dev.khmercraft.pos.domain.PosPaymentMethod;
import dev.khmercraft.pos.domain.PosRefund;
import dev.khmercraft.pos.domain.PosShift;
import dev.khmercraft.pos.repo.PosOrderLineRepository;
import dev.khmercraft.pos.repo.PosOrderRepository;
import dev.khmercraft.pos.repo.PosRefundRepository;
import dev.khmercraft.pos.repo.PosShiftRepository;
import dev.khmercraft.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * The POS sales and cash summary (§20.10, P11-T9). It counts paid, not voided sales and completed refunds made
 * in the range, so the report always equals the sum of what it includes (POS-9). The range is
 * {@code [startDate, endDate]}: a plain date means that whole day in {@code Asia/Phnom_Penh}, so
 * {@code endDate=2026-12-25} includes the 25th (Q-106).
 */
@Service
public class ReportService {

    static final ZoneId MARKET = ZoneId.of("Asia/Phnom_Penh");
    private static final Instant BEGINNING = Instant.EPOCH;
    private static final Instant END_OF_TIME = Instant.parse("9999-12-31T00:00:00Z");
    private static final int TOP_PRODUCTS = 10;

    private final PosOrderRepository orders;
    private final PosOrderLineRepository lines;
    private final PosRefundRepository refunds;
    private final PosShiftRepository shifts;
    private final PosStores stores;

    public ReportService(PosOrderRepository orders, PosOrderLineRepository lines, PosRefundRepository refunds,
            PosShiftRepository shifts, PosStores stores) {
        this.orders = orders;
        this.lines = lines;
        this.refunds = refunds;
        this.shifts = shifts;
        this.stores = stores;
    }

    public record TopProduct(String name, int units, BigDecimal revenue) {
    }

    public record Report(
            int totalOrders, BigDecimal grossSales, BigDecimal netSales, BigDecimal totalRefunds, int refundsCount,
            BigDecimal cashVolume, BigDecimal khqrVolume, BigDecimal totalDiscounts, BigDecimal totalTax,
            List<TopProduct> topProducts, List<PosShift> recentShifts) {
    }

    public Report report(CurrentUser caller, UUID storeId, String startDate, String endDate) {
        stores.owned(caller, storeId);
        Problems problems = new Problems();
        Instant from = bound(problems, "startDate", startDate, false);
        Instant to = bound(problems, "endDate", endDate, true);
        problems.throwIfAny();
        Instant start = from == null ? BEGINNING : from;
        Instant end = to == null ? END_OF_TIME : to;

        List<PosOrder> sales = orders.reportable(storeId, start, end);
        List<PosRefund> refunded = refunds.reportable(storeId, start, end);
        BigDecimal gross = BigDecimal.ZERO.setScale(2);
        BigDecimal cash = BigDecimal.ZERO.setScale(2);
        BigDecimal khqr = BigDecimal.ZERO.setScale(2);
        BigDecimal discounts = BigDecimal.ZERO.setScale(2);
        BigDecimal tax = BigDecimal.ZERO.setScale(2);
        for (PosOrder sale : sales) {
            gross = gross.add(sale.getTotalAmount());
            if (sale.getPaymentMethod() == PosPaymentMethod.POS_CASH) {
                cash = cash.add(sale.getTotalAmount());
            } else {
                khqr = khqr.add(sale.getTotalAmount());
            }
            discounts = discounts.add(sale.getDiscountAmount());
            tax = tax.add(sale.getTaxAmount());
        }
        BigDecimal refundTotal = refunded.stream().map(PosRefund::getAmount).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
        BigDecimal net = gross.subtract(refundTotal).max(BigDecimal.ZERO.setScale(2));
        return new Report(sales.size(), gross, net, refundTotal, refunded.size(), cash, khqr, discounts, tax,
                topProducts(sales), shifts.findTop10ByStoreIdOrderByOpenedAtDesc(storeId));
    }

    /** Best sellers by units, as the legacy report ranked them. */
    private List<TopProduct> topProducts(List<PosOrder> sales) {
        if (sales.isEmpty()) {
            return List.of();
        }
        Map<UUID, TopProduct> byProduct = new LinkedHashMap<>();
        for (PosOrderLine line : lines.findByOrderIdIn(sales.stream().map(PosOrder::getId).toList())) {
            byProduct.merge(line.getProductId(), new TopProduct(line.getProductName(), line.getQuantity(), line.getLineTotal()),
                    (sum, more) -> new TopProduct(sum.name(), sum.units() + more.units(), sum.revenue().add(more.revenue())));
        }
        return byProduct.values().stream()
                .sorted(Comparator.comparingInt(TopProduct::units).reversed().thenComparing(TopProduct::name))
                .limit(TOP_PRODUCTS)
                .toList();
    }

    /**
     * A full timestamp is taken as given and included; a date, or a time without an offset, is read in Phnom
     * Penh. The returned bound is exclusive for the end: the day after an end date, or just after an end time.
     */
    static Instant bound(Problems problems, String field, String value, boolean end) {
        String trimmed = Problems.trimToNull(value);
        if (trimmed == null) {
            return null;
        }
        try {
            Instant at = OffsetDateTime.parse(trimmed).toInstant();
            return end ? at.plusNanos(1_000) : at;
        } catch (DateTimeParseException notOffset) {
            try {
                Instant at = LocalDateTime.parse(trimmed).atZone(MARKET).toInstant();
                return end ? at.plusNanos(1_000) : at;
            } catch (DateTimeParseException notLocal) {
                try {
                    LocalDate day = LocalDate.parse(trimmed);
                    return (end ? day.plusDays(1) : day).atStartOfDay(MARKET).toInstant();
                } catch (DateTimeParseException notDate) {
                    problems.add(field, "must be an ISO-8601 date");
                    return null;
                }
            }
        }
    }
}
