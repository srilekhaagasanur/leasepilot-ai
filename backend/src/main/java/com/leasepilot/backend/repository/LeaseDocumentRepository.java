package com.leasepilot.backend.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import com.leasepilot.backend.model.LeaseDocument;
import com.leasepilot.backend.model.LeaseDocumentStatus;

public interface LeaseDocumentRepository extends JpaRepository<LeaseDocument, Long> {

    // The newest upload for a tenant (what the Properties tab shows)
    Optional<LeaseDocument> findFirstByInviteIdOrderByCreatedAtDescIdDesc(Long inviteId);

    // The lease the owner approved most recently (used when the tenant signs up)
    Optional<LeaseDocument> findFirstByInviteIdAndStatusOrderByAppliedAtDesc(Long inviteId, LeaseDocumentStatus status);

    List<LeaseDocument> findByInviteId(Long inviteId);

    // With the unit, property, and owner loaded, for the background reader and ownership checks
    @EntityGraph(attributePaths = {"invite", "invite.unit", "invite.unit.property", "invite.unit.property.manager"})
    Optional<LeaseDocument> findWithDetailsById(Long id);

    List<LeaseDocument> findByStatus(LeaseDocumentStatus status);
}
