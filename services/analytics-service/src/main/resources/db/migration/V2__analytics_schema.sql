-- analytics-service P12 (P12-T6, P12-T8, P12-T10): §21.6 verbatim, plus fact_users (§5.15) and the columns and
-- local tables marked below. Facts come only from events and from order-service's internal order view (A-5).
-- fact_payments, dim_date and a platform rollup view are not created: no endpoint reads them (Q-10).

CREATE TABLE dim_store (
    store_id     UUID PRIMARY KEY,
    store_name   VARCHAR(160) NOT NULL,
    owner_id     UUID NOT NULL,
    plan         VARCHAR(20) NOT NULL,
    province     VARCHAR(80),
    created_at   TIMESTAMPTZ NOT NULL,
    verified_at  TIMESTAMPTZ
);
CREATE INDEX ix_dim_store_owner ON dim_store (owner_id);                  -- added: the seller dashboard finds the caller's store

CREATE TABLE dim_product (
    product_id   UUID PRIMARY KEY,
    store_id     UUID NOT NULL,
    name         VARCHAR(200) NOT NULL,
    category     VARCHAR(80) NOT NULL,
    status       VARCHAR(20) NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL,
    stock        INT                                                      -- added: the dashboard's low-stock list (Q-120)
);
CREATE INDEX ix_dim_product_store ON dim_product (store_id);

CREATE TABLE fact_sales (
    id            UUID PRIMARY KEY,
    order_id      UUID NOT NULL,
    order_line_id UUID NOT NULL UNIQUE,
    order_number  VARCHAR(20) NOT NULL,
    store_id      UUID NOT NULL,
    product_id    UUID NOT NULL,
    buyer_id      UUID,
    channel       VARCHAR(20) NOT NULL,
    payment_method VARCHAR(20) NOT NULL,
    status        VARCHAR(20) NOT NULL,
    quantity      INT NOT NULL,
    gross         NUMERIC(14,2) NOT NULL,
    refunded      NUMERIC(14,2) NOT NULL DEFAULT 0,
    commission    NUMERIC(14,2) NOT NULL DEFAULT 0,
    net           NUMERIC(14,2) NOT NULL,
    ordered_at    TIMESTAMPTZ NOT NULL,
    delivered_at  TIMESTAMPTZ,
    product_name  VARCHAR(200)                                            -- added: product names in reports (Q-118)
);
CREATE INDEX ix_fact_sales_store_time ON fact_sales (store_id, ordered_at DESC);
CREATE INDEX ix_fact_sales_product_time ON fact_sales (product_id, ordered_at DESC);
CREATE INDEX ix_fact_sales_order ON fact_sales (order_id);               -- added: refresh and POS refunds by order
CREATE INDEX ix_fact_sales_time ON fact_sales (ordered_at);              -- added: platform-wide reports

CREATE TABLE daily_rollups (
    store_id  UUID NOT NULL,
    day       DATE NOT NULL,
    orders    INT NOT NULL DEFAULT 0,
    units     INT NOT NULL DEFAULT 0,
    gross     NUMERIC(14,2) NOT NULL DEFAULT 0,
    refunded  NUMERIC(14,2) NOT NULL DEFAULT 0,
    net       NUMERIC(14,2) NOT NULL DEFAULT 0,
    PRIMARY KEY (store_id, day)
);
CREATE INDEX ix_daily_rollups_day ON daily_rollups (day);                -- added: platform-wide reports

CREATE TABLE report_jobs (
    id           UUID PRIMARY KEY,
    type         VARCHAR(30) NOT NULL CHECK (type IN ('SALES','SELLERS','PRODUCTS','GROWTH')),
    params       JSONB NOT NULL DEFAULT '{}',
    status       VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','RUNNING','DONE','FAILED')),
    file_url     TEXT,
    error        TEXT,
    requested_by UUID NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ
);
CREATE INDEX ix_report_jobs_requester ON report_jobs (requested_by, created_at DESC);
CREATE INDEX ix_report_jobs_pending ON report_jobs (created_at) WHERE status = 'PENDING';   -- added: the job worker

-- §5.15 names fact_users (user_id, role, registered_at, status); the admin analytics counts read it.
CREATE TABLE fact_users (
    user_id       UUID PRIMARY KEY,
    role          VARCHAR(20) NOT NULL,
    registered_at TIMESTAMPTZ NOT NULL,
    status        VARCHAR(20) NOT NULL
);
CREATE INDEX ix_fact_users_registered ON fact_users (registered_at);

-- Local (Q-121): a finished report's file, served through a signed link; no object storage client exists yet.
CREATE TABLE report_files (
    job_id       UUID PRIMARY KEY REFERENCES report_jobs (id) ON DELETE CASCADE,
    file_name    VARCHAR(120) NOT NULL,
    content_type VARCHAR(60)  NOT NULL,
    content      BYTEA        NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL
);

-- Local (Q-117): orders whose facts must be re-read from order-service. version guards a mark that arrives
-- while the order is being read, so the newer mark is never lost.
CREATE TABLE analytics_order_refresh (
    order_id    UUID PRIMARY KEY,
    version     BIGINT        NOT NULL,
    due_at      TIMESTAMPTZ   NOT NULL,
    attempts    INT           NOT NULL DEFAULT 0,
    last_error  VARCHAR(1024),
    updated_at  TIMESTAMPTZ   NOT NULL
);
CREATE INDEX ix_analytics_order_refresh_due ON analytics_order_refresh (due_at);
