CREATE TABLE stock_reservations (
    order_id UUID PRIMARY KEY,
    status VARCHAR(16) NOT NULL CHECK (status IN ('RESERVED', 'RELEASED')),
    lines_json TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    released_at TIMESTAMPTZ
);
