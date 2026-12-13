package com.leasepilot.backend.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.leasepilot.backend.model.AiStatus;
import com.leasepilot.backend.model.MaintenanceRequest;
import com.leasepilot.backend.model.RequestStatus;
import com.leasepilot.backend.model.ServiceCategory;
import com.leasepilot.backend.model.Urgency;

// What the API sends back about a maintenance request
public record MaintenanceRequestResponse(
        Long id,
        String unitNumber,
        String tenantName,
        String description,
        boolean hasPhoto,
        boolean hasVoiceNote,
        String transcript,
        String aiSummary,
        ServiceCategory category,
        Urgency urgency,
        String urgencyReason,
        String photoObservations,
        String damagePhrase,
        // SAM 3.1's box + mask text for the damage in the photo (null if none)
        String damageSegmentation,
        RequestStatus status,
        Instant createdAt,
        // PROCESSING while the AI works on it in the background (null for old requests)
        AiStatus aiStatus,
        // The manager-approved reply to the tenant (null until approved)
        String replyFromManagement,
        // Work order progress after approval
        LocalDate scheduledFor,
        Instant tenantConfirmedAt,
        List<WorkOrderUpdateResponse> updates,
        // The landlord's after photo and the AI's before/after check (null if none)
        AfterPhotoCheck afterPhoto) {

    public static MaintenanceRequestResponse from(MaintenanceRequest r, String replyFromManagement,
                                                 List<WorkOrderUpdateResponse> updates) {
        return new MaintenanceRequestResponse(
                r.getId(),
                r.getUnit().getUnitNumber(),
                r.getTenant().getFullName(),
                r.getDescription(),
                r.getPhotoPath() != null,
                r.getVoiceNotePath() != null,
                r.getTranscript(),
                r.getAiSummary(),
                r.getCategory(),
                r.getUrgency(),
                r.getUrgencyReason(),
                r.getPhotoObservations(),
                r.getDamagePhrase(),
                r.getDamageSegmentation(),
                r.getStatus(),
                r.getCreatedAt(),
                r.getAiStatus(),
                replyFromManagement,
                r.getScheduledFor(),
                r.getTenantConfirmedAt(),
                updates,
                AfterPhotoCheck.of(r));
    }
}
