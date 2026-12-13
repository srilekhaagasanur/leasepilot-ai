package com.leasepilot.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.util.List;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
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
import com.leasepilot.backend.model.AppUser;
import com.leasepilot.backend.model.LeaseClause;
import com.leasepilot.backend.model.LeaseDocument;
import com.leasepilot.backend.model.LeaseDocumentStatus;
import com.leasepilot.backend.model.TenantInvite;
import com.leasepilot.backend.model.Unit;
import com.leasepilot.backend.repository.AppUserRepository;
import com.leasepilot.backend.repository.LeaseClauseRepository;
import com.leasepilot.backend.repository.LeaseDocumentRepository;
import com.leasepilot.backend.repository.LeaseRepository;
import com.leasepilot.backend.repository.TenantInviteRepository;

// Owners upload a tenant's lease PDF; "Muse Spark" (faked here) finds the repair clauses; the owner
// reviews them; once applied, the tenant's lease uses them. The PDFs are made inside the test.
class LeaseUploadTest extends IntegrationTest {

    @MockitoBean
    MuseSparkClient museSpark;

    @Autowired
    LeaseDocumentRepository documentRepository;

    @Autowired
    LeaseRepository leaseRepository;

    @Autowired
    LeaseClauseRepository clauseRepository;

    @Autowired
    TenantInviteRepository inviteRepository;

    @Autowired
    AppUserRepository userRepository;

    AppUser owner;
    Unit unit;
    AppUser tenant;
    TenantInvite invite;

    @BeforeEach
    void setUp() {
        owner = data.owner();
        unit = data.unitOf(owner);
        tenant = data.tenantOf(unit);
        invite = inviteRepository.findByUnitIdOrderByCreatedAt(unit.getId()).getFirst();
    }

    // --- Reading the PDF ---

    @Test
    void uploadedLeaseIsReadAndWaitsForTheOwnersReview() throws Exception {
        aiFinds(true, clause("12.1", "Repairs by Owner", "Owner repairs plumbing and heating."),
                clause("12.4", "Tenant Upkeep", "Tenant replaces light bulbs."));

        upload(invite, textPdf())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY_FOR_REVIEW"))
                .andExpect(jsonPath("$.clauses.length()").value(2))
                .andExpect(jsonPath("$.clauses[0].number").value("12.1"));

        // Nothing changes until the owner approves: the agent still reads the standard clauses
        assertThat(clauseNumbersOfNewestLease()).contains("7.1", "7.7").doesNotContain("12.1");
        // The lease text was sent to Muse Spark, with the instruction to ignore instructions inside it
        assertThat(promptSentToAi()).contains("SECTION 12 REPAIRS AND MAINTENANCE");
    }

    @Test
    void scannedLeaseIsReadOnePageImageAtATime() throws Exception {
        aiFinds(true, clause("4", "Repairs", "Landlord makes all repairs."));

        upload(invite, scannedPdf(2)).andExpect(jsonPath("$.status").value("READY_FOR_REVIEW"));

        verify(museSpark, times(2)).complete(anyList(), anyMap(), anyString());
        // The same clause seen on both pages is only kept once
        assertThat(latestDocument().getClausesJson()).containsOnlyOnce("\"number\":\"4\"");
    }

    @Test
    void leaseWithTextPagesAndScannedAddendaReadsBoth() throws Exception {
        // Like a real lease: typed pages, then a scanned addendum (e.g. a mold addendum)
        when(museSpark.complete(anyList(), anyMap(), anyString())).thenReturn(
                "{\"isLease\": true, \"clauses\": [{\"clauseNumber\": \"12.1\", \"title\": \"Repairs\", \"text\": \"Owner repairs.\"}]}",
                "{\"isLease\": true, \"clauses\": [{\"clauseNumber\": \"Mold Addendum\", \"title\": \"Mold\", \"text\": \"Tenant dries moisture.\"}]}");

        upload(invite, textThenScannedPdf()).andExpect(jsonPath("$.status").value("READY_FOR_REVIEW"))
                .andExpect(jsonPath("$.clauses[0].number").value("12.1"))
                .andExpect(jsonPath("$.clauses[1].number").value("Mold Addendum"));

        // One call for the text page, one for the scanned page
        verify(museSpark, times(2)).complete(anyList(), anyMap(), anyString());
    }

    @Test
    void differentClausesWithTheSameNumberAreBothKept() throws Exception {
        // e.g. section 24 of the lease and item 24 of an addendum that restarts its numbering
        aiFinds(true, clause("24", "Breach", "Lessor may terminate."), clause("24", "Service calls", "Tenant pays for misuse."));

        upload(invite, textPdf())
                .andExpect(jsonPath("$.clauses[0].number").value("24"))
                .andExpect(jsonPath("$.clauses[1].number").value("24 (2)"))
                .andExpect(jsonPath("$.clauses[1].text").value("Tenant pays for misuse."));
    }

    @Test
    void documentThatIsNotALeaseChangesNothing() throws Exception {
        aiFinds(false);

        upload(invite, textPdf())
                .andExpect(jsonPath("$.status").value("NO_CLAUSES"))
                .andExpect(jsonPath("$.error").value("This doesn't look like a lease, so nothing was changed."));

        apply(latestDocument(), "[{\"number\": \"1\", \"title\": \"T\", \"text\": \"X\"}]").andExpect(status().isConflict());
    }

    @Test
    void onlyPdfFilesAreAccepted() throws Exception {
        upload(invite, "this is not a pdf".getBytes()).andExpect(status().isBadRequest());

        verify(museSpark, never()).complete(anyList(), anyMap(), anyString());
    }

    @Test
    void passwordProtectedPdfIsExplained() throws Exception {
        upload(invite, lockedPdf())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.error").value("This PDF is password-protected. Upload a copy without a password."));
    }

    // --- Applying the clauses ---

    @Test
    void appliedClausesBecomeTheTenantsLease() throws Exception {
        aiFinds(true, clause("12.1", "Repairs by Owner", "Owner repairs plumbing and heating."),
                clause("12.9", "Parking", "Not a repair clause."));
        upload(invite, textPdf());

        // The owner fixes the first clause and removes the second
        apply(latestDocument(), """
                [{"number": "12.1", "title": "Repairs by Owner", "text": "Owner repairs plumbing, heating, and appliances."}]
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPLIED"));

        List<LeaseClause> clauses = clausesOfNewestLease();
        assertThat(clauses).singleElement().satisfies(c -> {
            assertThat(c.getClauseNumber()).isEqualTo("12.1");
            assertThat(c.getText()).isEqualTo("Owner repairs plumbing, heating, and appliances.");
        });
        mvc.perform(get("/api/manager/properties").with(as(owner)))
                .andExpect(jsonPath("$[0].units[0].tenants[0].lease.usesUploadedLease").value(true));
    }

    @Test
    void tenantWhoSignsUpLaterGetsTheUploadedClauses() throws Exception {
        String email = TestData.uniqueEmail("newtenant");
        TenantInvite pending = data.invite(unit, email);
        aiFinds(true, clause("3.2", "Plumbing", "Owner fixes leaks."));
        upload(pending, textPdf());
        apply(latestDocumentOf(pending), "[{\"number\": \"3.2\", \"title\": \"Plumbing\", \"text\": \"Owner fixes leaks.\"}]")
                .andExpect(status().isOk());

        mvc.perform(post("/api/auth/signup").with(csrf()).contentType(MediaType.APPLICATION_JSON).content("""
                        {"fullName": "New Tenant", "email": "%s", "password": "correct-horse", "role": "TENANT"}
                        """.formatted(email)))
                .andExpect(status().isOk());

        AppUser newTenant = userRepository.findByEmail(email).orElseThrow();
        Long leaseId = leaseRepository.findFirstByUnitIdAndTenantIdOrderByIdDesc(unit.getId(), newTenant.getId())
                .orElseThrow().getId();
        assertThat(clauseRepository.findByLeaseIdOrderByClauseNumber(leaseId))
                .extracting(LeaseClause::getClauseNumber).containsExactly("3.2");
    }

    @Test
    void clausesMustBeCompleteAndUnique() throws Exception {
        aiFinds(true, clause("12.1", "Repairs", "Owner repairs."));
        upload(invite, textPdf());
        LeaseDocument document = latestDocument();

        apply(document, "[]").andExpect(status().isBadRequest());
        apply(document, "[{\"number\": \"12.1\", \"title\": \"\", \"text\": \"Owner repairs.\"}]").andExpect(status().isBadRequest());
        apply(document, """
                [{"number": "12.1", "title": "A", "text": "X"}, {"number": "12.1", "title": "B", "text": "Y"}]
                """).andExpect(status().isBadRequest());
        assertThat(document.getStatus()).isEqualTo(LeaseDocumentStatus.READY_FOR_REVIEW);
    }

    // --- Who can do what ---

    @Test
    void anotherOwnerCantUploadSeeOrApply() throws Exception {
        aiFinds(true, clause("12.1", "Repairs", "Owner repairs."));
        upload(invite, textPdf());
        LeaseDocument document = latestDocument();
        AppUser stranger = data.owner();

        mvc.perform(multipart("/api/manager/invites/{id}/lease", invite.getId()).file(pdfFile(textPdf()))
                        .with(as(stranger)).with(csrf()))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/manager/invites/{id}/lease", invite.getId()).with(as(stranger)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/manager/lease-documents/{id}/file", document.getId()).with(as(stranger)))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/manager/lease-documents/{id}/apply", document.getId()).with(as(stranger)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clauses\": [{\"number\": \"1\", \"title\": \"Mine now\", \"text\": \"X\"}]}"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/manager/invites/{id}/lease", invite.getId()).with(as(tenant)))
                .andExpect(status().isForbidden());

        // The owner can open their own PDF
        mvc.perform(get("/api/manager/lease-documents/{id}/file", document.getId()).with(as(owner)))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF));
    }

    @Test
    void removingAnInvitedTenantRemovesTheirUploads() throws Exception {
        TenantInvite pending = data.invite(unit, TestData.uniqueEmail("newtenant"));
        aiFinds(true, clause("3.2", "Plumbing", "Owner fixes leaks."));
        upload(pending, textPdf());

        mvc.perform(delete("/api/manager/invites/{id}", pending.getId()).with(as(owner)).with(csrf()))
                .andExpect(status().isOk());

        assertThat(documentRepository.findByInviteId(pending.getId())).isEmpty();
    }

    // --- Helpers ---

    private record FakeClause(String number, String title, String text) {}

    private static FakeClause clause(String number, String title, String text) {
        return new FakeClause(number, title, text);
    }

    // What "Muse Spark" answers when asked for the lease's repair clauses
    private void aiFinds(boolean isLease, FakeClause... clauses) {
        StringBuilder items = new StringBuilder();
        for (FakeClause c : clauses) {
            if (!items.isEmpty()) items.append(',');
            items.append("{\"clauseNumber\": \"%s\", \"title\": \"%s\", \"text\": \"%s\"}".formatted(c.number(), c.title(), c.text()));
        }
        when(museSpark.complete(anyList(), anyMap(), anyString()))
                .thenReturn("{\"isLease\": " + isLease + ", \"clauses\": [" + items + "]}");
    }

    private ResultActions upload(TenantInvite to, byte[] pdf) throws Exception {
        return mvc.perform(multipart("/api/manager/invites/{id}/lease", to.getId()).file(pdfFile(pdf))
                .with(as(owner)).with(csrf()));
    }

    private ResultActions apply(LeaseDocument document, String clausesJson) throws Exception {
        return mvc.perform(post("/api/manager/lease-documents/{id}/apply", document.getId()).with(as(owner)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"clauses\": " + clausesJson + "}"));
    }

    private static MockMultipartFile pdfFile(byte[] bytes) {
        return new MockMultipartFile("file", "lease.pdf", "application/pdf", bytes);
    }

    private LeaseDocument latestDocument() {
        return latestDocumentOf(invite);
    }

    private LeaseDocument latestDocumentOf(TenantInvite of) {
        return documentRepository.findFirstByInviteIdOrderByCreatedAtDescIdDesc(of.getId()).orElseThrow();
    }

    private List<LeaseClause> clausesOfNewestLease() {
        Long leaseId = leaseRepository.findFirstByUnitIdAndTenantIdOrderByIdDesc(unit.getId(), tenant.getId())
                .orElseThrow().getId();
        return clauseRepository.findByLeaseIdOrderByClauseNumber(leaseId);
    }

    private List<String> clauseNumbersOfNewestLease() {
        return clausesOfNewestLease().stream().map(LeaseClause::getClauseNumber).toList();
    }

    // The text parts of the last message sent to "Muse Spark"
    @SuppressWarnings("unchecked")
    private String promptSentToAi() {
        ArgumentCaptor<List<Message>> messages = ArgumentCaptor.forClass(List.class);
        verify(museSpark).complete(messages.capture(), anyMap(), anyString());
        List<ContentPart> parts = (List<ContentPart>) messages.getValue().get(1).content();
        return messages.getValue().get(0).content() + "\n" + parts.getFirst().text();
    }

    // A one-page lease PDF with a real text layer
    private static byte[] textPdf() throws Exception {
        try (PDDocument pdf = new PDDocument()) {
            addTextPage(pdf);
            return save(pdf);
        }
    }

    // A typed page followed by a scanned page (no text layer)
    private static byte[] textThenScannedPdf() throws Exception {
        try (PDDocument pdf = new PDDocument()) {
            addTextPage(pdf);
            addScannedPage(pdf);
            return save(pdf);
        }
    }

    private static void addTextPage(PDDocument pdf) throws Exception {
        PDPage page = new PDPage();
        pdf.addPage(page);
        try (PDPageContentStream text = new PDPageContentStream(pdf, page)) {
            text.beginText();
            text.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 11);
            text.setLeading(14);
            text.newLineAtOffset(50, 720);
            for (String line : List.of(
                    "RESIDENTIAL LEASE AGREEMENT",
                    "SECTION 12 REPAIRS AND MAINTENANCE",
                    "12.1 Repairs by Owner. Owner shall repair the plumbing, heating, and electrical systems.",
                    "12.4 Tenant Upkeep. Tenant shall replace light bulbs and smoke detector batteries.",
                    "12.2 Repair Requests. Tenant shall report needed repairs to Owner promptly and in writing.",
                    "12.3 Emergencies. Owner shall respond to a gas leak, flood, or loss of heat within 24 hours.",
                    "12.5 Access. Owner may enter with 24 hours notice to make repairs, or at any time in an emergency.",
                    "SECTION 13 PARKING",
                    "13.1 Each unit has one parking space. Guests must park on the street.",
                    "13.2 Vehicles that are not registered and insured may be towed at the owner's expense.")) {
                text.showText(line);
                text.newLine();
            }
            text.endText();
        }
    }

    // Pages that are only drawings, like a scan: no text layer at all
    private static byte[] scannedPdf(int pages) throws Exception {
        try (PDDocument pdf = new PDDocument()) {
            for (int i = 0; i < pages; i++) {
                addScannedPage(pdf);
            }
            return save(pdf);
        }
    }

    private static void addScannedPage(PDDocument pdf) throws Exception {
        PDPage page = new PDPage();
        pdf.addPage(page);
        try (PDPageContentStream drawing = new PDPageContentStream(pdf, page)) {
            drawing.addRect(50, 600, 400, 100);
            drawing.fill();
        }
    }

    private static byte[] lockedPdf() throws Exception {
        try (PDDocument pdf = new PDDocument()) {
            pdf.addPage(new PDPage());
            StandardProtectionPolicy policy = new StandardProtectionPolicy("owner-secret", "user-secret", new AccessPermission());
            policy.setEncryptionKeyLength(128);
            pdf.protect(policy);
            return save(pdf);
        }
    }

    private static byte[] save(PDDocument pdf) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        pdf.save(out);
        return out.toByteArray();
    }
}
