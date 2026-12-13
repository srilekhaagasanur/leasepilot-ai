package com.leasepilot.backend.dto;

import java.time.Instant;
import java.util.List;

import com.leasepilot.backend.model.LeaseDocumentStatus;
import com.leasepilot.backend.service.TenantOnboardingService.Clause;

// An uploaded lease PDF and the clauses found in it (empty until the AI has read it)
public record LeaseDocumentResponse(
        Long id,
        Long inviteId,
        String fileName,
        LeaseDocumentStatus status,
        List<Clause> clauses,
        // Why reading failed (FAILED), or why nothing was found (NO_CLAUSES)
        String error,
        Instant uploadedAt,
        Instant appliedAt) {
}
