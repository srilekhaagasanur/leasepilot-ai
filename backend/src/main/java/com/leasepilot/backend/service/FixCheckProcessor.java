package com.leasepilot.backend.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import com.leasepilot.backend.ai.FixChecker;
import com.leasepilot.backend.ai.SamClient;
import com.leasepilot.backend.model.FixCheck;
import com.leasepilot.backend.model.MaintenanceRequest;
import com.leasepilot.backend.repository.MaintenanceRequestRepository;

// Runs the before/after check in the background after the landlord adds an "after" photo:
//   1. Muse Spark compares the before and after photos -> LOOKS_FIXED / STILL_VISIBLE / UNCLEAR
//   2. Only if the damage is still visible: SAM 3.1 outlines it in the after photo, using the same
//      phrase it used on the tenant's photo (e.g. "water stain")
@Service
public class FixCheckProcessor {

    private static final Logger log = LoggerFactory.getLogger(FixCheckProcessor.class);

    private final MaintenanceRequestRepository requestRepository;
    private final FileStorageService fileStorage;
    private final FixChecker fixChecker;
    private final SamClient samClient;

    public FixCheckProcessor(MaintenanceRequestRepository requestRepository, FileStorageService fileStorage,
                             FixChecker fixChecker, SamClient samClient) {
        this.requestRepository = requestRepository;
        this.fileStorage = fileStorage;
        this.fixChecker = fixChecker;
        this.samClient = samClient;
    }

    // The request must already be saved with its after photo and fixCheck PROCESSING
    @Async
    public void checkInBackground(Long requestId) {
        MaintenanceRequest request = requestRepository.findWithDetailsById(requestId).orElse(null);
        if (request == null || request.getAfterPhotoPath() == null) {
            return;
        }
        String afterPath = request.getAfterPhotoPath();
        try {
            byte[] after = fileStorage.read(afterPath);
            String afterType = FileStorageService.photoTypeOf(afterPath);
            byte[] before = request.getPhotoPath() != null ? fileStorage.read(request.getPhotoPath()) : null;
            String beforeType = request.getPhotoPath() != null ? FileStorageService.photoTypeOf(request.getPhotoPath()) : null;

            log.info("Request {}: Muse Spark -> comparing before and after photos", requestId);
            FixChecker.Result result = fixChecker.check(reportOf(request), before, beforeType, after, afterType);
            log.info("Request {}: fix check = {} ({})", requestId, result.verdict(), result.reason());
            request.setFixCheck(result.verdict());
            request.setFixCheckReason(limit(result.reason(), 1000));

            // Nice to have: if SAM fails, the verdict still stands
            if (result.verdict() == FixCheck.STILL_VISIBLE && request.getDamagePhrase() != null) {
                try {
                    log.info("Request {}: SAM 3.1 -> segmenting \"{}\" in after photo", requestId, request.getDamagePhrase());
                    request.setAfterSegmentation(samClient.segment(after, afterType, request.getDamagePhrase()));
                    log.info("Request {}: SAM 3.1 {}", requestId,
                            request.getAfterSegmentation() == null ? "found no match" : "outlined the remaining damage");
                } catch (RuntimeException e) {
                    log.warn("Request {}: SAM segmentation of after photo failed", requestId, e);
                }
            }
        } catch (RuntimeException e) {
            log.error("Request {}: fix check failed", requestId, e);
            request.setFixCheck(FixCheck.FAILED);
            request.setFixCheckReason(null);
        }
        saveUnlessReplaced(request, afterPath);
    }

    // Background work doesn't survive a restart: mark interrupted checks failed (the landlord can add the photo again)
    @EventListener(ApplicationReadyEvent.class)
    public void failInterruptedChecks() {
        for (MaintenanceRequest request : requestRepository.findByFixCheck(FixCheck.PROCESSING)) {
            request.setFixCheck(FixCheck.FAILED);
            requestRepository.save(request);
            log.warn("Request {}: before/after check marked as failed (interrupted by a restart)", request.getId());
        }
    }

    // Only save if the landlord didn't send a newer after photo (or reopen/close the job) while we worked
    private void saveUnlessReplaced(MaintenanceRequest result, String afterPath) {
        try {
            MaintenanceRequest current = requestRepository.findById(result.getId()).orElse(null);
            if (current == null || !afterPath.equals(current.getAfterPhotoPath())) {
                log.info("Request {}: after photo changed during the check, result not saved", result.getId());
                return;
            }
            current.setFixCheck(result.getFixCheck());
            current.setFixCheckReason(result.getFixCheckReason());
            current.setAfterSegmentation(result.getAfterSegmentation());
            requestRepository.save(current);
        } catch (RuntimeException e) {
            // e.g. the demo was reset while the AI was working
            log.warn("Request {}: couldn't save the fix check ({})", result.getId(), e.getMessage());
        }
    }

    private static String reportOf(MaintenanceRequest r) {
        StringBuilder text = new StringBuilder();
        if (r.getAiSummary() != null) text.append("Summary: ").append(r.getAiSummary()).append('\n');
        if (r.getDescription() != null) text.append("Tenant's message: ").append(r.getDescription()).append('\n');
        if (r.getTranscript() != null) text.append("Tenant's voice note: ").append(r.getTranscript()).append('\n');
        if (r.getPhotoObservations() != null) text.append("Seen in the before photo: ").append(r.getPhotoObservations()).append('\n');
        if (r.getDamagePhrase() != null) text.append("Damage to look for: ").append(r.getDamagePhrase()).append('\n');
        return text.isEmpty() ? "(no details)" : text.toString().trim();
    }

    private static String limit(String text, int maxLength) {
        return text == null || text.length() <= maxLength ? text : text.substring(0, maxLength);
    }
}
