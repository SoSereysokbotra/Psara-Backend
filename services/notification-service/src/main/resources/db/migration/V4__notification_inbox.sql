-- notification-service P12 (P12-T3, P12-T4): in-app notifications (§6.2 verbatim plus a de-duplication column),
-- the local facts needed to address a notification, the dispatch queue for email and looked-up recipients, and the
-- twelve email templates of §21.7 that P1 did not seed. Columns beyond the spec are marked; see DATA_MODEL.md and
-- open-questions Q-112..Q-116. notification_preferences is not created: no endpoint reads or writes it (Q-10, Q-115).

CREATE TABLE notifications (
    id              UUID PRIMARY KEY,
    user_id         UUID         NOT NULL,
    type            VARCHAR(60)  NOT NULL,
    title           VARCHAR(200) NOT NULL,
    body            TEXT         NOT NULL,
    data            JSONB,
    read_at         TIMESTAMPTZ,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    source_event_id UUID         NOT NULL                -- NOTIF-2: one notification per event and recipient
);
CREATE UNIQUE INDEX ux_notifications_event_user ON notifications (source_event_id, user_id);
CREATE INDEX ix_notifications_user ON notifications (user_id, created_at DESC, id DESC);
CREATE INDEX ix_notifications_unread ON notifications (user_id) WHERE read_at IS NULL;

-- Facts copied from events (A-5: never read another schema), so a notification can be addressed without a call.
CREATE TABLE notification_store_owners (            -- store.created.v1 / store.updated.v1, or a store-service lookup
    store_id   UUID PRIMARY KEY,
    owner_id   UUID        NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE notification_orders (                  -- order.placed.v1: later order and payment events name no buyer
    order_id     UUID PRIMARY KEY,
    buyer_id     UUID        NOT NULL,
    order_number VARCHAR(40) NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE notification_support_cases (           -- support.case.opened.v1: later support events name no store
    case_id    UUID PRIMARY KEY,
    store_id   UUID         NOT NULL,
    buyer_id   UUID,
    subject    VARCHAR(200) NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Work that needs a remote call (a store owner to look up, an address to send to) is done outside the consumer
-- transaction by NotificationDispatcher, with retries and backoff (A-6, NOTIF-4).
CREATE TABLE notification_dispatches (
    id               UUID PRIMARY KEY,
    source_event_id  UUID          NOT NULL,
    event_type       VARCHAR(120)  NOT NULL,
    recipient_kind   VARCHAR(20)   NOT NULL CHECK (recipient_kind IN ('USER', 'STORE_OWNER')),
    recipient_ref    UUID          NOT NULL,         -- the user id, or the store id whose owner is meant
    user_id          UUID,                           -- set once known
    in_app_pending   BOOLEAN       NOT NULL,
    title            VARCHAR(200)  NOT NULL,
    body             TEXT          NOT NULL,
    data             JSONB,
    email_template   VARCHAR(80),
    email_variables  JSONB,
    locale           VARCHAR(10)   NOT NULL DEFAULT 'en',
    status           VARCHAR(20)   NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'DONE', 'FAILED')),
    attempts         INT           NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    claimed_until    TIMESTAMPTZ,
    last_error       VARCHAR(1024),
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    UNIQUE (source_event_id, recipient_kind, recipient_ref)   -- (eventId, templateCode) per recipient, SERVICE_CATALOG §3.14
);
CREATE INDEX ix_notification_dispatches_due ON notification_dispatches (next_attempt_at) WHERE status = 'PENDING';

-- §21.7: the remaining template codes. Variables are filled by NotificationRules; `name` comes from auth-service.
INSERT INTO email_templates (code, locale, subject, body_html, body_text, version, active, updated_by)
VALUES
    ('order-placed', 'en', 'Your order [[${orderNumber}]] is placed — Psara',
     '<html><body><p>Hi [[${name}]],</p><p>Thank you for your order <strong>[[${orderNumber}]]</strong> of [[${totalAmount}]].</p>'
         || '<p>We will let you know when the seller confirms it.</p></body></html>',
     'Hi |${name}|,

Thank you for your order |${orderNumber}| of |${totalAmount}|.

We will let you know when the seller confirms it.', 1, TRUE, NULL),
    ('order-confirmed', 'en', 'Your order [[${orderNumber}]] is confirmed — Psara',
     '<html><body><p>Hi [[${name}]],</p><p>The seller confirmed your order <strong>[[${orderNumber}]]</strong> and is preparing it.</p></body></html>',
     'Hi |${name}|,

The seller confirmed your order |${orderNumber}| and is preparing it.', 1, TRUE, NULL),
    ('order-shipped', 'en', 'Your order [[${orderNumber}]] is on its way — Psara',
     '<html><body><p>Hi [[${name}]],</p><p>Your order <strong>[[${orderNumber}]]</strong> has been shipped.</p></body></html>',
     'Hi |${name}|,

Your order |${orderNumber}| has been shipped.', 1, TRUE, NULL),
    ('order-delivered', 'en', 'Your order [[${orderNumber}]] was delivered — Psara',
     '<html><body><p>Hi [[${name}]],</p><p>Your order <strong>[[${orderNumber}]]</strong> was delivered. '
         || 'We hope you love it — you can now review what you bought.</p></body></html>',
     'Hi |${name}|,

Your order |${orderNumber}| was delivered. We hope you love it — you can now review what you bought.', 1, TRUE, NULL),
    ('order-cancelled', 'en', 'Your order [[${orderNumber}]] was cancelled — Psara',
     '<html><body><p>Hi [[${name}]],</p><p>Your order <strong>[[${orderNumber}]]</strong> was cancelled.</p>'
         || '<p>[[${reason}]]</p></body></html>',
     'Hi |${name}|,

Your order |${orderNumber}| was cancelled.

|${reason}|', 1, TRUE, NULL),
    ('review-reply', 'en', 'The seller replied to your review — Psara',
     '<html><body><p>Hi [[${name}]],</p><p>The seller replied to your review. Open the product on Psara to read it.</p></body></html>',
     'Hi |${name}|,

The seller replied to your review. Open the product on Psara to read it.', 1, TRUE, NULL),
    ('seller-welcome', 'en', 'Welcome to Psara, [[${storeName}]]',
     '<html><body><p>Hi [[${name}]],</p><p>Your store <strong>[[${storeName}]]</strong> is ready. '
         || 'Add your products and start selling.</p></body></html>',
     'Hi |${name}|,

Your store |${storeName}| is ready. Add your products and start selling.', 1, TRUE, NULL),
    ('seller-approved', 'en', 'Your seller application is approved — Psara',
     '<html><body><p>Hi [[${name}]],</p><p>Good news: your application to sell on Psara is approved.</p></body></html>',
     'Hi |${name}|,

Good news: your application to sell on Psara is approved.', 1, TRUE, NULL),
    ('seller-rejected', 'en', 'Your seller application — Psara',
     '<html><body><p>Hi [[${name}]],</p><p>We could not approve your application to sell on Psara.</p>'
         || '<p>[[${reason}]]</p></body></html>',
     'Hi |${name}|,

We could not approve your application to sell on Psara.

|${reason}|', 1, TRUE, NULL),
    ('payout-paid', 'en', 'Your payout of [[${amount}]] was paid — Psara',
     '<html><body><p>Hi [[${name}]],</p><p>We paid [[${amount}]] to your payout account (reference [[${reference}]]).</p></body></html>',
     'Hi |${name}|,

We paid |${amount}| to your payout account (reference |${reference}|).', 1, TRUE, NULL),
    ('subscription-activated', 'en', 'Your [[${plan}]] plan is active — Psara',
     '<html><body><p>Hi [[${name}]],</p><p>Your <strong>[[${plan}]]</strong> plan is active until [[${periodEnd}]].</p></body></html>',
     'Hi |${name}|,

Your |${plan}| plan is active until |${periodEnd}|.', 1, TRUE, NULL),
    ('support-reply', 'en', 'New reply on your support case — Psara',
     '<html><body><p>Hi [[${name}]],</p><p>There is a new reply on your support case:</p>'
         || '<blockquote>[[${preview}]]</blockquote></body></html>',
     'Hi |${name}|,

There is a new reply on your support case:

|${preview}|', 1, TRUE, NULL);
