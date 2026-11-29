package io.reconguard.reconciliation.repository;

import io.reconguard.reconciliation.domain.GatewayProfile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface GatewayProfileRepository extends JpaRepository<GatewayProfile, GatewayProfile.Key> {
}
