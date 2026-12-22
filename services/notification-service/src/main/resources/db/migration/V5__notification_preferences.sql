-- notification-service P12-T5: the §5.10 notification_preferences table (Q-115). `type` is a notification category
-- (ORDER, ADVERTISEMENT, FINANCE, SUPPORT, REVIEW, STORE), the event family the seller feed already shows. A missing
-- row means both channels are on. email.requested.v1 (verify-email, password-reset) never reads this table.

CREATE TABLE notification_preferences (
    user_id        UUID        NOT NULL,
    type           VARCHAR(30) NOT NULL CHECK (type IN ('ORDER', 'ADVERTISEMENT', 'FINANCE', 'SUPPORT', 'REVIEW', 'STORE')),
    email_enabled  BOOLEAN     NOT NULL DEFAULT TRUE,
    in_app_enabled BOOLEAN     NOT NULL DEFAULT TRUE,
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),   -- not in §5.10
    PRIMARY KEY (user_id, type)
);
