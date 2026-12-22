package dev.khmercraft.pos.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.pos.client.StoreClient.StoreSummary;
import dev.khmercraft.pos.domain.PosRegister;
import dev.khmercraft.pos.domain.PosRegisterStatus;
import dev.khmercraft.pos.repo.PosRegisterRepository;
import dev.khmercraft.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Registers of a store (§20.10, P11-T2); register numbers are unique per store (POS-10). */
@Service
public class RegisterService {

    static final String DEFAULT_LOCATION = "Front Counter";
    private static final String ARTISANS = "Thank you for supporting Cambodian artisans!";
    private static final int NAME_MAX = 80;
    private static final int NUMBER_MAX = 40;
    private static final int LOCATION_MAX = 120;
    private static final int RECEIPT_TEXT_MAX = 200;
    private static final BigDecimal MAX_TAX_RATE = BigDecimal.valueOf(100);
    private static final TypeReference<Map<String, Object>> SETTINGS = new TypeReference<>() {
    };

    private final PosRegisterRepository registers;
    private final PosStores stores;
    private final ObjectMapper objectMapper;
    private final IdGenerator ids;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public RegisterService(PosRegisterRepository registers, PosStores stores, ObjectMapper objectMapper, IdGenerator ids,
            Clock clock, PlatformTransactionManager transactionManager) {
        this.registers = registers;
        this.stores = stores;
        this.objectMapper = objectMapper;
        this.ids = ids;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** A register with its settings read back from JSON. */
    public record RegisterDetail(PosRegister register, Map<String, Object> settings) {
    }

    public record RegisterInput(String name, String registerNumber, String location, String status, Map<String, Object> settings) {
    }

    /** A store with no register gets "Main Register" ({@code REG-01}) on first look, as in the legacy POS. */
    public List<RegisterDetail> list(CurrentUser caller, UUID storeId) {
        StoreSummary store = stores.owned(caller, storeId);
        return provisioned(store).stream().map(this::detail).toList();
    }

    public RegisterDetail create(CurrentUser caller, UUID storeId, RegisterInput input) {
        StoreSummary store = stores.owned(caller, storeId);
        Problems problems = new Problems();
        String name = problems.required("name", input.name(), 1, NAME_MAX);
        String number = problems.text("registerNumber", input.registerNumber(), NUMBER_MAX);
        String location = problems.text("location", input.location(), LOCATION_MAX);
        Map<String, Object> settings = mergeSettings(problems, defaults(store.name(), ARTISANS), input.settings());
        problems.throwIfAny();

        String registerNumber = number != null ? number : "REG-%02d".formatted(registers.countByStoreId(storeId) + 1);
        if (registers.existsByStoreIdAndRegisterNumber(storeId, registerNumber)) {
            throw numberTaken(registerNumber);
        }
        PosRegister register = new PosRegister(ids.nextId(), storeId, name, registerNumber,
                location != null ? location : DEFAULT_LOCATION, json(settings), clock.instant());
        try {
            transaction.executeWithoutResult(tx -> registers.save(register));
        } catch (DataIntegrityViolationException raced) {
            throw numberTaken(registerNumber);
        }
        return detail(register);
    }

    public RegisterDetail update(CurrentUser caller, UUID storeId, UUID registerId, RegisterInput input) {
        stores.owned(caller, storeId);
        Problems problems = new Problems();
        String name = problems.text("name", input.name(), NAME_MAX);
        String location = problems.text("location", input.location(), LOCATION_MAX);
        PosRegisterStatus status = null;
        if (input.status() != null) {
            status = Problems.parseEnum(PosRegisterStatus.class, input.status());
            if (status == null) {
                problems.add("status", "must be ACTIVE, INACTIVE or MAINTENANCE");
            }
        }
        problems.throwIfAny();
        PosRegisterStatus newStatus = status;
        return transaction.execute(tx -> {
            PosRegister register = registers.findByIdAndStoreId(registerId, storeId)
                    .orElseThrow(() -> new PlatformException(ErrorCode.NOT_FOUND, "POS Register not found"));
            String settings = null;
            if (input.settings() != null) {
                Problems settingProblems = new Problems();
                Map<String, Object> merged = mergeSettings(settingProblems, read(register.getSettings()), input.settings());
                settingProblems.throwIfAny();
                settings = json(merged);
            }
            register.update(name, location, newStatus, settings, clock.instant());
            return detail(registers.save(register));
        });
    }

    /** The store's registers, creating the default one when there is none. */
    List<PosRegister> provisioned(StoreSummary store) {
        List<PosRegister> found = registers.findByStoreIdOrderByCreatedAtAsc(store.id());
        if (!found.isEmpty()) {
            return found;
        }
        PosRegister main = new PosRegister(ids.nextId(), store.id(), "Main Register", "REG-01", DEFAULT_LOCATION,
                json(defaults(store.name(), ARTISANS + " Handcrafted with pride.")), clock.instant());
        try {
            transaction.executeWithoutResult(tx -> registers.save(main));
        } catch (DataIntegrityViolationException raced) {
            // Another request provisioned it first.
        }
        return registers.findByStoreIdOrderByCreatedAtAsc(store.id());
    }

    RegisterDetail detail(PosRegister register) {
        return new RegisterDetail(register, read(register.getSettings()));
    }

    /**
     * The legacy settings fields; others are dropped. A wrong type is a validation problem.
     * {@code defaultTaxRate} is 0–100, the receipt texts at most 200 characters.
     */
    private static Map<String, Object> mergeSettings(Problems problems, Map<String, Object> current, Map<String, Object> changes) {
        Map<String, Object> merged = new LinkedHashMap<>(current);
        if (changes == null) {
            return merged;
        }
        for (String key : List.of("receiptHeader", "receiptFooter")) {
            if (changes.containsKey(key)) {
                Object value = changes.get(key);
                if (value instanceof String text && text.length() <= RECEIPT_TEXT_MAX) {
                    merged.put(key, text);
                } else {
                    problems.add("settings." + key, "must be text of at most " + RECEIPT_TEXT_MAX + " characters");
                }
            }
        }
        if (changes.containsKey("defaultTaxRate")) {
            Object value = changes.get("defaultTaxRate");
            BigDecimal rate = value instanceof Number number ? new BigDecimal(number.toString()) : null;
            if (rate == null || rate.signum() < 0 || rate.compareTo(MAX_TAX_RATE) > 0) {
                problems.add("settings.defaultTaxRate", "must be a number from 0 to 100");
            } else {
                merged.put("defaultTaxRate", value);
            }
        }
        for (String key : List.of("allowCash", "allowKhqr", "autoPrintReceipt", "requireCustomer")) {
            if (changes.containsKey(key)) {
                if (changes.get(key) instanceof Boolean flag) {
                    merged.put(key, flag);
                } else {
                    problems.add("settings." + key, "must be true or false");
                }
            }
        }
        return merged;
    }

    private static Map<String, Object> defaults(String storeName, String footer) {
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("receiptHeader", "Welcome to " + Objects.requireNonNullElse(storeName, "our store") + "!");
        settings.put("receiptFooter", footer);
        settings.put("defaultTaxRate", 0);
        settings.put("allowCash", true);
        settings.put("allowKhqr", true);
        settings.put("autoPrintReceipt", false);
        settings.put("requireCustomer", false);
        return settings;
    }

    private Map<String, Object> read(String json) {
        try {
            return json == null ? new LinkedHashMap<>() : objectMapper.readValue(json, SETTINGS);
        } catch (JsonProcessingException broken) {
            throw new IllegalStateException("Stored register settings are not JSON", broken);
        }
    }

    private String json(Map<String, Object> settings) {
        try {
            return objectMapper.writeValueAsString(settings);
        } catch (JsonProcessingException broken) {
            throw new IllegalStateException("Register settings cannot be written", broken);
        }
    }

    private static PlatformException numberTaken(String number) {
        return new PlatformException(ErrorCode.REGISTER_NUMBER_TAKEN,
                "Register number " + number + " is already used in this store");
    }
}
