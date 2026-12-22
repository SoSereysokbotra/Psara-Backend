package dev.khmercraft.payment.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.common.domain.Money;
import dev.khmercraft.payment.config.PaywayProperties;
import dev.khmercraft.payment.domain.PosKhqrTransaction;
import dev.khmercraft.payment.payway.PaywayClient;
import dev.khmercraft.payment.payway.PaywayClient.CheckOutcome;
import dev.khmercraft.payment.payway.PaywayClient.CheckResult;
import dev.khmercraft.payment.payway.PaywayClient.ItemLine;
import dev.khmercraft.payment.payway.PaywayClient.PurchaseRequest;
import dev.khmercraft.payment.payway.PaywayClient.PurchaseResult;
import dev.khmercraft.payment.payway.PaywayTranIdGenerator;
import dev.khmercraft.payment.repo.PosKhqrTransactionRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * POS KHQR transactions for pos-service (P11-T10, Q-103). A {@code BAKONG} KHQR is built by pos-service and
 * only recorded here; a {@code PAYWAY} one is opened with PayWay, which is asked again while it is pending.
 * Every lookup names the store: a transaction of another store is not found. PayWay is never called inside a
 * transaction (A-6).
 */
@Service
public class PosKhqrService {

    private static final Logger log = LoggerFactory.getLogger(PosKhqrService.class);
    public static final String BAKONG = "BAKONG";
    public static final String PAYWAY = "PAYWAY";
    private static final Set<String> SOURCES = Set.of("MANUAL", "SIMULATED");
    private static final int TRAN_ID_MAX = 40;

    private final PosKhqrTransactionRepository transactions;
    private final PaywayClient payway;
    private final PaywayTranIdGenerator tranIds;
    private final PaywayProperties paywayProperties;
    private final IdGenerator ids;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public PosKhqrService(PosKhqrTransactionRepository transactions, PaywayClient payway, PaywayTranIdGenerator tranIds,
            PaywayProperties paywayProperties, IdGenerator ids, Clock clock, PlatformTransactionManager transactionManager) {
        this.transactions = transactions;
        this.payway = payway;
        this.tranIds = tranIds;
        this.paywayProperties = paywayProperties;
        this.ids = ids;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public record NewKhqr(
            UUID storeId, String mode, String tranId, BigDecimal amount, String qrString, Instant expiresAt, String label,
            String customerName, String customerPhone) {
    }

    /** {@code 409 KHQR_NOT_SET_UP} for PAYWAY while PayWay is off (§20.10). */
    public PosKhqrTransaction create(NewKhqr request) {
        BigDecimal amount = new Money(request.amount()).amount();
        if (amount.signum() <= 0) {
            throw new PlatformException(ErrorCode.INVALID_AMOUNT, "Invalid amount for POS KHQR payment");
        }
        if (BAKONG.equals(request.mode())) {
            if (request.tranId() == null || request.tranId().isBlank() || request.tranId().length() > TRAN_ID_MAX
                    || request.qrString() == null || request.qrString().isBlank()) {
                throw new PlatformException(ErrorCode.VALIDATION_ERROR, "A Bakong KHQR needs its tranId and qrString");
            }
            Instant now = clock.instant();
            return save(new PosKhqrTransaction(ids.nextId(), request.storeId(), request.tranId(), BAKONG, amount,
                    request.qrString(), null, request.expiresAt(), null, now));
        }
        if (!PAYWAY.equals(request.mode())) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "mode must be BAKONG or PAYWAY");
        }
        if (!paywayProperties.enabled()) {
            throw new PlatformException(ErrorCode.KHQR_NOT_SET_UP,
                    "Add your Bakong account (e.g. yourname@aba) in POS settings to accept KHQR");
        }
        String tranId = tranIds.nextTranId();
        String label = request.label() == null || request.label().isBlank() ? "In-Store POS Sale" : request.label().trim();
        PurchaseResult purchase = payway.purchase(new PurchaseRequest(tranId, amount,
                List.of(new ItemLine(label.length() > 50 ? label.substring(0, 50) : label, 1, amount)),
                request.customerName() == null ? "POS Customer" : request.customerName(), null, null, request.customerPhone()));
        return save(new PosKhqrTransaction(ids.nextId(), request.storeId(), tranId, PAYWAY, amount, purchase.qrString(),
                purchase.deeplink(), purchase.expiresAt(), purchase.rawResponseJson(), clock.instant()));
    }

    /**
     * The transaction now. A pending PayWay one is checked with PayWay first; past its expiry and still unpaid it
     * is {@code EXPIRED}. A Bakong KHQR never expires here: the money goes to the seller, who confirms it.
     */
    public PosKhqrTransaction find(UUID storeId, String tranId) {
        PosKhqrTransaction found = transactions.findByTranIdAndStoreId(tranId, storeId).orElseThrow(PosKhqrService::notFound);
        if (!found.isPending() || !PAYWAY.equals(found.getMode())) {
            return found;
        }
        CheckResult checked;
        try {
            checked = payway.checkTransaction(tranId);
        } catch (PlatformException unavailable) {
            log.warn("PayWay check for POS KHQR {} failed: {}", tranId, unavailable.errorCode());
            return found;
        }
        return Objects.requireNonNull(transaction.execute(tx -> {
            PosKhqrTransaction locked = transactions.lockByTranIdAndStoreId(tranId, storeId).orElseThrow();
            if (!locked.isPending()) {
                return locked;
            }
            Instant now = clock.instant();
            if (checked.outcome() == CheckOutcome.PAID) {
                locked.paid("GATEWAY", now, checked.rawResponseJson());
            } else if (checked.outcome() == CheckOutcome.FAILED
                    || locked.getExpiresAt() != null && now.isAfter(locked.getExpiresAt())) {
                locked.expired();
            }
            return locked;
        }));
    }

    /**
     * Marks a pending KHQR paid: {@code MANUAL} (the cashier saw a Bakong transfer; Bakong only) or
     * {@code SIMULATED} (dev). Already paid is answered as it is; an expired or PayWay one cannot be confirmed
     * by hand ({@code 409 KHQR_EXPIRED}, {@code 409 ILLEGAL_TRANSITION}).
     */
    public PosKhqrTransaction confirm(UUID storeId, String tranId, String source) {
        if (source == null || !SOURCES.contains(source)) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "source must be MANUAL or SIMULATED");
        }
        return Objects.requireNonNull(transaction.execute(tx -> {
            PosKhqrTransaction locked = transactions.lockByTranIdAndStoreId(tranId, storeId).orElseThrow(PosKhqrService::notFound);
            if (PosKhqrTransaction.PAID.equals(locked.getStatus())) {
                return locked;
            }
            if (!locked.isPending()) {
                throw new PlatformException(ErrorCode.KHQR_EXPIRED, "This KHQR can no longer be confirmed");
            }
            if ("MANUAL".equals(source) && !BAKONG.equals(locked.getMode())) {
                throw new PlatformException(ErrorCode.ILLEGAL_TRANSITION, "A PayWay KHQR is confirmed by PayWay, not by hand");
            }
            locked.paid(source, clock.instant(), null);
            return locked;
        }));
    }

    private PosKhqrTransaction save(PosKhqrTransaction created) {
        return Objects.requireNonNull(transaction.execute(tx -> transactions.save(created)));
    }

    private static PlatformException notFound() {
        return new PlatformException(ErrorCode.NOT_FOUND, "KHQR transaction not found");
    }
}
