package com.leasepilot.backend.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import com.leasepilot.backend.dto.LeaseDocumentResponse;
import com.leasepilot.backend.model.LeaseDocument;
import com.leasepilot.backend.model.LeaseDocumentStatus;
import com.leasepilot.backend.model.TenantInvite;
import com.leasepilot.backend.repository.LeaseDocumentRepository;
import com.leasepilot.backend.repository.TenantInviteRepository;
import com.leasepilot.backend.service.TenantOnboardingService.Clause;

// An owner uploads a tenant's real lease PDF:
//   upload -> Muse Spark finds the repair clauses (LeaseDocumentProcessor) -> the owner reviews and edits
//   them -> "Use these clauses" (apply) -> the agent reads them instead of the standard clauses.
// Nothing the AI found is used until the owner applies it.
@Service
public class LeaseDocumentService {

    static final long MAX_PDF_BYTES = 10 * 1024 * 1024;
    private static final int MAX_CLAUSES = 60;

    private final LeaseDocumentRepository documentRepository;
    private final TenantInviteRepository inviteRepository;
    private final FileStorageService fileStorage;
    private final LeaseDocumentProcessor processor;
    private final TenantOnboardingService onboarding;

    public LeaseDocumentService(LeaseDocumentRepository documentRepository, TenantInviteRepository inviteRepository,
                                FileStorageService fileStorage, LeaseDocumentProcessor processor,
                                TenantOnboardingService onboarding) {
        this.documentRepository = documentRepository;
        this.inviteRepository = inviteRepository;
        this.fileStorage = fileStorage;
        this.processor = processor;
        this.onboarding = onboarding;
    }

    public LeaseDocumentResponse upload(Long managerId, Long inviteId, MultipartFile file) {
        TenantInvite invite = ownedInvite(managerId, inviteId);
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a PDF file to upload");
        }
        if (file.getSize() > MAX_PDF_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The PDF must be 10 MB or smaller");
        }
        byte[] bytes = bytesOf(file);
        // Check the file itself, not just its name: every PDF starts with "%PDF-"
        if (bytes.length < 5 || !new String(bytes, 0, 5).equals("%PDF-")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The lease must be a PDF file");
        }
        documentRepository.findFirstByInviteIdOrderByCreatedAtDescIdDesc(inviteId)
                .filter(d -> d.getStatus() == LeaseDocumentStatus.PROCESSING)
                .ifPresent(d -> {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "The AI is still reading the last upload");
                });

        LeaseDocument document = documentRepository.save(
                new LeaseDocument(invite, fileStorage.saveLease(inviteId, bytes), displayName(file.getOriginalFilename())));
        processor.readInBackground(document.getId());
        return toResponse(document);
    }

    // The newest upload for this tenant, or 404 if there is none
    @Transactional(readOnly = true)
    public LeaseDocumentResponse latest(Long managerId, Long inviteId) {
        ownedInvite(managerId, inviteId);
        return documentRepository.findFirstByInviteIdOrderByCreatedAtDescIdDesc(inviteId)
                .map(this::toResponse)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No lease uploaded yet"));
    }

    // The PDF itself, so the owner can compare it with the clauses
    @Transactional(readOnly = true)
    public byte[] pdf(Long managerId, Long documentId) {
        return fileStorage.read(ownedDocument(managerId, documentId).getFilePath());
    }

    // The owner approves the (possibly edited) clauses. From now on the agent uses them for this tenant.
    @Transactional
    public LeaseDocumentResponse apply(Long managerId, Long documentId, List<Clause> clauses) {
        LeaseDocument document = ownedDocument(managerId, documentId);
        if (document.getStatus() != LeaseDocumentStatus.READY_FOR_REVIEW) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This lease isn't waiting for review");
        }
        List<Clause> clean = check(clauses);
        document.setClausesJson(onboarding.toJson(clean));
        document.markApplied();
        documentRepository.save(document);

        TenantInvite invite = document.getInvite();
        // Already signed up: give them a new lease record with these clauses right away.
        // Not yet: TenantOnboardingService uses these clauses when they sign up.
        if (invite.isAccepted()) {
            onboarding.createLease(invite, clean);
        }
        return toResponse(document);
    }

    // --- Helpers ---

    private List<Clause> check(List<Clause> clauses) {
        if (clauses == null || clauses.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Keep at least one clause");
        }
        if (clauses.size() > MAX_CLAUSES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A lease can have at most " + MAX_CLAUSES + " clauses here");
        }
        Set<String> numbers = new HashSet<>();
        return clauses.stream().map(c -> {
            String number = c.number() == null ? "" : c.number().strip();
            String title = c.title() == null ? "" : c.title().strip();
            String text = c.text() == null ? "" : c.text().strip();
            if (number.isEmpty() || title.isEmpty() || text.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Every clause needs a number, a title, and text");
            }
            if (number.length() > 50 || title.length() > 255 || text.length() > 10_000) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Clause " + number + " is too long");
            }
            if (!numbers.add(number.toLowerCase())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Two clauses have the number " + number);
            }
            return new Clause(number, title, text);
        }).toList();
    }

    private TenantInvite ownedInvite(Long managerId, Long inviteId) {
        return inviteRepository.findWithUnitById(inviteId)
                .filter(i -> i.getUnit().getProperty().getManager().getId().equals(managerId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Tenant not found"));
    }

    private LeaseDocument ownedDocument(Long managerId, Long documentId) {
        return documentRepository.findWithDetailsById(documentId)
                .filter(d -> d.getInvite().getUnit().getProperty().getManager().getId().equals(managerId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Lease not found"));
    }

    private LeaseDocumentResponse toResponse(LeaseDocument d) {
        List<Clause> clauses = d.getClausesJson() == null ? List.of() : onboarding.clausesOf(d.getClausesJson());
        return new LeaseDocumentResponse(d.getId(), d.getInvite().getId(), d.getFileName(), d.getStatus(), clauses,
                d.getError(), d.getCreatedAt(), d.getAppliedAt());
    }

    // Only for showing the name back; the file is saved under a name we choose (see FileStorageService)
    private static String displayName(String originalName) {
        String name = originalName == null || originalName.isBlank() ? "lease.pdf" : originalName.strip();
        name = name.replaceAll("[\\\\/]", "_");
        return name.length() > 200 ? name.substring(0, 200) : name;
    }

    private static byte[] bytesOf(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read upload", e);
        }
    }
}
