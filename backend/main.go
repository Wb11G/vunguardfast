package main

import (
	"context"
	_ "embed"
	"errors"
	"fmt"
	"log/slog"
	"net"
	"net/http"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"syscall"
	"time"
	_ "time/tzdata"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
	"golang.org/x/crypto/bcrypt"
)

//go:embed migrations/001_initial.sql
var initialSchema string

type config struct {
	listen, secret, issuer, audience string
	admin, password                  string
	sessionTTL                       time.Duration
	onlineSeconds, actionSeconds     int
}

func env(name, fallback string) string {
	if value := os.Getenv(name); value != "" {
		return value
	}
	return fallback
}

func boundedInt(name string, fallback, min, max int) (int, error) {
	value, err := strconv.Atoi(env(name, strconv.Itoa(fallback)))
	if err != nil || value < min || value > max {
		return 0, fmt.Errorf("%s harus %d–%d", name, min, max)
	}
	return value, nil
}

func loadConfig() (config, error) {
	c := config{
		secret: os.Getenv("JWT_SECRET"), issuer: env("JWT_ISSUER", "vendguard-api"),
		audience: env("JWT_AUDIENCE", "vendguard-admin"), admin: strings.TrimSpace(os.Getenv("BOOTSTRAP_ADMIN_USERNAME")),
		password: os.Getenv("BOOTSTRAP_ADMIN_PASSWORD"),
	}
	if len(c.secret) < 32 || strings.HasPrefix(c.secret, "ganti-") {
		return c, errors.New("isi JWT_SECRET dengan minimal 32 byte acak")
	}
	port, err := boundedInt("PORT", 8080, 1, 65535)
	if err != nil {
		return c, err
	}
	c.listen = net.JoinHostPort(env("LISTEN_HOST", "0.0.0.0"), strconv.Itoa(port))
	minutes, err := boundedInt("JWT_TTL_MINUTES", 480, 1, 1440)
	if err != nil {
		return c, err
	}
	c.sessionTTL = time.Duration(minutes) * time.Minute
	c.onlineSeconds, err = boundedInt("DEVICE_ONLINE_WINDOW_SECONDS", 90, 35, 3600)
	if err != nil {
		return c, err
	}
	c.actionSeconds, err = boundedInt("ACTION_TTL_SECONDS", 120, 35, 3600)
	return c, err
}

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

func run() error {
	c, err := loadConfig()
	if err != nil {
		return err
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	startup, cancel := context.WithTimeout(ctx, 30*time.Second)
	defer cancel()
	dbConfig, err := databaseConfig()
	if err != nil {
		return err
	}
	db, err := pgxpool.NewWithConfig(startup, dbConfig)
	if err != nil {
		return err
	}
	defer db.Close()
	if err := migrate(startup, db); err != nil {
		return fmt.Errorf("skema PostgreSQL: %w", err)
	}
	if err := bootstrap(startup, db, c); err != nil {
		return fmt.Errorf("admin awal: %w", err)
	}
	s := &server{db: db, cfg: c}
	h := &http.Server{Addr: c.listen, Handler: s.routes(), ReadHeaderTimeout: 5 * time.Second,
		ReadTimeout: 15 * time.Second, WriteTimeout: 20 * time.Second, IdleTimeout: 60 * time.Second, MaxHeaderBytes: 16384}
	done := make(chan error, 1)
	go func() {
		slog.Info("VendGuard API", "address", c.listen)
		done <- h.ListenAndServe()
	}()
	select {
	case err := <-done:
		if !errors.Is(err, http.ErrServerClosed) {
			return err
		}
		return nil
	case <-ctx.Done():
		shutdown, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		defer cancel()
		return h.Shutdown(shutdown)
	}
}

func main() {
	if err := run(); err != nil {
		slog.Error("VendGuard gagal mulai", "error", err)
		os.Exit(1)
	}
}
