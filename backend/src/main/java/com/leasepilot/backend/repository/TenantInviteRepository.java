package com.leasepilot.backend.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import com.leasepilot.backend.model.TenantInvite;

public interface TenantInviteRepository extends JpaRepository<TenantInvite, Long> {
    List<TenantInvite> findByUnitIdOrderByCreatedAt(Long unitId);
    // The invite waiting for this email to sign up (at most one, enforced when inviting)
    Optional<TenantInvite> findFirstByEmailAndAcceptedAtIsNull(String email);

    // With the unit's property and owner loaded, for ownership checks outside a transaction
    @EntityGraph(attributePaths = {"unit", "unit.property", "unit.property.manager"})
    Optional<TenantInvite> findWithUnitById(Long id);
    boolean existsByEmailAndAcceptedAtIsNull(String email);
}
