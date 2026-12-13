package com.leasepilot.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import com.leasepilot.backend.model.AppUser;
import com.leasepilot.backend.model.MaintenanceRequest;
import com.leasepilot.backend.model.RequestStatus;
import com.leasepilot.backend.model.Unit;
import com.leasepilot.backend.model.WorkOrderUpdate;
import com.leasepilot.backend.repository.WorkOrderUpdateRepository;
import com.leasepilot.backend.service.WorkOrderService;

// The work order life after approval: Scheduled -> In progress -> Fixed, cancel,
// the tenant confirming or reopening, and the automatic close.
class WorkOrderFlowTest extends IntegrationTest {

    @Autowired
    WorkOrderService workOrderService;

    @Autowired
    WorkOrderUpdateRepository updateRepository;

    AppUser owner;
    Unit unit;
    AppUser tenant;

    @BeforeEach
    void setUp() {
        owner = data.owner();
        unit = data.unitOf(owner);
        tenant = data.tenantOf(unit);
    }

    // --- Landlord updates ---

    @Test
    void landlordMovesJobFromApprovedToFixed() throws Exception {
        MaintenanceRequest job = data.request(unit, tenant, RequestStatus.APPROVED);
        LocalDate tomorrow = LocalDate.now().plusDays(1);

        changeStatus(owner, job, "SCHEDULED", "9am-12pm", tomorrow)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SCHEDULED"))
                .andExpect(jsonPath("$.scheduledFor").value(tomorrow.toString()));
        changeStatus(owner, job, "IN_PROGRESS", null, null)
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"));
        changeStatus(owner, job, "RESOLVED", "Replaced the washer", null)
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.updates.length()").value(3));

        assertThat(job.getResolvedAt()).isNotNull();
        assertThat(job.getTenantConfirmedAt()).isNull();
        // The tenant is emailed about each step, and asked to confirm the fix
        verify(emailService).send(eq(tenant.getEmail()), contains("Scheduled"), contains(tomorrow.toString()));
        verify(emailService).send(eq(tenant.getEmail()), contains("Fixed"), contains("confirm it's fixed"));
    }

    @Test
    void schedulingNeedsADateThatIsNotInThePast() throws Exception {
        MaintenanceRequest job = data.request(unit, tenant, RequestStatus.APPROVED);

        changeStatus(owner, job, "SCHEDULED", null, null).andExpect(status().isBadRequest());
        changeStatus(owner, job, "SCHEDULED", null, LocalDate.now().minusDays(1)).andExpect(status().isBadRequest());
        assertThat(job.getStatus()).isEqualTo(RequestStatus.APPROVED);
    }

    @Test
    void cancellingNeedsAReasonForTheTenant() throws Exception {
        MaintenanceRequest job = data.request(unit, tenant, RequestStatus.APPROVED);

        changeStatus(owner, job, "CANCELLED", "  ", null).andExpect(status().isBadRequest());
        changeStatus(owner, job, "CANCELLED", "Tenant fixed it themselves", null).andExpect(status().isOk());
        assertThat(job.getStatus()).isEqualTo(RequestStatus.CANCELLED);
    }

    @Test
    void closedJobCantBeChanged() throws Exception {
        MaintenanceRequest job = data.request(unit, tenant, RequestStatus.CANCELLED);

        changeStatus(owner, job, "IN_PROGRESS", null, null).andExpect(status().isConflict());
    }

    @Test
    void jobCantBeMovedBackToApproved() throws Exception {
        MaintenanceRequest job = data.request(unit, tenant, RequestStatus.SCHEDULED);

        changeStatus(owner, job, "APPROVED", null, null).andExpect(status().isBadRequest());
    }

    @Test
    void requestThatIsNotApprovedYetIsNotAWorkOrder() throws Exception {
        MaintenanceRequest job = data.request(unit, tenant, RequestStatus.AWAITING_APPROVAL);

        changeStatus(owner, job, "IN_PROGRESS", null, null).andExpect(status().isNotFound());
    }

    @Test
    void anotherOwnerCantUpdateTheJob() throws Exception {
        MaintenanceRequest job = data.request(unit, tenant, RequestStatus.APPROVED);
        AppUser otherOwner = data.owner();

        changeStatus(otherOwner, job, "RESOLVED", null, null).andExpect(status().isNotFound());
        assertThat(job.getStatus()).isEqualTo(RequestStatus.APPROVED);
    }

    // --- Tenant confirms or reopens ---

    @Test
    void tenantConfirmsTheFix() throws Exception {
        MaintenanceRequest job = fixedJob();

        mvc.perform(post("/api/tenant/requests/{id}/confirm-fixed", job.getId()).with(as(tenant)).with(csrf()))
                .andExpect(status().isNoContent());

        assertThat(job.getTenantConfirmedAt()).isNotNull();
        assertThat(job.getStatus()).isEqualTo(RequestStatus.RESOLVED);
    }

    @Test
    void tenantCantConfirmAJobThatIsNotFixed() throws Exception {
        MaintenanceRequest job = data.request(unit, tenant, RequestStatus.IN_PROGRESS);

        mvc.perform(post("/api/tenant/requests/{id}/confirm-fixed", job.getId()).with(as(tenant)).with(csrf()))
                .andExpect(status().isConflict());
    }

    @Test
    void tenantCantConfirmTwice() throws Exception {
        MaintenanceRequest job = fixedJob();
        job.setTenantConfirmedAt(Instant.now());

        mvc.perform(post("/api/tenant/requests/{id}/confirm-fixed", job.getId()).with(as(tenant)).with(csrf()))
                .andExpect(status().isConflict());
    }

    @Test
    void anotherTenantCantConfirmTheJob() throws Exception {
        MaintenanceRequest job = fixedJob();
        AppUser neighbour = data.tenantOf(unit);

        mvc.perform(post("/api/tenant/requests/{id}/confirm-fixed", job.getId()).with(as(neighbour)).with(csrf()))
                .andExpect(status().isNotFound());
        assertThat(job.getTenantConfirmedAt()).isNull();
    }

    @Test
    void tenantReopensAndTheLandlordIsEmailed() throws Exception {
        MaintenanceRequest job = fixedJob();

        reopen(job, "Still dripping under the sink").andExpect(status().isNoContent());

        assertThat(job.getStatus()).isEqualTo(RequestStatus.REOPENED);
        assertThat(job.getResolvedAt()).isNull();
        verify(emailService).send(eq(owner.getEmail()), contains("isn't fixed"), contains("Still dripping under the sink"));

        // The job is active again, so the landlord can schedule a follow-up
        changeStatus(owner, job, "SCHEDULED", null, LocalDate.now().plusDays(2)).andExpect(status().isOk());
    }

    @Test
    void reopeningNeedsAComment() throws Exception {
        MaintenanceRequest job = fixedJob();

        reopen(job, " ").andExpect(status().isBadRequest());
        assertThat(job.getStatus()).isEqualTo(RequestStatus.RESOLVED);
        verify(emailService, never()).send(eq(owner.getEmail()), anyString(), anyString());
    }

    // --- Automatic close ---

    @Test
    void autoCloseOnlyClosesOldUnansweredJobs() {
        // app.work-orders.auto-close-days is 7
        MaintenanceRequest oldUnanswered = fixedJob(Duration.ofDays(8));
        MaintenanceRequest recent = fixedJob(Duration.ofDays(2));
        MaintenanceRequest oldButConfirmed = fixedJob(Duration.ofDays(8));
        Instant confirmedAt = Instant.now().minus(Duration.ofDays(7));
        oldButConfirmed.setTenantConfirmedAt(confirmedAt);
        MaintenanceRequest oldButReopened = fixedJob(Duration.ofDays(8));
        oldButReopened.setStatus(RequestStatus.REOPENED);

        workOrderService.autoCloseUnconfirmed();

        assertThat(oldUnanswered.getTenantConfirmedAt()).isNotNull();
        assertThat(recent.getTenantConfirmedAt()).isNull();
        assertThat(oldButConfirmed.getTenantConfirmedAt()).isEqualTo(confirmedAt);
        assertThat(oldButReopened.getTenantConfirmedAt()).isNull();

        // The timeline says LeasePilot closed it (no person as author), and the tenant is told
        List<WorkOrderUpdate> timeline = updateRepository.findByRequestIdOrderByCreatedAt(oldUnanswered.getId());
        assertThat(timeline).last().satisfies(u -> {
            assertThat(u.getAuthor()).isNull();
            assertThat(u.getNote()).contains("Closed automatically");
        });
        verify(emailService).send(eq(tenant.getEmail()), contains("closed"), anyString());
    }

    // --- Helpers ---

    private MaintenanceRequest fixedJob() {
        return fixedJob(Duration.ofHours(1));
    }

    // A job the landlord marked fixed `ago`, not yet confirmed by the tenant
    private MaintenanceRequest fixedJob(Duration ago) {
        MaintenanceRequest job = data.request(unit, tenant, RequestStatus.RESOLVED);
        job.setResolvedAt(Instant.now().minus(ago));
        return data.save(job);
    }

    private ResultActions changeStatus(AppUser who, MaintenanceRequest job, String newStatus, String note,
                                       LocalDate scheduledFor) throws Exception {
        String body = """
                {"status": "%s", "note": %s, "scheduledFor": %s}
                """.formatted(newStatus, quoted(note), quoted(scheduledFor == null ? null : scheduledFor.toString()));
        return mvc.perform(post("/api/manager/work-orders/{id}/status", job.getId())
                .with(as(who)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions reopen(MaintenanceRequest job, String comment) throws Exception {
        return mvc.perform(post("/api/tenant/requests/{id}/reopen", job.getId())
                .with(as(tenant)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"comment\": " + quoted(comment) + "}"));
    }

    private static String quoted(String text) {
        return text == null ? "null" : "\"" + text + "\"";
    }
}
