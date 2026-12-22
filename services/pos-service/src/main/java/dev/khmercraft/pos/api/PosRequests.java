package dev.khmercraft.pos.api;

import dev.khmercraft.pos.service.KhqrService.GenerateInput;
import dev.khmercraft.pos.service.KhqrService.SettingsInput;
import dev.khmercraft.pos.service.RefundService.RefundInput;
import dev.khmercraft.pos.service.RefundService.RefundItem;
import dev.khmercraft.pos.service.RegisterService.RegisterInput;
import dev.khmercraft.pos.service.SaleService.SaleInput;
import dev.khmercraft.pos.service.SaleService.SaleItem;
import dev.khmercraft.pos.service.ShiftService.CloseInput;
import dev.khmercraft.pos.service.ShiftService.MovementInput;
import dev.khmercraft.pos.service.ShiftService.OpenInput;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Request bodies of §20.10. Ids arrive as text and are checked by the services, so a malformed one is a field
 * error, not an unreadable body. Fields the legacy client sent but the server must work out itself (an item
 * {@code price}, a refund {@code refundAmount}) are ignored (A-10).
 */
public final class PosRequests {

    private PosRequests() {
    }

    public record RegisterRequest(String name, String registerNumber, String location, String status,
            Map<String, Object> settings) {

        RegisterInput toInput() {
            return new RegisterInput(name, registerNumber, location, status, settings);
        }
    }

    public record OpenShiftRequest(BigDecimal startingCash, String registerId, String notes) {

        OpenInput toInput() {
            return new OpenInput(startingCash, registerId, notes);
        }
    }

    public record CloseShiftRequest(BigDecimal actualCash, String notes) {

        CloseInput toInput() {
            return new CloseInput(actualCash, notes);
        }
    }

    public record CashMovementRequest(String type, BigDecimal amount, String reason) {

        MovementInput toInput() {
            return new MovementInput(type, amount, reason);
        }
    }

    public record SaleItemRequest(String productId, Integer quantity, String variant) {
    }

    /** {@code paymentTranId}: a KHQR already shown for this sale (legacy client field, Q-103). */
    public record SaleRequest(
            List<SaleItemRequest> items, String paymentMethod, BigDecimal cashReceived, BigDecimal discountAmount,
            String discountCode, BigDecimal taxAmount, String customerName, String customerPhone, String customerId,
            String registerId, String notes, String paymentTranId) {

        SaleInput toInput() {
            List<SaleItem> lines = items == null ? null
                    : items.stream().map(i -> i == null ? null : new SaleItem(i.productId(), i.quantity(), i.variant())).toList();
            return new SaleInput(lines, paymentMethod, cashReceived, discountAmount, discountCode, taxAmount, customerName,
                    customerPhone, customerId, registerId, notes, paymentTranId);
        }
    }

    /** {@code returnToInventory} defaults to true, as in the legacy POS. */
    public record RefundItemRequest(String productId, Integer quantity, Boolean returnToInventory) {
    }

    public record RefundRequest(List<RefundItemRequest> items, String reason, String refundMethod) {

        RefundInput toInput() {
            List<RefundItem> lines = items == null ? null
                    : items.stream().map(i -> i == null ? null : new RefundItem(i.productId(), i.quantity(), i.returnToInventory()))
                            .toList();
            return new RefundInput(lines, reason, refundMethod);
        }
    }

    public record VoidRequest(String reason) {
    }

    public record KhqrSettingsRequest(String bakongAccountId, String merchantName, String city) {

        SettingsInput toInput() {
            return new SettingsInput(bakongAccountId, merchantName, city);
        }
    }

    /** {@code items} of the legacy request only labelled a PayWay charge; the amount is what is charged. */
    public record KhqrGenerateRequest(BigDecimal amount, String customerName, String customerPhone) {

        GenerateInput toInput() {
            return new GenerateInput(amount, customerName, customerPhone);
        }
    }
}
