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
