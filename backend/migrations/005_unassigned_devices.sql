-- Initial setup can take place before a store and location exist.
-- Keep the foreign keys for all assigned rows.
ALTER TABLE enrollment_codes ALTER COLUMN location_id DROP NOT NULL;
ALTER TABLE devices ALTER COLUMN location_id DROP NOT NULL;
