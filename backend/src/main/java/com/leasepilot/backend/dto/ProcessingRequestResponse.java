package com.leasepilot.backend.dto;

import java.time.Instant;

import com.leasepilot.backend.model.AiStatus;
import com.leasepilot.backend.model.MaintenanceRequest;

// A request that doesn't have a draft: the AI is still working on it, couldn't finish,
// or found it isn't about maintenance (status NOT_MAINTENANCE)
public record ProcessingRequestResponse(
        Long requestId,
        String unitNumber,
        String propertyName,
        String tenantName,
        String description,
        // The AI's one-line summary (null until the AI has read the report)
        String aiSummary,
        boolean hasPhoto,
        boolean hasVoiceNote,
        Instant reportedAt,
        AiStatus aiStatus,
        // Why it failed (only when aiStatus is FAILED)
        String aiError) {

    public static ProcessingRequestResponse from(MaintenanceRequest r) {
        return new ProcessingRequestResponse(r.getId(), r.getUnit().getUnitNumber(), r.getUnit().getProperty().getName(),
                r.getTenant().getFullName(), r.getDescription(), r.getAiSummary(), r.getPhotoPath() != null, r.getVoiceNotePath() != null,
                r.getCreatedAt(), r.getAiStatus(), r.getAiError());
    }
}
