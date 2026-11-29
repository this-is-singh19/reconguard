package io.reconguard.reconciliation.repository;

import io.reconguard.reconciliation.domain.InboxMessage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface InboxMessageRepository extends JpaRepository<InboxMessage, InboxMessage.Key> {
}
