-- G2.2: historical FX rates. A conversion for an event at time T uses the newest rate with effective_at <= T
-- (never the current time). Global reference data, not tenant-scoped, so no row-level security.
CREATE TABLE IF NOT EXISTS fx_rates (
    id             BIGSERIAL      PRIMARY KEY,
    base_currency  CHAR(3)        NOT NULL,
    quote_currency CHAR(3)        NOT NULL,
    rate           NUMERIC(20,10) NOT NULL CHECK (rate > 0),
    effective_at   TIMESTAMPTZ    NOT NULL,
    source         VARCHAR(64),
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_fx_rates_pair_time UNIQUE (base_currency, quote_currency, effective_at)
);

CREATE INDEX IF NOT EXISTS idx_fx_rates_lookup ON fx_rates (base_currency, quote_currency, effective_at DESC);
