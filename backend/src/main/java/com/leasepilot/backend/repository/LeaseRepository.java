package com.leasepilot.backend.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.leasepilot.backend.model.Lease;

public interface LeaseRepository extends JpaRepository<Lease, Long> {

    Optional<Lease> findFirstByUnitIdOrderByStartDateDesc(Long unitId);

    // A tenant's newest lease for a unit (a new one is added when the owner uploads the real lease)
    Optional<Lease> findFirstByUnitIdAndTenantIdOrderByIdDesc(Long unitId, Long tenantId);
    List<Lease> findByUnitId(Long unitId);
}
