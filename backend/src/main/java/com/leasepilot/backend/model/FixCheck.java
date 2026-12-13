package com.leasepilot.backend.model;

// The before/after photo check on a job the landlord marked fixed.
// Muse Spark compares the tenant's original photo with the landlord's "after" photo.
// It only warns: the tenant still confirms or reopens the job themselves.
public enum FixCheck {
    PROCESSING,
    LOOKS_FIXED,
    STILL_VISIBLE,
    // The after photo doesn't show the same spot clearly enough to tell
    UNCLEAR,
    // The AI call failed (the landlord can add the photo again)
    FAILED
}
