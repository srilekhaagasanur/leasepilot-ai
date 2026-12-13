package com.leasepilot.backend.controller;

import java.util.List;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.leasepilot.backend.dto.LeaseDocumentResponse;
import com.leasepilot.backend.security.AppUserPrincipal;
import com.leasepilot.backend.service.LeaseDocumentService;
import com.leasepilot.backend.service.TenantOnboardingService.Clause;

// Owners upload a tenant's lease PDF; the AI finds the repair clauses; the owner reviews and applies them.
@RestController
@RequestMapping("/api/manager")
public class LeaseDocumentController {

    private final LeaseDocumentService leaseDocumentService;

    public LeaseDocumentController(LeaseDocumentService leaseDocumentService) {
        this.leaseDocumentService = leaseDocumentService;
    }

    public record ApplyRequest(List<Clause> clauses) {}

    // POST /api/manager/invites/{inviteId}/lease   (multipart form, field "file": the PDF)
    @PostMapping(path = "/invites/{inviteId}/lease", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public LeaseDocumentResponse upload(@AuthenticationPrincipal AppUserPrincipal me, @PathVariable Long inviteId,
                                        @RequestPart(required = false) MultipartFile file) {
        return leaseDocumentService.upload(me.id(), inviteId, file);
    }

    // GET /api/manager/invites/{inviteId}/lease  -> the newest upload and the clauses found in it
    @GetMapping("/invites/{inviteId}/lease")
    public LeaseDocumentResponse latest(@AuthenticationPrincipal AppUserPrincipal me, @PathVariable Long inviteId) {
        return leaseDocumentService.latest(me.id(), inviteId);
    }

    // GET /api/manager/lease-documents/{id}/file  -> the uploaded PDF, to open next to the clauses
    @GetMapping("/lease-documents/{documentId}/file")
    public ResponseEntity<byte[]> file(@AuthenticationPrincipal AppUserPrincipal me, @PathVariable Long documentId) {
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"lease.pdf\"")
                .body(leaseDocumentService.pdf(me.id(), documentId));
    }

    // POST /api/manager/lease-documents/{id}/apply   body: {"clauses": [{"number": "7.2", "title": "...", "text": "..."}]}
    @PostMapping("/lease-documents/{documentId}/apply")
    public LeaseDocumentResponse apply(@AuthenticationPrincipal AppUserPrincipal me, @PathVariable Long documentId,
                                       @RequestBody ApplyRequest body) {
        return leaseDocumentService.apply(me.id(), documentId, body.clauses());
    }
}
