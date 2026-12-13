-- V5: lease PDFs uploaded by owners. Muse Spark reads the repair clauses out of the PDF; the owner
-- reviews them, and once applied they replace the standard clauses for that tenant.
CREATE TABLE lease_documents (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    invite_id    BIGINT       NOT NULL,
    file_path    VARCHAR(255) NOT NULL,
    file_name    VARCHAR(255) NOT NULL,
    status       VARCHAR(30)  NOT NULL,
    clauses_json MEDIUMTEXT,
    error        TEXT,
    created_at   DATETIME(6)  NOT NULL,
    applied_at   DATETIME(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_lease_documents_invite FOREIGN KEY (invite_id) REFERENCES tenant_invites (id)
) ENGINE=InnoDB;
