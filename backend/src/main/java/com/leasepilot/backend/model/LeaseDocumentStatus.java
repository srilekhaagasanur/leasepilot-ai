package com.leasepilot.backend.model;

// Where an uploaded lease PDF is: the AI reads it, then the owner reviews the clauses it found
public enum LeaseDocumentStatus {
    PROCESSING,         // Muse Spark is reading the PDF
    READY_FOR_REVIEW,   // clauses found; the owner checks and edits them before they're used
    NO_CLAUSES,         // the AI found no repair clauses (maybe not a lease); nothing changes
    FAILED,             // reading the PDF failed (the owner can upload it again)
    APPLIED             // the owner approved the clauses; the agent uses them from now on
}
