-- V4: remember non-maintenance topics a tenant raised in a request (e.g. "paying rent late").
-- The AI doesn't answer them; the reply to the tenant points them to their property manager instead.
ALTER TABLE maintenance_requests
    ADD COLUMN other_topics VARCHAR(500) NULL;
