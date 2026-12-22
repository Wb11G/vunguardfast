ALTER TABLE devices ADD COLUMN IF NOT EXISTS device_type TEXT NOT NULL DEFAULT 'UNSPECIFIED'
    CHECK (device_type IN ('UNSPECIFIED', 'KIOSK', 'VENDING'));
CREATE TABLE IF NOT EXISTS deleted_device_credentials (
    device_id UUID PRIMARY KEY,
    token_hash TEXT NOT NULL
);
