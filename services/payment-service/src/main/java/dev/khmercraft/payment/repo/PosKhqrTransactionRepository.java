package dev.khmercraft.payment.repo;

import dev.khmercraft.payment.domain.PosKhqrTransaction;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface PosKhqrTransactionRepository extends JpaRepository<PosKhqrTransaction, UUID> {

    Optional<PosKhqrTransaction> findByTranIdAndStoreId(String tranId, UUID storeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from PosKhqrTransaction t where t.tranId = :tranId and t.storeId = :storeId")
    Optional<PosKhqrTransaction> lockByTranIdAndStoreId(String tranId, UUID storeId);
}
