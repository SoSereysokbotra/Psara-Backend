-- P1-T9: storage for the change-password reuse rule (spec §9 row 38 "reject reuse of the last 3
-- hashes", SECURITY_ARCHITECTURE.md §4). The §6.2 DDL has no place for previous passwords, so this
-- table is an addition approved by the owner on 2026-12-10; see open-questions Q-47 and DATA_MODEL.md.
--
-- Each row is one PREVIOUS password hash (BCrypt), written when a password is replaced by change or
-- reset. The current hash stays in users.password_hash. The service keeps the 3 newest rows per user
-- and deletes older ones, so a user can never pick their current password or any of the 3 before it.
CREATE TABLE password_history (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    password_hash VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_password_history_user ON password_history (user_id, created_at DESC);
