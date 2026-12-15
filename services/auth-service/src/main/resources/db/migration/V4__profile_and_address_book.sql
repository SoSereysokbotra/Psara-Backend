-- P1-T12: buyer profile and address book fields.
--
-- §20.16 accepts {name?,phone?,locale?,avatarMediaId?} on PATCH /api/auth/me and §9 row 36 requires
-- locale + avatar, but §6.2's users sketch has neither column. Both are added here; existing rows keep
-- the documented template default locale "en" (Q-38). No avatar row can be validated until
-- media-service ships in P7, so avatar_media_id is a plain UUID reference, not a foreign key (A-5).
ALTER TABLE users ADD COLUMN locale VARCHAR(10) NOT NULL DEFAULT 'en';
ALTER TABLE users ADD COLUMN avatar_media_id UUID;

-- §20.16's create/update body includes a required `label` and §9 row 37 requires a soft delete; the
-- §6.2 sketch has neither. Label is nullable at the database level only so the migration is safe for
-- any pre-existing row; the API requires it on create and update.
ALTER TABLE user_addresses ADD COLUMN label VARCHAR(60);
ALTER TABLE user_addresses ADD COLUMN deleted_at TIMESTAMPTZ;

CREATE INDEX ix_address_user_active ON user_addresses (user_id) WHERE deleted_at IS NULL;
