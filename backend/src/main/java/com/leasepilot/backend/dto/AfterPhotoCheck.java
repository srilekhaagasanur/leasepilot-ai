package com.leasepilot.backend.dto;

import com.leasepilot.backend.model.FixCheck;
import com.leasepilot.backend.model.MaintenanceRequest;

// The before/after check, as shown to the landlord and the tenant (null when there's no after photo).
// The photo itself is at GET /api/requests/{id}/after-photo.
public record AfterPhotoCheck(
        // PROCESSING, LOOKS_FIXED, STILL_VISIBLE, UNCLEAR, or FAILED
        FixCheck result,
        String reason,
        // SAM 3.1's outline of damage still visible in the after photo (null unless STILL_VISIBLE)
        String segmentation) {

    public static AfterPhotoCheck of(MaintenanceRequest r) {
        return r.getAfterPhotoPath() == null ? null
                : new AfterPhotoCheck(r.getFixCheck(), r.getFixCheckReason(), r.getAfterSegmentation());
    }
}
