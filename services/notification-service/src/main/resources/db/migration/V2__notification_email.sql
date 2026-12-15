-- KhmerCraft notification-service schema (P1-T17, spec §21.7 + §6.2).
-- email_templates is the spec §21.7 table verbatim (PRIMARY KEY (code, locale)): subject/body/
-- text templates are data (with a version column), edited without a deployment. The two P1 codes
-- are seeded; every other §21.7 code arrives with its owning phase (A-4: no pre-built later-phase
-- rows). email_logs follows §6.2 with no FK to email_templates: a log must outlive template edits.

CREATE TABLE email_templates (
    code         VARCHAR(80)  NOT NULL,
    locale       VARCHAR(10)  NOT NULL DEFAULT 'en',
    subject      VARCHAR(255) NOT NULL,
    body_html    TEXT         NOT NULL,
    body_text    TEXT         NOT NULL,
    version      INT          NOT NULL DEFAULT 1,
    active       BOOLEAN      NOT NULL DEFAULT TRUE,
    updated_by   UUID,
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (code, locale)
);

CREATE TABLE email_logs (
    id                  UUID PRIMARY KEY,
    to_email            VARCHAR(254) NOT NULL,
    template_code       VARCHAR(64)  NOT NULL,
    status              VARCHAR(20)  NOT NULL CHECK (status IN ('sent', 'failed')),
    provider_message_id VARCHAR(254),
    error               VARCHAR(1024),
    sent_at             TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_email_logs_template ON email_logs (template_code, sent_at DESC);

-- P1 seeds: the two templates auth-service already requests (verify-email from registration and
-- resend-code; password-reset from password reset). Variables match the auth-service payloads:
-- verify-email {name, code, expiresInMinutes}; password-reset {name, resetUrl, expiresInMinutes}.
-- `name` in the greeting may be absent on password reset (auth-service sends only what it has);
-- the rendering service defaults a blank/absent name (see EmailDeliveryService).
INSERT INTO email_templates (code, locale, subject, body_html, body_text, version, active, updated_by)
VALUES
    ('verify-email', 'en',
     'Verify your email — KhmerCraft',
     '<html><body><p>Hi [[${name}]],</p><p>Welcome to KhmerCraft. Your verification code is:</p>'
         || '<p><strong>[[${code}]]</strong></p>'
         || '<p>This code expires in [[${expiresInMinutes}]] minutes.</p>'
         || '<p>If you did not create this account, you can ignore this email.</p></body></html>',
     'Hi |${name}|,

Welcome to KhmerCraft. Your verification code is:

|${code}|

This code expires in |${expiresInMinutes}| minutes.

If you did not create this account, you can ignore this email.',
     1, TRUE, NULL),
    ('password-reset', 'en',
     'Reset your password — KhmerCraft',
     '<html><body><p>Hi [[${name}]],</p><p>We received a request to reset your KhmerCraft password. '
         || 'Reset it here:</p>'
         || '<p><a th:href="${resetUrl}">Reset your password</a></p>'
         || '<p>This link expires in [[${expiresInMinutes}]] minutes. If you did not request this, '
         || 'you can ignore this email.</p></body></html>',
     'Hi |${name}|,

We received a request to reset your KhmerCraft password. Reset it here:

|${resetUrl}|

This link expires in |${expiresInMinutes}| minutes. If you did not request this, you can ignore this email.',
     1, TRUE, NULL);
