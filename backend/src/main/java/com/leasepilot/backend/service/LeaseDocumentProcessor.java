package com.leasepilot.backend.service;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import com.leasepilot.backend.ai.ExtractedLease;
import com.leasepilot.backend.ai.LeaseClauseExtractor;
import com.leasepilot.backend.model.LeaseDocument;
import com.leasepilot.backend.model.LeaseDocumentStatus;
import com.leasepilot.backend.repository.LeaseDocumentRepository;
import com.leasepilot.backend.service.TenantOnboardingService.Clause;

// Reads an uploaded lease PDF in the background (it can take a while for a long or scanned lease)
// and stores the clauses Muse Spark found, ready for the owner to review.
@Service
public class LeaseDocumentProcessor {

    private static final Logger log = LoggerFactory.getLogger(LeaseDocumentProcessor.class);

    private final LeaseDocumentRepository documentRepository;
    private final FileStorageService fileStorage;
    private final LeaseClauseExtractor extractor;
    private final TenantOnboardingService onboarding;

    public LeaseDocumentProcessor(LeaseDocumentRepository documentRepository, FileStorageService fileStorage,
                                  LeaseClauseExtractor extractor, TenantOnboardingService onboarding) {
        this.documentRepository = documentRepository;
        this.fileStorage = fileStorage;
        this.extractor = extractor;
        this.onboarding = onboarding;
    }

    @Async
    public void readInBackground(Long documentId) {
        LeaseDocument document = documentRepository.findById(documentId).orElse(null);
        if (document == null) {
            return;
        }
        try {
            log.info("Lease document {}: Muse Spark -> reading repair clauses", documentId);
            ExtractedLease result = extractor.extract(fileStorage.read(document.getFilePath()));
            List<Clause> clauses = result.clauses().stream()
                    .filter(c -> !c.clauseNumber().isBlank() && !c.text().isBlank())
                    .map(c -> new Clause(c.clauseNumber().strip(), c.title().strip(), c.text().strip()))
                    .toList();
            if (!result.isLease()) {
                document.setStatus(LeaseDocumentStatus.NO_CLAUSES);
                document.setError("This doesn't look like a lease, so nothing was changed.");
            } else if (clauses.isEmpty()) {
                document.setStatus(LeaseDocumentStatus.NO_CLAUSES);
                document.setError("No repair or maintenance clauses were found in this lease, so nothing was changed.");
            } else {
                document.setStatus(LeaseDocumentStatus.READY_FOR_REVIEW);
                document.setClausesJson(onboarding.toJson(clauses));
            }
            log.info("Lease document {}: {} ({} clauses)", documentId, document.getStatus(), clauses.size());
        } catch (IllegalArgumentException e) {
            // A problem with the file itself (password-protected, not really a PDF): tell the owner why
            document.setStatus(LeaseDocumentStatus.FAILED);
            document.setError(e.getMessage());
        } catch (RuntimeException e) {
            log.error("Lease document {}: reading failed", documentId, e);
            document.setStatus(LeaseDocumentStatus.FAILED);
            document.setError("The AI couldn't read this lease. Please try uploading it again.");
        }
        documentRepository.save(document);
    }

    // Background work doesn't survive a restart: anything still being read when the app starts failed
    @EventListener(ApplicationReadyEvent.class)
    public void failInterruptedDocuments() {
        for (LeaseDocument document : documentRepository.findByStatus(LeaseDocumentStatus.PROCESSING)) {
            document.setStatus(LeaseDocumentStatus.FAILED);
            document.setError("Interrupted by a server restart. Please upload it again.");
            documentRepository.save(document);
        }
    }
}
