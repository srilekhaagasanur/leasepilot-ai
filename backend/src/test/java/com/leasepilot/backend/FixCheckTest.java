package com.leasepilot.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;

import com.leasepilot.backend.ai.MuseSparkClient;
import com.leasepilot.backend.ai.MuseSparkClient.ContentPart;
import com.leasepilot.backend.ai.MuseSparkClient.Message;
import com.leasepilot.backend.ai.SamClient;
import com.leasepilot.backend.model.AppUser;
import com.leasepilot.backend.model.FixCheck;
import com.leasepilot.backend.model.MaintenanceRequest;
import com.leasepilot.backend.model.RequestStatus;
import com.leasepilot.backend.model.Unit;
import com.leasepilot.backend.repository.MaintenanceRequestRepository;
import com.leasepilot.backend.service.FileStorageService;

// The before/after check: the landlord adds a photo of the finished repair, Muse Spark compares it with
// the tenant's photo, and SAM 3.1 outlines damage that's still visible. The Meta API is faked here.
// The check only warns: the job stays "fixed" and the tenant still confirms or reopens it.
class FixCheckTest extends IntegrationTest {

    static final byte[] BEFORE = "before-photo-bytes".getBytes();
    static final byte[] AFTER = "after-photo-bytes".getBytes();

    @MockitoBean
    MuseSparkClient museSpark;

    @MockitoBean
    SamClient sam;

    @Autowired
    MaintenanceRequestRepository requestRepository;

    @Autowired
    FileStorageService fileStorage;

    AppUser owner;
    AppUser tenant;
    MaintenanceRequest job;

    @BeforeEach
    void setUp() {
        owner = data.owner();
        Unit unit = data.unitOf(owner);
        tenant = data.tenantOf(unit);
        job = data.request(unit, tenant, RequestStatus.RESOLVED);
        job.setResolvedAt(Instant.now());
        job.setDamagePhrase("water stain");
        job.setPhotoPath(fileStorage.saveForRequest(job.getId(), "photo", "jpg", BEFORE));
        data.save(job);
    }

    @Test
    void afterPhotoThatLooksFixed() throws Exception {
        museSparkAnswers("LOOKS_FIXED", "The ceiling is freshly painted and the stain is gone.");

        addAfterPhoto(owner, job, jpeg(AFTER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.afterPhoto.result").value("LOOKS_FIXED"))
                .andExpect(jsonPath("$.afterPhoto.reason").value("The ceiling is freshly painted and the stain is gone."))
                .andExpect(jsonPath("$.status").value("RESOLVED"));

        // Muse Spark saw both photos: before first, then after
        assertThat(imagesSentToMuseSpark()).containsExactly(dataUrl(BEFORE), dataUrl(AFTER));
        // Nothing to outline when it looks fixed
        verify(sam, never()).segment(any(), anyString(), anyString());

        // The tenant sees the check and the photo
        mvc.perform(get("/api/tenant/requests").with(as(tenant)))
                .andExpect(jsonPath("$[0].afterPhoto.result").value("LOOKS_FIXED"));
        mvc.perform(get("/api/requests/{id}/after-photo", job.getId()).with(as(tenant)))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_JPEG))
                .andExpect(content().bytes(AFTER));
    }

    @Test
    void damageStillVisibleIsOutlinedButOnlyWarns() throws Exception {
        museSparkAnswers("STILL_VISIBLE", "The brown stain is still on the ceiling.");
        when(sam.segment(eq(AFTER), eq("image/jpeg"), eq("water stain"))).thenReturn("<sam-answer>");

        addAfterPhoto(owner, job, jpeg(AFTER))
                .andExpect(jsonPath("$.afterPhoto.result").value("STILL_VISIBLE"))
                .andExpect(jsonPath("$.afterPhoto.segmentation").value("<sam-answer>"))
                .andExpect(jsonPath("$.status").value("RESOLVED"));

        // Only a warning: the tenant can still confirm the job
        mvc.perform(post("/api/tenant/requests/{id}/confirm-fixed", job.getId()).with(as(tenant)).with(csrf()))
                .andExpect(status().is2xxSuccessful());
    }

    @Test
    void failedAiCallIsShownAndTheLandlordCanTryAgain() throws Exception {
        when(museSpark.complete(anyList(), anyMap(), anyString())).thenThrow(new IllegalStateException("API down"));

        addAfterPhoto(owner, job, jpeg(AFTER))
                .andExpect(jsonPath("$.afterPhoto.result").value("FAILED"))
                .andExpect(jsonPath("$.status").value("RESOLVED"));

        museSparkAnswers("UNCLEAR", "The photo is too dark to see the ceiling.");
        addAfterPhoto(owner, job, jpeg(AFTER))
                .andExpect(jsonPath("$.afterPhoto.result").value("UNCLEAR"));
    }

    @Test
    void worksWithoutABeforePhoto() throws Exception {
        job.setPhotoPath(null);
        data.save(job);
        museSparkAnswers("UNCLEAR", "There's no before photo to compare with.");

        addAfterPhoto(owner, job, jpeg(AFTER))
                .andExpect(jsonPath("$.afterPhoto.result").value("UNCLEAR"));
        assertThat(imagesSentToMuseSpark()).containsExactly(dataUrl(AFTER));
    }

    @Test
    void onlyForJobsMarkedFixedAndNotClosed() throws Exception {
        job.setStatus(RequestStatus.IN_PROGRESS);
        data.save(job);
        addAfterPhoto(owner, job, jpeg(AFTER)).andExpect(status().isConflict());

        job.setStatus(RequestStatus.RESOLVED);
        job.setTenantConfirmedAt(Instant.now());
        data.save(job);
        addAfterPhoto(owner, job, jpeg(AFTER)).andExpect(status().isConflict());

        verify(museSpark, never()).complete(anyList(), anyMap(), anyString());
    }

    @Test
    void onlyPhotosAreAccepted() throws Exception {
        addAfterPhoto(owner, job, new MockMultipartFile("photo", "notes.pdf", "application/pdf", AFTER))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart("/api/manager/work-orders/{id}/after-photo", job.getId()).with(as(owner)).with(csrf()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void onlyTheOwnerCanAddItAndOnlyTheirTenantCanSeeIt() throws Exception {
        AppUser otherOwner = data.owner();
        addAfterPhoto(otherOwner, job, jpeg(AFTER)).andExpect(status().isNotFound());
        addAfterPhoto(tenant, job, jpeg(AFTER)).andExpect(status().isForbidden());

        museSparkAnswers("LOOKS_FIXED", "Fixed.");
        addAfterPhoto(owner, job, jpeg(AFTER)).andExpect(status().isOk());

        AppUser neighbour = data.tenantOf(data.unitOf(otherOwner));
        mvc.perform(get("/api/requests/{id}/after-photo", job.getId()).with(as(neighbour)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/requests/{id}/after-photo", job.getId()).with(as(otherOwner)))
                .andExpect(status().isNotFound());
    }

    @Test
    void markingFixedAgainClearsTheOldCheck() throws Exception {
        museSparkAnswers("STILL_VISIBLE", "The stain is still there.");
        addAfterPhoto(owner, job, jpeg(AFTER));

        // The tenant reopens; the landlord's after photo stays so they can see what's disputed
        mvc.perform(post("/api/tenant/requests/{id}/reopen", job.getId()).with(as(tenant)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"comment\": \"Still stained\"}"))
                .andExpect(status().is2xxSuccessful());
        assertThat(requestRepository.findById(job.getId()).orElseThrow().getFixCheck()).isEqualTo(FixCheck.STILL_VISIBLE);

        // Marked fixed again: the old photo and verdict no longer apply
        mvc.perform(post("/api/manager/work-orders/{id}/status", job.getId()).with(as(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"RESOLVED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.afterPhoto").doesNotExist());
    }

    // --- Helpers ---

    private ResultActions addAfterPhoto(AppUser user, MaintenanceRequest request, MockMultipartFile photo) throws Exception {
        return mvc.perform(multipart("/api/manager/work-orders/{id}/after-photo", request.getId())
                .file(photo).with(as(user)).with(csrf()));
    }

    private static MockMultipartFile jpeg(byte[] bytes) {
        return new MockMultipartFile("photo", "after.jpg", "image/jpeg", bytes);
    }

    private void museSparkAnswers(String verdict, String reason) {
        // doReturn (not when) so this also works after the fake was set to throw
        doReturn("{\"verdict\": \"" + verdict + "\", \"reason\": \"" + reason + "\"}")
                .when(museSpark).complete(anyList(), anyMap(), anyString());
    }

    // The images in the (last) message sent to Muse Spark, as data URLs, in order
    @SuppressWarnings("unchecked")
    private List<String> imagesSentToMuseSpark() {
        ArgumentCaptor<List<Message>> messages = ArgumentCaptor.forClass(List.class);
        verify(museSpark).complete(messages.capture(), anyMap(), anyString());
        return messages.getValue().stream()
                .filter(m -> m.content() instanceof List)
                .flatMap(m -> ((List<ContentPart>) m.content()).stream())
                .filter(p -> p.imageUrl() != null)
                .map(p -> p.imageUrl().url())
                .toList();
    }

    private static String dataUrl(byte[] bytes) {
        return "data:image/jpeg;base64," + java.util.Base64.getEncoder().encodeToString(bytes);
    }
}
