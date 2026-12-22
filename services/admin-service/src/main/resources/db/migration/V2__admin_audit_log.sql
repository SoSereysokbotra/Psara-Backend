-- admin-service schema (§21.5, P12-T13). V1 is the shared outbox/idempotency migration in db/platform.
-- One row per admin mutation, written from admin.action.performed.v1; the row id is the event id (Q-124).
CREATE TABLE admin_audit_log (
    id            UUID PRIMARY KEY,
    actor_user_id UUID NOT NULL,
    actor_email   VARCHAR(255) NOT NULL,
    action        VARCHAR(80) NOT NULL,
    entity_type   VARCHAR(60) NOT NULL,
    entity_id     VARCHAR(64),
    before        JSONB,
    after         JSONB,
    reason        VARCHAR(500),
    ip            INET,
    user_agent    TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_audit_entity ON admin_audit_log (entity_type, entity_id, created_at DESC);
CREATE INDEX ix_audit_actor ON admin_audit_log (actor_user_id, created_at DESC);
