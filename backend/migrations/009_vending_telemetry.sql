ALTER TABLE device_machine_telemetry ADD COLUMN IF NOT EXISTS temperature_c DOUBLE PRECISION;
ALTER TABLE device_machine_telemetry ADD COLUMN IF NOT EXISTS temperature_sensor_ok BOOLEAN;
ALTER TABLE device_machine_telemetry ADD COLUMN IF NOT EXISTS board_connected BOOLEAN;
ALTER TABLE device_machine_telemetry ADD COLUMN IF NOT EXISTS serial_port VARCHAR(48);
ALTER TABLE device_machine_telemetry ADD COLUMN IF NOT EXISTS baud_rate VARCHAR(16);
ALTER TABLE device_machine_telemetry ADD COLUMN IF NOT EXISTS drop_sensor_enabled BOOLEAN;
ALTER TABLE device_machine_telemetry ADD COLUMN IF NOT EXISTS drive_board_version VARCHAR(64);
ALTER TABLE device_machine_telemetry ADD COLUMN IF NOT EXISTS cooler_mode VARCHAR(16);
ALTER TABLE device_machine_telemetry ADD COLUMN IF NOT EXISTS target_temperature_c SMALLINT;
ALTER TABLE device_machine_telemetry ADD COLUMN IF NOT EXISTS glass_heater_on BOOLEAN;
ALTER TABLE device_machine_telemetry ADD COLUMN IF NOT EXISTS led_on BOOLEAN;
ALTER TABLE device_machine_telemetry ADD COLUMN IF NOT EXISTS total_slots SMALLINT NOT NULL DEFAULT 0;
ALTER TABLE device_machine_telemetry ADD COLUMN IF NOT EXISTS green_slots SMALLINT NOT NULL DEFAULT 0;
ALTER TABLE device_machine_telemetry ADD COLUMN IF NOT EXISTS yellow_slots SMALLINT NOT NULL DEFAULT 0;
ALTER TABLE device_machine_telemetry ADD COLUMN IF NOT EXISTS red_slots SMALLINT NOT NULL DEFAULT 0;
ALTER TABLE device_machine_telemetry ADD COLUMN IF NOT EXISTS slots JSONB NOT NULL DEFAULT '[]'::JSONB;
ALTER TABLE device_machine_telemetry ADD COLUMN IF NOT EXISTS last_dispense JSONB;
ALTER TABLE device_machine_telemetry ADD COLUMN IF NOT EXISTS last_serial_error VARCHAR(160);

CREATE TABLE IF NOT EXISTS vending_commands (
    id UUID PRIMARY KEY,
    device_id UUID NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    command_type VARCHAR(32) NOT NULL CHECK (command_type IN (
        'QUERY_ALL_SLOTS', 'QUERY_SLOT', 'TEST_SLOT', 'SET_COOLER', 'SET_LED', 'SET_GLASS_HEATER', 'SYNC_SNAPSHOT'
    )),
    payload JSONB NOT NULL DEFAULT '{}'::JSONB,
    requested_by UUID NOT NULL REFERENCES users(id),
    requested_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    delivered_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    status VARCHAR(20) NOT NULL CHECK (status IN ('PENDING', 'DELIVERED', 'SUCCEEDED', 'FAILED', 'EXPIRED')),
    result_message VARCHAR(500)
);
CREATE INDEX IF NOT EXISTS vending_commands_device_status_idx ON vending_commands(device_id, status, requested_at);
