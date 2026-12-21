CREATE TABLE media_assets (
    id                UUID PRIMARY KEY,
    legacy_id         VARCHAR(24) UNIQUE,
    owner_user_id     UUID         NOT NULL,
    store_id          UUID,
    kind              VARCHAR(20)  NOT NULL DEFAULT 'IMAGE'
        CHECK (kind IN ('IMAGE','DOCUMENT')),
    status            VARCHAR(20)  NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','READY','FAILED','DELETED')),
    original_filename VARCHAR(255),
    content_type      VARCHAR(100) NOT NULL,
    byte_size         BIGINT       NOT NULL CHECK (byte_size > 0),
    checksum_sha256   VARCHAR(64)  NOT NULL,
    storage_key       TEXT         NOT NULL UNIQUE,
    cdn_url           TEXT,
    width             INT,
    height            INT,
    in_use            BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at        TIMESTAMPTZ
);
CREATE INDEX ix_media_owner ON media_assets (owner_user_id, created_at DESC);

CREATE TABLE media_variants (
    id          UUID PRIMARY KEY,
    media_id    UUID NOT NULL REFERENCES media_assets(id) ON DELETE CASCADE,
    name        VARCHAR(20) NOT NULL CHECK (name IN ('thumb','card','full')),
    storage_key TEXT        NOT NULL,
    cdn_url     TEXT        NOT NULL,
    width       INT,
    height      INT,
    byte_size   BIGINT,
    UNIQUE (media_id, name)
);

CREATE TABLE upload_sessions (
    id            UUID PRIMARY KEY,
    media_id      UUID NOT NULL REFERENCES media_assets(id) ON DELETE CASCADE,
    presigned_url TEXT NOT NULL,
    expires_at    TIMESTAMPTZ NOT NULL,
    completed_at  TIMESTAMPTZ
);
