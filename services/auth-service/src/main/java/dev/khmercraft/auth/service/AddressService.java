package dev.khmercraft.auth.service;

import dev.khmercraft.auth.api.AddressRequest;
import dev.khmercraft.auth.api.AddressUpdateRequest;
import dev.khmercraft.auth.domain.UserAddress;
import dev.khmercraft.auth.repo.UserAddressRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.security.CurrentUser;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Buyer address book (spec §9 row 37, §20.16): max 20 active addresses, at most one default, soft
 * delete. Every lookup is scoped to the caller, so a foreign address is a {@code 404} (A-7, BR-56).
 */
@Service
public class AddressService {

    static final int MAX_ADDRESSES = 20;

    private final UserAddressRepository addressRepository;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public AddressService(UserAddressRepository addressRepository, IdGenerator idGenerator, Clock clock) {
        this.addressRepository = addressRepository;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<UserAddress> list(CurrentUser caller) {
        return addressRepository.findActiveByUser(caller.id());
    }

    @Transactional
    public UserAddress create(CurrentUser caller, AddressRequest request) {
        long existing = addressRepository.countByUserIdAndDeletedAtIsNull(caller.id());
        if (existing >= MAX_ADDRESSES) {
            throw new PlatformException(
                    ErrorCode.ADDRESS_LIMIT, "Address book is limited to " + MAX_ADDRESSES + " addresses");
        }
        boolean makeDefault = Boolean.TRUE.equals(request.isDefault()) || existing == 0;
        if (makeDefault) {
            addressRepository.clearDefault(caller.id());
        }
        UserAddress address = UserAddress.create(
                idGenerator.nextId(),
                caller.id(),
                request.label().trim(),
                request.fullName().trim(),
                request.phone().trim(),
                request.province().trim(),
                request.city().trim(),
                request.address().trim(),
                normalizeOptional(request.note()),
                makeDefault);
        return addressRepository.save(address);
    }

    @Transactional
    public UserAddress update(CurrentUser caller, UUID addressId, AddressUpdateRequest request) {
        UserAddress address = requireOwned(caller.id(), addressId);

        String label = request.label() == null ? address.getLabel() : request.label().trim();
        String fullName = request.fullName() == null ? address.getFullName() : request.fullName().trim();
        String phone = request.phone() == null ? address.getPhone() : request.phone().trim();
        String province = request.province() == null ? address.getProvince() : request.province().trim();
        String city = request.city() == null ? address.getCity() : request.city().trim();
        String line = request.address() == null ? address.getAddress() : request.address().trim();
        String note = request.note() == null ? address.getNote() : normalizeOptional(request.note());
        address.updateDetails(label, fullName, phone, province, city, line, note);
        addressRepository.saveAndFlush(address);

        if (Boolean.TRUE.equals(request.isDefault())) {
            addressRepository.clearDefault(caller.id());
            addressRepository.markDefault(caller.id(), addressId);
        } else if (Boolean.FALSE.equals(request.isDefault())) {
            address.markDefault(false);
            addressRepository.save(address);
        }
        return requireOwned(caller.id(), addressId);
    }

    @Transactional
    public void delete(CurrentUser caller, UUID addressId) {
        UserAddress address = requireOwned(caller.id(), addressId);
        boolean wasDefault = address.isDefaultAddress();
        address.softDelete(clock.instant());
        addressRepository.saveAndFlush(address);

        // Keep the "one default" intent: if the deleted address was the default and others remain,
        // the oldest remaining address becomes the default. (Not specified by §20.16; see Q-52.)
        if (wasDefault) {
            addressRepository.findFirstByUserIdAndDeletedAtIsNullOrderByCreatedAtAsc(caller.id())
                    .ifPresent(next -> {
                        next.markDefault(true);
                        addressRepository.save(next);
                    });
        }
    }

    @Transactional
    public UserAddress setDefault(CurrentUser caller, UUID addressId) {
        requireOwned(caller.id(), addressId);
        addressRepository.clearDefault(caller.id());
        addressRepository.markDefault(caller.id(), addressId);
        return requireOwned(caller.id(), addressId);
    }

    private UserAddress requireOwned(UUID userId, UUID addressId) {
        return addressRepository.findByIdAndUserIdAndDeletedAtIsNull(addressId, userId)
                .orElseThrow(() -> new PlatformException(
                        ErrorCode.ADDRESS_NOT_FOUND, "Address not found"));
    }

    private static String normalizeOptional(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

}
