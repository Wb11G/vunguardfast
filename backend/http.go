package main

import (
	"encoding/json"
	"errors"
	"github.com/jackc/pgx/v5/pgconn"
	"github.com/jackc/pgx/v5/pgxpool"
	"io"
	"log/slog"
	"net/http"
)

type server struct {
	db  *pgxpool.Pool
	cfg config
}
type M = map[string]any
type user struct {
	ID       string `json:"id"`
	Username string `json:"username"`
	Role     string `json:"role"`
}
type httpError struct {
	status        int
	code, message string
}

func (e *httpError) Error() string  { return e.message }
func invalid(message string) error  { return &httpError{400, "invalid_request", message} }
func denied() error                 { return &httpError{401, "unauthorized", "Kredensial tidak valid"} }
func missing(message string) error  { return &httpError{404, "not_found", message} }
func conflict(message string) error { return &httpError{409, "conflict", message} }

type handler func(http.ResponseWriter, *http.Request) error
type adminHandler func(http.ResponseWriter, *http.Request, user) error

func writeJSON(w http.ResponseWriter, status int, value any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	if err := json.NewEncoder(w).Encode(value); err != nil {
		slog.Debug("Respons terputus", "error", err)
	}
}

func readJSON(w http.ResponseWriter, r *http.Request, dst any) error {
	r.Body = http.MaxBytesReader(w, r.Body, 32<<10)
	d := json.NewDecoder(r.Body)
	d.DisallowUnknownFields()
	if err := d.Decode(dst); err != nil {
		return invalid("JSON tidak valid")
	}
	if err := d.Decode(new(any)); !errors.Is(err, io.EOF) {
		return invalid("Kirim satu objek JSON")
	}
	return nil
}

func endpoint(h handler) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "no-store")
		err := h(w, r)
		if err == nil {
			return
		}
		var api *httpError
		var dbErr *pgconn.PgError
		switch {
		case errors.As(err, &api):
		case errors.As(err, &dbErr) && dbErr.Code == "23505":
			api = &httpError{409, "conflict", "Data dengan identitas ini sudah ada"}
		case errors.As(err, &dbErr) && dbErr.Code == "23503":
			api = &httpError{404, "not_found", "Data terkait tidak ditemukan"}
		default:
			slog.Error("Permintaan gagal", "method", r.Method, "route", r.Pattern, "error", err)
			api = &httpError{500, "internal_error", "Terjadi kesalahan pada server"}
		}
		writeJSON(w, api.status, M{"error": api.code, "message": api.message})
	}
}
