package dev.khmercraft.support.repo;

import dev.khmercraft.support.domain.SupportMessage;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SupportMessageRepository extends JpaRepository<SupportMessage, UUID> {

    /** Oldest first: the thread in the order it was written. */
    List<SupportMessage> findByCaseIdInOrderByCreatedAtAscIdAsc(Collection<UUID> caseIds);
}
