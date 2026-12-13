package com.leasepilot.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.leasepilot.backend.agent.MaintenanceAgent;
import com.leasepilot.backend.ai.MuseSparkClient;
import com.leasepilot.backend.ai.MuseSparkClient.AssistantMessage;
import com.leasepilot.backend.ai.MuseSparkClient.FunctionCall;
import com.leasepilot.backend.ai.MuseSparkClient.Message;
import com.leasepilot.backend.ai.MuseSparkClient.ToolCall;
import com.leasepilot.backend.ai.SamClient;
import com.leasepilot.backend.model.AgentDraft;
import com.leasepilot.backend.model.AiStatus;
import com.leasepilot.backend.model.AppUser;
import com.leasepilot.backend.model.MaintenanceRequest;
import com.leasepilot.backend.model.RequestStatus;
import com.leasepilot.backend.model.ServiceCategory;
import com.leasepilot.backend.model.Unit;
import com.leasepilot.backend.model.Vendor;
import com.leasepilot.backend.repository.AgentDraftRepository;
import com.leasepilot.backend.repository.MaintenanceRequestRepository;
import com.leasepilot.backend.repository.VendorRepository;

// The AI steps with a fake Meta API: the tests script what "Muse Spark" answers, then check what
// LeasePilot does with it. This tests our rules (scope guardrails, the agent's checks, approvals),
// not how good the real model is; no real API calls are made and no credits are used.
// The AI runs right away instead of in the background in tests (app.async.enabled=false).
class AiFlowTest extends IntegrationTest {

    @MockitoBean
    MuseSparkClient museSpark;

    @MockitoBean
    SamClient sam;

    @Autowired
    MaintenanceRequestRepository requestRepository;

    @Autowired
    AgentDraftRepository draftRepository;

    @Autowired
    VendorRepository vendorRepository;

    AppUser owner;
    Unit unit;
    AppUser tenant;
    Vendor plumber;

    @BeforeEach
    void setUp() {
        owner = data.owner();
        unit = data.unitOf(owner);
        tenant = data.tenantOf(unit);
        plumber = vendorRepository.save(new Vendor("Test Plumbing", ServiceCategory.PLUMBING, "555-0100", "plumber@test.example.com"));
    }

    // --- Scope guardrails ---

    @Test
    void reportThatIsNotMaintenanceStopsBeforeTheAgent() throws Exception {
        analyzerSays(false, "", "Question about paying rent late");

        MaintenanceRequest request = submit("Can I pay my rent a week late this month?");

        assertThat(request.getStatus()).isEqualTo(RequestStatus.NOT_MAINTENANCE);
        assertThat(request.getAiStatus()).isEqualTo(AiStatus.READY);
        assertThat(draftRepository.findByRequestId(request.getId())).isEmpty();
        // The agent never ran, so nothing was drafted and no credits were spent on it
        verify(museSpark, never()).send(anyList(), anyList(), any(), anyString());

        // The tenant sees it as "not a repair"; the manager sees it in the set-aside list
        mvc.perform(get("/api/tenant/requests").with(as(tenant)))
                .andExpect(jsonPath("$[0].status").value("NOT_MAINTENANCE"))
                .andExpect(jsonPath("$[0].replyFromManagement").doesNotExist());
        mvc.perform(get("/api/manager/requests/set-aside").with(as(owner)))
                .andExpect(jsonPath("$[0].requestId").value(request.getId()))
                .andExpect(jsonPath("$[0].aiSummary").value("Question about paying rent late"));
    }

    @Test
    void managerCanSendASetAsideReportToTheAgent() throws Exception {
        analyzerSays(false, "", "Question about the building");
        MaintenanceRequest request = submit("The hallway light has been out for a week, is that normal?");
        agentWorksThrough(submitDraft("7.1", plumber.getId()));

        mvc.perform(post("/api/manager/requests/{id}/treat-as-maintenance", request.getId()).with(as(owner)).with(csrf()))
                .andExpect(status().isOk());

        assertThat(request.getStatus()).isEqualTo(RequestStatus.AWAITING_APPROVAL);
        assertThat(draftRepository.findByRequestId(request.getId())).isPresent();
        // The report was analyzed once; only the agent ran again
        verify(museSpark, times(1)).complete(anyList(), anyMap(), anyString());
    }

    @Test
    void anotherOwnerCantSendItToTheAgent() throws Exception {
        analyzerSays(false, "", "Question about rent");
        MaintenanceRequest request = submit("When is rent due?");

        mvc.perform(post("/api/manager/requests/{id}/treat-as-maintenance", request.getId())
                        .with(as(data.owner())).with(csrf()))
                .andExpect(status().isForbidden());
        assertThat(request.getStatus()).isEqualTo(RequestStatus.NOT_MAINTENANCE);
    }

    @Test
    void mixedReportOnlyHandlesTheRepair() throws Exception {
        analyzerSays(true, "paying rent late", "Leak under kitchen sink");
        agentWorksThrough(submitDraft("7.2", plumber.getId()));

        MaintenanceRequest request = submit("The sink is leaking. Also, can I pay rent late?");

        AgentDraft draft = draftRepository.findByRequestId(request.getId()).orElseThrow();
        // The other question gets LeasePilot's fixed line, never an answer written by the AI
        assertThat(draft.getTenantReplyText()).endsWith(MaintenanceAgent.OTHER_TOPICS_LINE);
        // ...and the agent was told not to answer it
        assertThat(firstAgentPrompt()).contains("Other topics (not repairs; don't answer them): paying rent late");
    }

    @Test
    void plainRepairReplyHasNoExtraLine() throws Exception {
        analyzerSays(true, "", "Leak under kitchen sink");
        agentWorksThrough(submitDraft("7.2", plumber.getId()));

        MaintenanceRequest request = submit("The kitchen sink is leaking");

        AgentDraft draft = draftRepository.findByRequestId(request.getId()).orElseThrow();
        assertThat(draft.getTenantReplyText()).isEqualTo("We'll send a plumber.");
        assertThat(firstAgentPrompt()).contains("Other topics (not repairs; don't answer them): (none)");
    }

    // --- The agent's rules ---

    @Test
    void repairGetsADraftCitingARealClauseAndVendor() throws Exception {
        analyzerSays(true, "", "Leak under kitchen sink");
        agentWorksThrough(submitDraft("7.2", plumber.getId()));

        MaintenanceRequest request = submit("The kitchen sink is leaking");

        assertThat(request.getStatus()).isEqualTo(RequestStatus.AWAITING_APPROVAL);
        assertThat(request.getCategory()).isEqualTo(ServiceCategory.PLUMBING);
        AgentDraft draft = draftRepository.findByRequestId(request.getId()).orElseThrow();
        assertThat(draft.getCitedClause().getClauseNumber()).isEqualTo("7.2");
        assertThat(draft.getVendor().getId()).isEqualTo(plumber.getId());
    }

    @Test
    void agentMustReadTheLeaseAndHistoryBeforeSubmitting() throws Exception {
        analyzerSays(true, "", "Leak under kitchen sink");
        // First it tries to skip straight to the answer, then does the work properly
        agentReplies(submitDraft("7.2", plumber.getId()),
                tool("get_lease_clauses", "{}"),
                tool("get_unit_history", "{}"),
                submitDraft("7.2", plumber.getId()));

        MaintenanceRequest request = submit("The kitchen sink is leaking");

        AgentDraft draft = draftRepository.findByRequestId(request.getId()).orElseThrow();
        assertThat(draft.getToolTrace()).contains("Rejected: agent hadn't checked lease and history yet");
        verify(museSpark, times(4)).send(anyList(), anyList(), any(), anyString());
    }

    @Test
    void madeUpClauseAndVendorAreDropped() throws Exception {
        analyzerSays(true, "", "Leak under kitchen sink");
        agentWorksThrough(submitDraft("99.9", 999_999));

        MaintenanceRequest request = submit("The kitchen sink is leaking");

        AgentDraft draft = draftRepository.findByRequestId(request.getId()).orElseThrow();
        assertThat(draft.getCitedClause()).isNull();
        assertThat(draft.getVendor()).isNull();
    }

    @Test
    void agentThatNeverSubmitsFailsAndCanBeRetried() throws Exception {
        analyzerSays(true, "", "Leak under kitchen sink");
        when(museSpark.send(anyList(), anyList(), any(), anyString()))
                .thenReturn(new AssistantMessage("I think a plumber should look at it.", null));

        MaintenanceRequest request = submit("The kitchen sink is leaking");

        assertThat(request.getAiStatus()).isEqualTo(AiStatus.FAILED);
        assertThat(request.getAiError()).contains("did not submit a draft");
        assertThat(draftRepository.findByRequestId(request.getId())).isEmpty();
        mvc.perform(get("/api/manager/requests/unfinished").with(as(owner)))
                .andExpect(jsonPath("$[0].aiStatus").value("FAILED"));

        // Retry: this time the agent finishes
        agentWorksThrough(submitDraft("7.2", plumber.getId()));
        mvc.perform(post("/api/manager/requests/{id}/retry-ai", request.getId()).with(as(owner)).with(csrf()))
                .andExpect(status().isOk());
        assertThat(request.getAiStatus()).isEqualTo(AiStatus.READY);
        assertThat(request.getStatus()).isEqualTo(RequestStatus.AWAITING_APPROVAL);
    }

    // --- The manager's decision ---

    @Test
    void approvingMakesItAWorkOrderAndTellsTheTenant() throws Exception {
        AgentDraft draft = readyDraft();

        mvc.perform(post("/api/manager/drafts/{id}/approve", draft.getId()).with(as(owner)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalStatus").value("APPROVED"));

        assertThat(draft.getRequest().getStatus()).isEqualTo(RequestStatus.APPROVED);
        verify(emailService).send(eq(tenant.getEmail()), contains("Approved"), anyString());
        // Approved twice? No.
        mvc.perform(post("/api/manager/drafts/{id}/reject", draft.getId()).with(as(owner)).with(csrf()))
                .andExpect(status().isConflict());
    }

    @Test
    void rejectingKeepsTheReplyFromTheTenant() throws Exception {
        AgentDraft draft = readyDraft();

        mvc.perform(post("/api/manager/drafts/{id}/reject", draft.getId()).with(as(owner)).with(csrf()))
                .andExpect(status().isOk());

        assertThat(draft.getRequest().getStatus()).isEqualTo(RequestStatus.REJECTED);
        mvc.perform(get("/api/tenant/requests").with(as(tenant)))
                .andExpect(jsonPath("$[0].replyFromManagement").doesNotExist());
    }

    @Test
    void anotherOwnerCantApprove() throws Exception {
        AgentDraft draft = readyDraft();

        mvc.perform(post("/api/manager/drafts/{id}/approve", draft.getId()).with(as(data.owner())).with(csrf()))
                .andExpect(status().isForbidden());
        assertThat(draft.getRequest().getStatus()).isEqualTo(RequestStatus.AWAITING_APPROVAL);
    }

    // --- Helpers ---

    // The tenant sends a text-only report; the AI steps run before this returns
    private MaintenanceRequest submit(String description) throws Exception {
        mvc.perform(multipart("/api/tenant/requests").param("description", description).with(as(tenant)).with(csrf()))
                .andExpect(status().isCreated());
        return requestRepository.findByTenantIdOrderByCreatedAtDesc(tenant.getId()).getFirst();
    }

    private AgentDraft readyDraft() throws Exception {
        analyzerSays(true, "", "Leak under kitchen sink");
        agentWorksThrough(submitDraft("7.2", plumber.getId()));
        MaintenanceRequest request = submit("The kitchen sink is leaking");
        return draftRepository.findByRequestId(request.getId()).orElseThrow();
    }

    // What "Muse Spark" answers when asked to analyze the report
    private void analyzerSays(boolean maintenanceIssue, String otherTopics, String summary) {
        when(museSpark.complete(anyList(), anyMap(), anyString())).thenReturn("""
                {"maintenanceIssue": %s, "otherTopics": "%s", "summary": "%s", "category": "PLUMBING",
                 "urgency": "MEDIUM", "urgencyReason": "Contained leak", "photoObservations": "", "damagePhrase": ""}
                """.formatted(maintenanceIssue, otherTopics, summary));
    }

    // The agent does the normal steps, then gives `finalAnswer`
    private void agentWorksThrough(AssistantMessage finalAnswer) {
        agentReplies(tool("get_lease_clauses", "{}"),
                tool("get_unit_history", "{}"),
                tool("find_vendors", "{\"category\": \"PLUMBING\"}"),
                finalAnswer);
    }

    // The agent's answers, one per model call, in order
    private void agentReplies(AssistantMessage first, AssistantMessage... rest) {
        when(museSpark.send(anyList(), anyList(), any(), anyString())).thenReturn(first, rest);
    }

    private final AtomicInteger callIds = new AtomicInteger();

    private AssistantMessage tool(String name, String argumentsJson) {
        return new AssistantMessage(null, List.of(
                new ToolCall("call-" + callIds.incrementAndGet(), "function", new FunctionCall(name, argumentsJson))));
    }

    private AssistantMessage submitDraft(String clause, long vendorId) {
        return tool("submit_draft", """
                {"responsibility": "LANDLORD", "citedClauseNumber": "%s", "vendorId": %d,
                 "workOrderText": "Fix the leak under the kitchen sink.", "tenantReplyText": "We'll send a plumber.",
                 "reasoning": "Clause 7.2 makes leaks the landlord's job."}
                """.formatted(clause, vendorId));
    }

    // The request description the agent was given on its first call
    @SuppressWarnings("unchecked")
    private String firstAgentPrompt() {
        ArgumentCaptor<List<Message>> messages = ArgumentCaptor.forClass(List.class);
        verify(museSpark, atLeastOnce()).send(messages.capture(), anyList(), any(), anyString());
        // Message 0 is the system prompt, message 1 describes the request
        return String.valueOf(messages.getAllValues().getFirst().get(1).content());
    }
}
