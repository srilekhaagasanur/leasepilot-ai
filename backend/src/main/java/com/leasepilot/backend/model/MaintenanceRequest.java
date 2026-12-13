package com.leasepilot.backend.model;

import java.time.Instant;
import java.time.LocalDate;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

// A problem a tenant reported. The tenant fills in the first fields; the AI fills in the rest.
// Old requests for a unit double as that unit's repair history.
@Entity
@Table(name = "maintenance_requests")
public class MaintenanceRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "unit_id")
    private Unit unit;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tenant_id")
    private AppUser tenant;

    // --- What the tenant sent ---

    @Column(columnDefinition = "TEXT")
    private String description;

    // Where the uploaded files are stored on disk (null if none was sent)
    private String photoPath;
    private String voiceNotePath;

    // --- What the AI worked out ---

    // Text of the voice note, from Muse Voice Transcribe
    @Column(columnDefinition = "TEXT")
    private String transcript;

    // One-line summary of the issue, from Muse Spark
    private String aiSummary;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(length = 30)
    private ServiceCategory category;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(length = 30)
    private Urgency urgency;

    // Why the AI chose that urgency, in one sentence
    @Column(columnDefinition = "TEXT")
    private String urgencyReason;

    // What the AI saw in the photo that matters for the repair
    @Column(columnDefinition = "TEXT")
    private String photoObservations;

    // Short noun phrase naming the damage (e.g. "water stain"), sent to SAM to find it in the photo
    private String damagePhrase;

    // Non-maintenance things the tenant also asked about (e.g. "paying rent late"), found by the AI.
    // The agent doesn't answer them; the tenant's reply points them to the manager instead.
    @Column(length = 500)
    private String otherTopics;

    // SAM 3.1's raw answer: a box and mask for each match. The frontend decodes and draws it.
    @Column(columnDefinition = "MEDIUMTEXT")
    private String damageSegmentation;

    // --- Background AI work ---

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(length = 30)
    private AiStatus aiStatus;

    // Why the AI couldn't finish (shown to the manager next to the Retry button)
    @Column(columnDefinition = "TEXT")
    private String aiError;

    // --- Lifecycle ---

    // Stored as plain text (not a MySQL ENUM), so adding a status never needs a database change
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 30)
    private RequestStatus status = RequestStatus.SUBMITTED;

    // --- Work order (after approval) ---

    // The repair date the landlord set when scheduling
    private LocalDate scheduledFor;

    // When the job was closed after being fixed: the tenant confirmed it, or LeasePilot closed it
    // automatically because the tenant didn't reply in time (null until then)
    private Instant tenantConfirmedAt;

    // --- Before/after check (when the landlord marks the job fixed with a photo) ---

    private String afterPhotoPath;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(length = 30)
    private FixCheck fixCheck;

    // Muse Spark's one-line explanation of its verdict
    @Column(length = 1000)
    private String fixCheckReason;

    // SAM 3.1's outline of damage still visible in the after photo (only when it's still visible)
    @Column(columnDefinition = "MEDIUMTEXT")
    private String afterSegmentation;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    private Instant resolvedAt;

    protected MaintenanceRequest() {
        // required by JPA
    }

    public MaintenanceRequest(Unit unit, AppUser tenant, String description) {
        this.unit = unit;
        this.tenant = tenant;
        this.description = description;
    }

    public Long getId() { return id; }
    public Unit getUnit() { return unit; }
    public AppUser getTenant() { return tenant; }
    public String getDescription() { return description; }
    public String getPhotoPath() { return photoPath; }
    public String getVoiceNotePath() { return voiceNotePath; }
    public String getTranscript() { return transcript; }
    public String getAiSummary() { return aiSummary; }
    public ServiceCategory getCategory() { return category; }
    public Urgency getUrgency() { return urgency; }
    public String getUrgencyReason() { return urgencyReason; }
    public String getPhotoObservations() { return photoObservations; }
    public String getDamagePhrase() { return damagePhrase; }
    public String getDamageSegmentation() { return damageSegmentation; }
    public String getOtherTopics() { return otherTopics; }
    public AiStatus getAiStatus() { return aiStatus; }
    public String getAiError() { return aiError; }
    public RequestStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getResolvedAt() { return resolvedAt; }
    public LocalDate getScheduledFor() { return scheduledFor; }
    public Instant getTenantConfirmedAt() { return tenantConfirmedAt; }
    public String getAfterPhotoPath() { return afterPhotoPath; }
    public FixCheck getFixCheck() { return fixCheck; }
    public String getFixCheckReason() { return fixCheckReason; }
    public String getAfterSegmentation() { return afterSegmentation; }

    public void setPhotoPath(String photoPath) { this.photoPath = photoPath; }
    public void setVoiceNotePath(String voiceNotePath) { this.voiceNotePath = voiceNotePath; }
    public void setTranscript(String transcript) { this.transcript = transcript; }
    public void setAiSummary(String aiSummary) { this.aiSummary = aiSummary; }
    public void setCategory(ServiceCategory category) { this.category = category; }
    public void setUrgency(Urgency urgency) { this.urgency = urgency; }
    public void setUrgencyReason(String urgencyReason) { this.urgencyReason = urgencyReason; }
    public void setPhotoObservations(String photoObservations) { this.photoObservations = photoObservations; }
    public void setDamagePhrase(String damagePhrase) { this.damagePhrase = damagePhrase; }
    public void setDamageSegmentation(String damageSegmentation) { this.damageSegmentation = damageSegmentation; }
    public void setOtherTopics(String otherTopics) { this.otherTopics = otherTopics; }
    public void setAiStatus(AiStatus aiStatus) { this.aiStatus = aiStatus; }
    public void setAiError(String aiError) { this.aiError = aiError; }
    public void setStatus(RequestStatus status) { this.status = status; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public void setResolvedAt(Instant resolvedAt) { this.resolvedAt = resolvedAt; }
    public void setScheduledFor(LocalDate scheduledFor) { this.scheduledFor = scheduledFor; }
    public void setTenantConfirmedAt(Instant tenantConfirmedAt) { this.tenantConfirmedAt = tenantConfirmedAt; }
    public void setFixCheck(FixCheck fixCheck) { this.fixCheck = fixCheck; }
    public void setFixCheckReason(String fixCheckReason) { this.fixCheckReason = fixCheckReason; }
    public void setAfterSegmentation(String afterSegmentation) { this.afterSegmentation = afterSegmentation; }

    // A new after photo starts a new check; null clears the old one (e.g. the job was marked fixed again)
    public void startFixCheck(String afterPhotoPath) {
        this.afterPhotoPath = afterPhotoPath;
        this.fixCheck = afterPhotoPath != null ? FixCheck.PROCESSING : null;
        this.fixCheckReason = null;
        this.afterSegmentation = null;
    }

    public void markResolved() {
        this.status = RequestStatus.RESOLVED;
        this.resolvedAt = Instant.now();
    }
}
