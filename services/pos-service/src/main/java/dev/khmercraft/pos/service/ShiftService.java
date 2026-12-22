package dev.khmercraft.pos.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.pos.client.StoreClient.StoreSummary;
import dev.khmercraft.pos.domain.PosCashMovement;
import dev.khmercraft.pos.domain.PosCashMovementType;
import dev.khmercraft.pos.domain.PosRegister;
import dev.khmercraft.pos.domain.PosShift;
import dev.khmercraft.pos.domain.PosShiftStatus;
import dev.khmercraft.pos.domain.ShiftReconciliation;
import dev.khmercraft.pos.repo.PosCashMovementRepository;
import dev.khmercraft.pos.repo.PosOrderRepository;
import dev.khmercraft.pos.repo.PosRegisterRepository;
import dev.khmercraft.pos.repo.PosShiftRepository;
import dev.khmercraft.security.CurrentUser;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Shifts and the cash drawer (§20.10, P11-T3). One open shift per register (partial unique index, POS-1);
 * close is guarded by a row lock and {@code @Version}, so two closes never both succeed (P11-T11). Like the
 * legacy POS, close and cash movements act on the store's most recently opened shift.
 */
@Service
public class ShiftService {

    static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int NOTES_MAX = 500;
    private static final int REASON_MAX = 300;

    private final PosShiftRepository shifts;
    private final PosRegisterRepository registers;
    private final PosCashMovementRepository movements;
    private final PosOrderRepository orders;
    private final RegisterService registerService;
    private final PosStores stores;
    private final PosEvents events;
    private final IdGenerator ids;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public ShiftService(PosShiftRepository shifts, PosRegisterRepository registers, PosCashMovementRepository movements,
            PosOrderRepository orders, RegisterService registerService, PosStores stores, PosEvents events,
            IdGenerator ids, Clock clock, PlatformTransactionManager transactionManager) {
        this.shifts = shifts;
        this.registers = registers;
        this.movements = movements;
        this.orders = orders;
        this.registerService = registerService;
        this.stores = stores;
        this.events = events;
        this.ids = ids;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** A shift with its cash movements and the ids of its sales, as the legacy shift document carried them. */
    public record ShiftDetail(PosShift shift, List<PosCashMovement> movements, List<UUID> orderIds) {
    }

    public record ShiftPage(List<ShiftDetail> shifts, long total, int page, int totalPages) {
    }

    public record OpenInput(BigDecimal startingCash, String registerId, String notes) {
    }

    public record CloseInput(BigDecimal actualCash, String notes) {
    }

    public record MovementInput(String type, BigDecimal amount, String reason) {
    }

    /** The open shift of {@code registerId}, or of the store when none is named; empty when nothing is open. */
    public Optional<ShiftDetail> current(CurrentUser caller, UUID storeId, String registerId) {
        stores.owned(caller, storeId);
        UUID register = uuidOrNull(registerId);
        Optional<PosShift> open = register != null
                ? shifts.findFirstByStoreIdAndRegisterIdAndStatusOrderByOpenedAtDesc(storeId, register, PosShiftStatus.OPEN)
                : latestOpen(storeId);
        return open.map(shift -> details(List.of(shift)).get(0));
    }

    public ShiftDetail open(CurrentUser caller, UUID storeId, OpenInput input) {
        StoreSummary store = stores.owned(caller, storeId);
        Problems problems = new Problems();
        BigDecimal startingCash = input.startingCash() == null ? BigDecimal.ZERO : input.startingCash();
        if (startingCash.signum() < 0) {
            problems.add("startingCash", "must be zero or more");
        }
        String notes = problems.text("notes", input.notes(), NOTES_MAX);
        problems.throwIfAny();

        UUID requested = uuidOrNull(input.registerId());
        PosRegister register = Optional.ofNullable(requested)
                .flatMap(id -> registers.findByIdAndStoreId(id, storeId))
                .orElseGet(() -> registerService.provisioned(store).get(0));
        String cashier = PosStores.cashierName(store);
        Instant now = clock.instant();
        try {
            PosShift opened = transaction.execute(tx -> {
                if (shifts.findFirstByStoreIdAndRegisterIdAndStatusOrderByOpenedAtDesc(
                        storeId, register.getId(), PosShiftStatus.OPEN).isPresent()) {
                    throw alreadyOpen(register);
                }
                PosShift shift = shifts.saveAndFlush(new PosShift(ids.nextId(), storeId, caller.id(), register,
                        caller.id(), cashier, startingCash, notes, now));
                if (shift.getStartingCash().signum() > 0) {
                    // The legacy shift starts with an "Opening float" movement; it is a record, not cash in.
                    movements.save(new PosCashMovement(ids.nextId(), shift.getId(), PosCashMovementType.IN,
                            shift.getStartingCash(), "Opening float", caller.id(), cashier, now));
                }
                PosRegister locked = registers.findById(register.getId()).orElseThrow();
                locked.shiftOpened(shift.getId(), caller.id(), now);
                return shift;
            });
            return details(List.of(opened)).get(0);
        } catch (DataIntegrityViolationException raced) {
            throw alreadyOpen(register);
        }
    }

    public ShiftDetail close(CurrentUser caller, UUID storeId, CloseInput input) {
        stores.owned(caller, storeId);
        PosShift open = latestOpen(storeId)
                .orElseThrow(() -> new PlatformException(ErrorCode.NOT_FOUND, "No open register shift found to close"));
        Problems problems = new Problems();
        if (input.actualCash() == null) {
            problems.add("actualCash", "is required");
        } else if (input.actualCash().signum() < 0) {
            problems.add("actualCash", "must be zero or more");
        }
        String notes = problems.text("notes", input.notes(), NOTES_MAX);
        problems.throwIfAny();
        try {
            PosShift closed = transaction.execute(tx -> {
                PosShift shift = shifts.lockById(open.getId()).orElseThrow();
                if (!shift.isOpen()) {
                    throw alreadyClosed();
                }
                Instant now = clock.instant();
                shift.close(input.actualCash(), notes, now);
                shifts.saveAndFlush(shift);
                if (shift.getRegisterId() != null) {
                    registers.findById(shift.getRegisterId()).ifPresent(register -> register.shiftClosed(now));
                }
                events.shiftClosed(shift);
                return shift;
            });
            return details(List.of(closed)).get(0);
        } catch (ObjectOptimisticLockingFailureException raced) {
            throw alreadyClosed();
        }
    }

    public ShiftDetail movement(CurrentUser caller, UUID storeId, MovementInput input) {
        StoreSummary store = stores.owned(caller, storeId);
        PosShift open = latestOpen(storeId)
                .orElseThrow(() -> new PlatformException(ErrorCode.NOT_FOUND, "No active shift found. Open a shift first."));
        Problems problems = new Problems();
        PosCashMovementType type = Problems.parseEnum(PosCashMovementType.class, input.type());
        if (type == null) {
            problems.add("type", "must be IN, OUT or ADJUSTMENT");
        }
        String reason = problems.text("reason", input.reason(), REASON_MAX);
        problems.throwIfAny();
        if (input.amount() == null || input.amount().signum() <= 0) {
            throw new PlatformException(ErrorCode.INVALID_AMOUNT, "Cash movement amount must be greater than zero.");
        }
        try {
            PosShift changed = transaction.execute(tx -> {
                PosShift shift = shifts.lockById(open.getId()).orElseThrow();
                if (!shift.isOpen()) {
                    throw new PlatformException(ErrorCode.NOT_FOUND, "No active shift found. Open a shift first.");
                }
                Instant now = clock.instant();
                shift.apply(ShiftReconciliation.movement(shift.drawer(), type, input.amount()), now);
                movements.save(new PosCashMovement(ids.nextId(), shift.getId(), type,
                        input.amount().setScale(2, RoundingMode.HALF_UP),
                        reason != null ? reason : "Cash " + type.name(), caller.id(), PosStores.cashierName(store), now));
                return shifts.saveAndFlush(shift);
            });
            return details(List.of(changed)).get(0);
        } catch (ObjectOptimisticLockingFailureException raced) {
            throw alreadyClosed();
        }
    }

    public ShiftPage list(CurrentUser caller, UUID storeId, Integer page, Integer limit) {
        stores.owned(caller, storeId);
        int size = limit == null || limit < 1 ? DEFAULT_PAGE_SIZE : Math.min(limit, MAX_PAGE_SIZE);
        int number = page == null || page < 1 ? 1 : page;
        Page<PosShift> found = shifts.findByStoreIdOrderByOpenedAtDesc(storeId, PageRequest.of(number - 1, size));
        int totalPages = (int) ((found.getTotalElements() + size - 1) / size);
        return new ShiftPage(details(found.getContent()), found.getTotalElements(), number, totalPages);
    }

    /** The store's most recently opened shift that is still open. */
    Optional<PosShift> latestOpen(UUID storeId) {
        return shifts.findByStoreIdAndStatusOrderByOpenedAtDesc(storeId, PosShiftStatus.OPEN).stream().findFirst();
    }

    List<ShiftDetail> details(List<PosShift> found) {
        if (found.isEmpty()) {
            return List.of();
        }
        Collection<UUID> shiftIds = found.stream().map(PosShift::getId).toList();
        Map<UUID, List<PosCashMovement>> movementsByShift = movements.findByShiftIdInOrderByCreatedAtAscIdAsc(shiftIds)
                .stream().collect(Collectors.groupingBy(PosCashMovement::getShiftId));
        return found.stream()
                .map(shift -> new ShiftDetail(shift, movementsByShift.getOrDefault(shift.getId(), List.of()),
                        orders.idsOfShift(shift.getId())))
                .toList();
    }

    static UUID uuidOrNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException notAnId) {
            return null;
        }
    }

    private static PlatformException alreadyOpen(PosRegister register) {
        return new PlatformException(ErrorCode.SHIFT_ALREADY_OPEN, "A shift is already open for register " + register.getName());
    }

    private static PlatformException alreadyClosed() {
        return new PlatformException(ErrorCode.ILLEGAL_TRANSITION, "This shift was closed or changed by another request");
    }
}
