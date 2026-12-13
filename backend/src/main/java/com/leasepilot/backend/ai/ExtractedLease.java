package com.leasepilot.backend.ai;

import java.util.List;

// What Muse Spark found in an uploaded lease PDF
public record ExtractedLease(
        // false if the document doesn't look like a lease at all
        boolean isLease,
        // The repair and maintenance clauses, copied as written (empty if none)
        List<Clause> clauses) {

    public record Clause(String clauseNumber, String title, String text) {}
}
