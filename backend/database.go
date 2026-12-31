package main

import (
	"context"
	_ "embed"
	"errors"
	"os"
	"strings"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
	"golang.org/x/crypto/bcrypt"
)

//go:embed migrations/001_initial.sql
var initialSchema string

func databaseConfig() (*pgxpool.Config, error) {
	url := os.Getenv("DATABASE_URL")
	if url != "" && !strings.HasPrefix(url, "postgresql://") && !strings.HasPrefix(url, "postgres://") {
		return nil, errors.New("DATABASE_URL harus URL PostgreSQL tanpa awalan jdbc:")
	}
	if url == "" {
		url = "postgresql://"
	}
	c, err := pgxpool.ParseConfig(url)
	if err != nil {
		return nil, errors.New("konfigurasi koneksi PostgreSQL tidak valid")
	}
	c.MaxConns = 12
	c.ConnConfig.ConnectTimeout = 5 * time.Second
	return c, nil
}

//go:embed migrations/002_kiosk_navigation.sql
var kioskNavigationSchema string

//go:embed migrations/003_recovery_diagnostics.sql
var recoveryDiagnosticsSchema string

//go:embed migrations/004_remote_readiness.sql
var remoteReadinessSchema string

//go:embed migrations/005_unassigned_devices.sql
var unassignedSchema string

//go:embed migrations/006_device_type.sql
var deviceTypeSchema string

//go:embed migrations/007_hardware_checkup.sql
var hardwareCheckupSchema string

//go:embed migrations/008_device_presence.sql
var presenceSchema string

//go:embed migrations/009_vending_telemetry.sql
var vendingTelemetrySchema string

func migrate(ctx context.Context, db *pgxpool.Pool) error {
	tx, err := db.Begin(ctx)
	if err != nil {
		return err
	}
	defer tx.Rollback(ctx)
	if _, err := tx.Exec(ctx, "SELECT pg_advisory_xact_lock(34500719)"); err != nil {
		return err
	}
	var found int
	err = tx.QueryRow(ctx, `
		SELECT count(*) FROM pg_tables WHERE schemaname=current_schema()
		AND tablename IN ('users','stores','locations','enrollment_codes','devices','telemetry','device_actions','audit_logs')
	`).Scan(&found)
	if err != nil {
		return err
	}
	switch found {
	case 0:
		if _, err := tx.Exec(ctx, initialSchema); err != nil {
			return err
		}
	case 8:
		// VendGuard 2.0 uses the same initial schema as the former Kotlin service.
	default:
		return errors.New("skema VendGuard tidak lengkap; periksa database sebelum menjalankan migrasi")
	}
	if _, err := tx.Exec(ctx, kioskNavigationSchema); err != nil {
		return err
	}
	if _, err := tx.Exec(ctx, recoveryDiagnosticsSchema); err != nil {
		return err
	}
	if _, err := tx.Exec(ctx, remoteReadinessSchema); err != nil {
		return err
	}
	if _, err := tx.Exec(ctx, unassignedSchema); err != nil {
		return err
	}
	if _, err := tx.Exec(ctx, deviceTypeSchema); err != nil {
		return err
	}
	if _, err := tx.Exec(ctx, hardwareCheckupSchema); err != nil {
		return err
	}
	if _, err := tx.Exec(ctx, presenceSchema); err != nil {
		return err
	}
	if _, err := tx.Exec(ctx, vendingTelemetrySchema); err != nil {
		return err
	}
	return tx.Commit(ctx)
}

func bootstrap(ctx context.Context, db *pgxpool.Pool, c config) error {
	return transaction(ctx, db, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, "SELECT pg_advisory_xact_lock(34500719)"); err != nil {
			return err
		}
		var adminExists bool
		err := tx.QueryRow(ctx, "SELECT EXISTS (SELECT 1 FROM users WHERE role='ADMIN' AND active)").Scan(&adminExists)
		if err != nil || adminExists {
			return err
		}
		if !validText(c.admin, 80) || !validPassword(c.password) || strings.HasPrefix(c.password, "ganti-") {
			return errors.New("isi BOOTSTRAP_ADMIN_USERNAME dan password awal unik sepanjang 12–72 byte")
		}
		hash, err := bcrypt.GenerateFromPassword([]byte(c.password), 12)
		if err != nil {
			return err
		}
		inserted, err := tx.Exec(ctx, "INSERT INTO users(id,username,password_hash,role) VALUES ($1,$2,$3,'ADMIN') ON CONFLICT DO NOTHING", uuid.New(), c.admin, string(hash))
		if err == nil && inserted.RowsAffected() != 1 {
			return errors.New("username bootstrap sudah digunakan; pilih username baru atau periksa akun ADMIN")
		}
		return err
	})
}
