-- VendGuard 2.0 | PostgreSQL 17 schema reference
-- Sumber: backend/migrations/001_initial.sql sampai 008_device_presence.sql.
-- Jalankan hanya pada database kosong apabila membuat database baru secara manual.
-- File ini tidak berisi data, password, token, maupun kredensial produksi.

BEGIN;

-- 001_initial.sql

CREATE TABLE users (
    id UUID PRIMARY KEY,
    username VARCHAR(80) NOT NULL,
    password_hash VARCHAR(200) NOT NULL,
    role VARCHAR(20) NOT NULL CHECK (role IN ('ADMIN', 'OPERATOR', 'VIEWER')),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX users_username_lower_uq ON users (lower(username));

CREATE TABLE stores (
    id UUID PRIMARY KEY,
    code VARCHAR(32) NOT NULL UNIQUE,
    name VARCHAR(120) NOT NULL,
    address VARCHAR(300),
    timezone VARCHAR(80) NOT NULL DEFAULT 'Asia/Bangkok',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE locations (
    id UUID PRIMARY KEY,
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    code VARCHAR(32) NOT NULL,
    name VARCHAR(120) NOT NULL,
    description VARCHAR(300),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (store_id, code)
);

CREATE TABLE enrollment_codes (
    id UUID PRIMARY KEY,
    location_id UUID NOT NULL REFERENCES locations(id) ON DELETE CASCADE,
    code_hash CHAR(64) NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ NOT NULL,
    max_uses INTEGER NOT NULL CHECK (max_uses BETWEEN 1 AND 1000),
    used_count INTEGER NOT NULL DEFAULT 0,
    revoked_at TIMESTAMPTZ,
    created_by UUID NOT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE devices (
    id UUID PRIMARY KEY,
    installation_id UUID NOT NULL UNIQUE,
    location_id UUID NOT NULL REFERENCES locations(id),
    name VARCHAR(64) NOT NULL,
    device_token_hash CHAR(64) NOT NULL,
    sdk_version VARCHAR(32),
    android_version VARCHAR(32),
    model VARCHAR(120),
    allowed_actions TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    last_seen TIMESTAMPTZ,
    enrolled_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    revoked_at TIMESTAMPTZ
);
CREATE INDEX devices_location_idx ON devices(location_id);
CREATE INDEX devices_last_seen_idx ON devices(last_seen DESC);

CREATE TABLE telemetry (
    id BIGSERIAL PRIMARY KEY,
    device_id UUID NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    memory_free_bytes BIGINT NOT NULL,
    memory_total_bytes BIGINT NOT NULL,
    storage_free_bytes BIGINT NOT NULL,
    storage_total_bytes BIGINT NOT NULL,
    battery_level_percent INTEGER,
    battery_temperature_c DOUBLE PRECISION,
    charging BOOLEAN
);
CREATE INDEX telemetry_device_time_idx ON telemetry(device_id, recorded_at DESC);

CREATE TABLE device_actions (
    id UUID PRIMARY KEY,
    device_id UUID NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    action_type VARCHAR(48) NOT NULL CHECK (action_type IN ('OPEN_MAINTENANCE', 'REFRESH_STATUS', 'DEVICE_OWNER_REBOOT')),
    requested_by UUID NOT NULL REFERENCES users(id),
    requested_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    delivered_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    status VARCHAR(20) NOT NULL CHECK (status IN ('PENDING', 'DELIVERED', 'SUCCEEDED', 'FAILED', 'EXPIRED')),
    result_message VARCHAR(500)
);
CREATE INDEX actions_device_status_idx ON device_actions(device_id, status, requested_at);

CREATE TABLE audit_logs (
    id BIGSERIAL PRIMARY KEY,
    actor_user_id UUID REFERENCES users(id),
    action VARCHAR(80) NOT NULL,
    target_type VARCHAR(40) NOT NULL,
    target_id VARCHAR(80),
    details JSONB NOT NULL DEFAULT '{}'::JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX audit_created_at_idx ON audit_logs(created_at DESC);

-- 002_kiosk_navigation.sql

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'device_actions'::regclass AND conname = 'device_actions_type_v2_check'
    ) THEN
        ALTER TABLE device_actions
            DROP CONSTRAINT IF EXISTS device_actions_action_type_check,
            ADD CONSTRAINT device_actions_type_v2_check CHECK (action_type IN (
                'OPEN_MAINTENANCE', 'REFRESH_STATUS', 'DEVICE_OWNER_REBOOT',
                'KIOSK_HOME', 'KIOSK_BACK', 'KIOSK_DIAGNOSTICS'
            ));
    END IF;
END $$;

-- 003_recovery_diagnostics.sql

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

-- 004_remote_readiness.sql

ALTER TABLE devices ADD COLUMN IF NOT EXISTS remote_readiness JSONB;

-- 005_unassigned_devices.sql

-- Initial setup can take place before a store and location exist.
-- Keep the foreign keys for all assigned rows.
ALTER TABLE enrollment_codes ALTER COLUMN location_id DROP NOT NULL;
ALTER TABLE devices ALTER COLUMN location_id DROP NOT NULL;

-- 006_device_type.sql

ALTER TABLE devices ADD COLUMN IF NOT EXISTS device_type TEXT NOT NULL DEFAULT 'UNSPECIFIED'
    CHECK (device_type IN ('UNSPECIFIED', 'KIOSK', 'VENDING'));
CREATE TABLE IF NOT EXISTS deleted_device_credentials (
    device_id UUID PRIMARY KEY,
    token_hash TEXT NOT NULL
);

-- 007_hardware_checkup.sql

ALTER TABLE telemetry ADD COLUMN IF NOT EXISTS battery_present BOOLEAN;
ALTER TABLE telemetry ADD COLUMN IF NOT EXISTS cpu_temperature_c DOUBLE PRECISION;
ALTER TABLE telemetry ADD COLUMN IF NOT EXISTS cpu_temperature_source TEXT;

CREATE TABLE IF NOT EXISTS device_hardware_checkups (
    device_id UUID PRIMARY KEY REFERENCES devices(id) ON DELETE CASCADE,
    report_id UUID NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    results JSONB NOT NULL CHECK (jsonb_typeof(results) = 'array')
);

-- 008_device_presence.sql

CREATE TABLE IF NOT EXISTS device_presence (
    device_id UUID PRIMARY KEY REFERENCES devices(id) ON DELETE CASCADE,
    last_seen TIMESTAMPTZ NOT NULL DEFAULT now()
);

COMMIT;
