package com.leasepilot.backend.model;

import java.time.Instant;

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

// A lease PDF the owner uploaded for a tenant (linked to the tenant's invite, so it works before
// and after the tenant signs up). Muse Spark pulls out the repair clauses; the owner reviews them,
// and once applied they replace the standard clauses the agent reads.
@Entity
@Table(name = "lease_documents")
public class LeaseDocument {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "invite_id")
    private TenantInvite invite;

    // Where the PDF is saved, relative to the uploads folder
    @Column(nullable = false)
    private String filePath;

    // The name the owner's file had, only for showing it back to them
    @Column(nullable = false)
    private String fileName;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 30)
    private LeaseDocumentStatus status = LeaseDocumentStatus.PROCESSING;

    // The clauses as JSON: first as the AI found them, then as the owner edited and applied them
    @Column(columnDefinition = "MEDIUMTEXT")
    private String clausesJson;

    // Why reading failed (status FAILED), or why nothing was found (NO_CLAUSES)
    @Column(columnDefinition = "TEXT")
    private String error;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    private Instant appliedAt;

    protected LeaseDocument() {
        // required by JPA
    }

    public LeaseDocument(TenantInvite invite, String filePath, String fileName) {
        this.invite = invite;
        this.filePath = filePath;
        this.fileName = fileName;
    }

    public Long getId() { return id; }
    public TenantInvite getInvite() { return invite; }
    public String getFilePath() { return filePath; }
    public String getFileName() { return fileName; }
    public LeaseDocumentStatus getStatus() { return status; }
    public String getClausesJson() { return clausesJson; }
    public String getError() { return error; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getAppliedAt() { return appliedAt; }

    public void setFilePath(String filePath) { this.filePath = filePath; }
    public void setStatus(LeaseDocumentStatus status) { this.status = status; }
    public void setClausesJson(String clausesJson) { this.clausesJson = clausesJson; }
    public void setError(String error) { this.error = error; }

    public void markApplied() {
        this.status = LeaseDocumentStatus.APPLIED;
        this.appliedAt = Instant.now();
    }
}
