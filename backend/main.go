package main

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"
	_ "time/tzdata"

	"github.com/jackc/pgx/v5/pgxpool"
)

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
