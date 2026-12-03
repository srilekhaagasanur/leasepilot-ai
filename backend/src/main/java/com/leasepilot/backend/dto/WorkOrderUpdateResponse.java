package com.leasepilot.backend.dto;

import java.time.Instant;
import java.time.LocalDate;

import com.leasepilot.backend.model.AppUser;
import com.leasepilot.backend.model.RequestStatus;
import com.leasepilot.backend.model.Role;
import com.leasepilot.backend.model.WorkOrderUpdate;

// One entry in a work order's timeline
public record WorkOrderUpdateResponse(
        RequestStatus status,
        String note,
        LocalDate scheduledFor,
        String authorName,
        Role authorRole,
        Instant createdAt) {

    public static WorkOrderUpdateResponse from(WorkOrderUpdate u) {
        // No author means LeasePilot made the change itself (authorRole is then null)
        AppUser author = u.getAuthor();
        return new WorkOrderUpdateResponse(u.getStatus(), u.getNote(), u.getScheduledFor(),
                author != null ? author.getFullName() : "LeasePilot", author != null ? author.getRole() : null,
                u.getCreatedAt());
    }
}
