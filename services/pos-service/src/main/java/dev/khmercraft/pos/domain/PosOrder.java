package dev.khmercraft.pos.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * An in-store sale (§21.4 {@code pos_orders}, Q-05). Never a marketplace order, so it never reaches
 * settlement (BR-22). A KHQR sale stays {@code PENDING} until its payment is confirmed (POS-4).
 */
@Entity
@Table(name = "pos_orders")
public class PosOrder {

    @Id
    private UUID id;

    @Column(name = "order_number", nullable = false, length = 40)
    private String orderNumber;

    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @Column(name = "seller_user_id", nullable = false)
    private UUID sellerUserId;

    @Column(name = "register_id", nullable = false)
    private UUID registerId;

    @Column(name = "register_name", length = 80)
    private String registerName;

    @Column(name = "shift_id", nullable = false)
    private UUID shiftId;

    @Column(name = "cashier_id", nullable = false)
    private UUID cashierId;

    @Column(name = "cashier_name", nullable = false, length = 160)
    private String cashierName;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", nullable = false, length = 20)
    private PosPaymentMethod paymentMethod;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false, length = 10)
    private PosPaymentStatus paymentStatus;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal subtotal;

    @Column(name = "discount_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal discountAmount;

    @Column(name = "discount_code", length = 40)
    private String discountCode;

    @Column(name = "tax_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal taxAmount;

    @Column(name = "total_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal totalAmount;

    @Column(name = "cash_received", precision = 14, scale = 2)
    private BigDecimal cashReceived;

    @Column(name = "change_due", precision = 14, scale = 2)
    private BigDecimal changeDue;

    @Column(name = "khqr_tran_id", length = 64)
    private String khqrTranId;

    @Column(name = "customer_name", length = 160)
    private String customerName;

    @Column(name = "customer_phone", length = 30)
    private String customerPhone;

    @Column(name = "customer_id")
    private UUID customerId;

    @Column(length = 500)
    private String note;

    @Column(name = "is_voided", nullable = false)
    private boolean voided;

    @Column(name = "void_reason", length = 500)
    private String voidReason;

    @Column(name = "voided_at")
    private Instant voidedAt;

    @Column(name = "voided_by")
    private UUID voidedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected PosOrder() {
    }

    /** Who rang the sale up, where, and for whom. */
    public record Counter(UUID storeId, UUID sellerUserId, PosShift shift, UUID cashierId, String cashierName) {
    }

    /** What the customer was charged and how. */
    public record Charge(
            PosPaymentMethod method, PosSalePricing.Totals totals, String discountCode, BigDecimal cashReceived,
            BigDecimal changeDue, String khqrTranId) {
    }

    /** Optional customer details of the receipt. */
    public record Customer(String name, String phone, UUID id, String note) {
    }

    public PosOrder(UUID id, String orderNumber, Counter counter, Charge charge, Customer customer, Instant now) {
        this.id = id;
        this.orderNumber = orderNumber;
        this.storeId = counter.storeId();
        this.sellerUserId = counter.sellerUserId();
        this.registerId = counter.shift().getRegisterId();
        this.registerName = counter.shift().getRegisterName();
        this.shiftId = counter.shift().getId();
        this.cashierId = counter.cashierId();
        this.cashierName = counter.cashierName();
        this.paymentMethod = charge.method();
        this.paymentStatus = charge.method() == PosPaymentMethod.POS_CASH ? PosPaymentStatus.PAID : PosPaymentStatus.PENDING;
        this.paidAt = paymentStatus == PosPaymentStatus.PAID ? now : null;
        this.subtotal = charge.totals().subtotal();
        this.discountAmount = charge.totals().discount();
        this.discountCode = charge.discountCode();
        this.taxAmount = charge.totals().tax();
        this.totalAmount = charge.totals().total();
        this.cashReceived = charge.cashReceived();
        this.changeDue = charge.changeDue();
        this.khqrTranId = charge.khqrTranId();
        this.customerName = customer.name();
        this.customerPhone = customer.phone();
        this.customerId = customer.id();
        this.note = customer.note();
        this.createdAt = now;
    }

    public boolean isPaid() {
        return paymentStatus == PosPaymentStatus.PAID;
    }

    public void markPaid(Instant now) {
        this.paymentStatus = PosPaymentStatus.PAID;
        this.paidAt = now;
    }

    public void voidSale(String reason, UUID by, Instant now) {
        this.voided = true;
        this.voidReason = reason;
        this.voidedBy = by;
        this.voidedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public String getOrderNumber() {
        return orderNumber;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public UUID getSellerUserId() {
        return sellerUserId;
    }

    public UUID getRegisterId() {
        return registerId;
    }

    public String getRegisterName() {
        return registerName;
    }

    public UUID getShiftId() {
        return shiftId;
    }

    public UUID getCashierId() {
        return cashierId;
    }

    public String getCashierName() {
        return cashierName;
    }

    public PosPaymentMethod getPaymentMethod() {
        return paymentMethod;
    }

    public PosPaymentStatus getPaymentStatus() {
        return paymentStatus;
    }

    public Instant getPaidAt() {
        return paidAt;
    }

    public BigDecimal getSubtotal() {
        return subtotal;
    }

    public BigDecimal getDiscountAmount() {
        return discountAmount;
    }

    public String getDiscountCode() {
        return discountCode;
    }

    public BigDecimal getTaxAmount() {
        return taxAmount;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public BigDecimal getCashReceived() {
        return cashReceived;
    }

    public BigDecimal getChangeDue() {
        return changeDue;
    }

    public String getKhqrTranId() {
        return khqrTranId;
    }

    public String getCustomerName() {
        return customerName;
    }

    public String getCustomerPhone() {
        return customerPhone;
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public String getNote() {
        return note;
    }

    public boolean isVoided() {
        return voided;
    }

    public String getVoidReason() {
        return voidReason;
    }

    public Instant getVoidedAt() {
        return voidedAt;
    }

    public UUID getVoidedBy() {
        return voidedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
