-- V3: let a work order timeline entry have no author.
-- Entries made by LeasePilot itself (e.g. auto-closing a job the tenant never confirmed) aren't written by a person.

ALTER TABLE work_order_updates
    MODIFY author_id BIGINT NULL;
