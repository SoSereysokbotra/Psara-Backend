package dev.khmercraft.pos.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;

/** One returned product of a refund (§21.4 {@code pos_refund_lines}). */
@Entity
@Table(name = "pos_refund_lines")
public class PosRefundLine {

    @Id
    private UUID id;

    @Column(name = "refund_id", nullable = false)
    private UUID refundId;

    @Column(name = "product_id", nullable = false)
    private UUID productId;

    @Column(name = "product_name", nullable = false, length = 200)
    private String productName;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "line_total", nullable = false, precision = 14, scale = 2)
    private BigDecimal lineTotal;

    @Column(name = "return_to_inventory", nullable = false)
    private boolean returnToInventory;

    protected PosRefundLine() {
    }

    public PosRefundLine(UUID id, UUID refundId, UUID productId, String productName, int quantity, BigDecimal lineTotal,
            boolean returnToInventory) {
        this.id = id;
        this.refundId = refundId;
        this.productId = productId;
        this.productName = productName;
        this.quantity = quantity;
        this.lineTotal = lineTotal;
        this.returnToInventory = returnToInventory;
    }

    public UUID getId() {
        return id;
    }

    public UUID getRefundId() {
        return refundId;
    }

    public UUID getProductId() {
        return productId;
    }

    public String getProductName() {
        return productName;
    }

    public int getQuantity() {
        return quantity;
    }

    public BigDecimal getLineTotal() {
        return lineTotal;
    }

    public boolean isReturnToInventory() {
        return returnToInventory;
    }
}
