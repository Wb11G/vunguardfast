ALTER TABLE enrollment_codes ADD COLUMN IF NOT EXISTS target_device_id UUID REFERENCES devices(id) ON DELETE CASCADE;
ALTER TABLE devices ADD COLUMN IF NOT EXISTS recovery_pending BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE IF NOT EXISTS device_storage_diagnostics (
    device_id UUID PRIMARY KEY REFERENCES devices(id) ON DELETE CASCADE,
    checked_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    source VARCHAR(24) NOT NULL CHECK (source IN ('SYSFS_ROOT', 'SYSFS_USER', 'UNAVAILABLE')),
    life_time_a_used_percent SMALLINT CHECK (life_time_a_used_percent BETWEEN 0 AND 100),
    life_time_b_used_percent SMALLINT CHECK (life_time_b_used_percent BETWEEN 0 AND 100),
    pre_eol_info SMALLINT CHECK (pre_eol_info BETWEEN 1 AND 3),
    detail VARCHAR(160)
);

CREATE TABLE IF NOT EXISTS device_machine_telemetry (
    device_id UUID PRIMARY KEY REFERENCES devices(id) ON DELETE CASCADE,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    source VARCHAR(24) NOT NULL DEFAULT 'HOST_CALLBACK' CHECK (source='HOST_CALLBACK'),
    door_status VARCHAR(12) CHECK (door_status IN ('OPEN', 'CLOSED', 'UNKNOWN')),
    temperature_display VARCHAR(64)
);
