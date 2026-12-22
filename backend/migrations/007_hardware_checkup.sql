ALTER TABLE telemetry ADD COLUMN IF NOT EXISTS battery_present BOOLEAN;
ALTER TABLE telemetry ADD COLUMN IF NOT EXISTS cpu_temperature_c DOUBLE PRECISION;
ALTER TABLE telemetry ADD COLUMN IF NOT EXISTS cpu_temperature_source TEXT;

CREATE TABLE IF NOT EXISTS device_hardware_checkups (
    device_id UUID PRIMARY KEY REFERENCES devices(id) ON DELETE CASCADE,
    report_id UUID NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    results JSONB NOT NULL CHECK (jsonb_typeof(results) = 'array')
);
