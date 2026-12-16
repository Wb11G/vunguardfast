package main

import (
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"os"
	"strings"
	"time"
	"unicode"
	"unicode/utf8"

	"github.com/golang-jwt/jwt/v5"
	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"
	"github.com/jackc/pgx/v5/pgxpool"
	"golang.org/x/crypto/bcrypt"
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

func (s *server) routes() http.Handler {
	m := http.NewServeMux()
	screen := &screenRelay{server: s, sessions: make(map[uuid.UUID]*screenSession), now: time.Now}
	m.HandleFunc("GET /health/live", endpoint(func(w http.ResponseWriter, r *http.Request) error {
		writeJSON(w, 200, M{"status": "ok"})
		return nil
	}))
	m.HandleFunc("GET /health/ready", endpoint(func(w http.ResponseWriter, r *http.Request) error {
		if err := s.db.Ping(r.Context()); err != nil {
			return &httpError{503, "database_unavailable", "Database belum siap"}
		}
		writeJSON(w, 200, M{"status": "ready"})
		return nil
	}))
	m.HandleFunc("POST /api/v1/auth/login", endpoint(s.login))
	m.HandleFunc("POST /api/v1/device/enroll", endpoint(s.enroll))
	m.HandleFunc("POST /api/v1/device/heartbeat", endpoint(s.heartbeat))
	m.HandleFunc("POST /api/v1/device/diagnostics/storage", endpoint(s.storageDiagnostic))
	m.HandleFunc("POST /api/v1/device/actions/poll", endpoint(s.pollAction))
	m.HandleFunc("POST /api/v1/device/actions/{id}/result", endpoint(s.actionResult))
	m.HandleFunc("GET /api/v1/device/screen/request", endpoint(screen.pending))
	m.HandleFunc("POST /api/v1/device/screen/{session}/start", endpoint(screen.start))
	m.HandleFunc("POST /api/v1/device/screen/{session}/frame", endpoint(screen.upload))
	m.HandleFunc("POST /api/v1/device/screen/{session}/h264", endpoint(screen.uploadVideo))
	m.HandleFunc("GET /api/v1/device/screen/{session}/input", endpoint(screen.nextInput))
	m.HandleFunc("GET /api/v1/device/screen/{session}/input/stream", endpoint(screen.streamInput))
	m.HandleFunc("POST /api/v1/device/screen/{session}/stop", endpoint(screen.stopDevice))
	admin := func(pattern string, role int, h adminHandler) {
		m.HandleFunc(pattern, endpoint(func(w http.ResponseWriter, r *http.Request) error {
			actor, err := s.authenticateUser(r)
			if err != nil {
				return err
			}
			if roleRank(actor.Role) < role {
				return &httpError{403, "forbidden", "Peran tidak memiliki izin"}
			}
			return h(w, r, actor)
		}))
	}
	admin("GET /api/v1/me", 1, func(w http.ResponseWriter, r *http.Request, u user) error { writeJSON(w, 200, u); return nil })
	admin("GET /api/v1/users", 3, s.users)
	admin("POST /api/v1/users", 3, s.createUser)
	admin("GET /api/v1/stores", 1, s.stores)
	admin("POST /api/v1/stores", 3, s.createStore)
	admin("GET /api/v1/locations", 1, s.locations)
	admin("POST /api/v1/locations", 3, s.createLocation)
	admin("POST /api/v1/enrollment-codes", 3, s.createEnrollment)
	admin("GET /api/v1/devices", 1, s.devices)
	admin("GET /api/v1/devices/{id}", 1, s.deviceDetail)
	admin("POST /api/v1/devices/{id}/location", 3, s.assignLocation)
	admin("POST /api/v1/devices/{id}/recovery-code", 3, func(w http.ResponseWriter, r *http.Request, actor user) error {
		return s.createRecoveryCode(w, r, actor, screen.endDeviceSession)
	})
	admin("POST /api/v1/devices/{id}/actions", 2, s.createAction)
	admin("POST /api/v1/devices/{id}/screen", 2, screen.request)
	admin("GET /api/v1/devices/{id}/screen/{session}", 2, screen.status)
	admin("GET /api/v1/devices/{id}/screen/{session}/frame", 2, screen.download)
	admin("GET /api/v1/devices/{id}/screen/{session}/stream", 2, screen.stream)
	admin("GET /api/v1/devices/{id}/screen/{session}/h264", 2, screen.videoStream)
	admin("POST /api/v1/devices/{id}/screen/{session}/input", 2, screen.sendInput)
	admin("POST /api/v1/devices/{id}/screen/{session}/stop", 2, screen.stopWeb)
	if device, err := uuid.Parse(os.Getenv("VENDGUARD_SCRCPY_DEVICE_ID")); err == nil && device != uuid.Nil {
		relay := newScrcpyRelay(s, device)
		admin("GET /api/v1/devices/{id}/scrcpy", 2, func(w http.ResponseWriter, r *http.Request, _ user) error {
			writeJSON(w, 200, M{"configured": relay.matches(r)})
			return nil
		})
		admin("POST /api/v1/devices/{id}/scrcpy", 2, relay.start)
		admin("GET /api/v1/devices/{id}/scrcpy/{session}", 2, relay.status)
		admin("POST /api/v1/devices/{id}/scrcpy/{session}/stop", 2, relay.stop)
		m.HandleFunc("GET /remote-display/{session}/{asset...}", endpoint(relay.display))
	}
	admin("GET /api/v1/audit", 3, s.audit)
	return m
}

func bearer(r *http.Request) string {
	scheme, value, _ := strings.Cut(r.Header.Get("Authorization"), " ")
	if !strings.EqualFold(scheme, "Bearer") || len(value) > 4096 {
		return ""
	}
	return value
}

func roleRank(role string) int {
	switch role {
	case "ADMIN":
		return 3
	case "OPERATOR":
		return 2
	case "VIEWER":
		return 1
	}
	return 0
}

func validText(s string, max int) bool {
	return s != "" && utf8.RuneCountInString(s) <= max && strings.IndexFunc(s, unicode.IsControl) < 0
}

func validPassword(s string) bool { return len(s) >= 12 && len(s) <= 72 }
func hashSecret(s string) string  { sum := sha256.Sum256([]byte(s)); return hex.EncodeToString(sum[:]) }
func randomSecret(n int) string {
	b := make([]byte, n)
	rand.Read(b)
	return base64.RawURLEncoding.EncodeToString(b)
}

func (s *server) authenticateUser(r *http.Request) (user, error) {
	var u user
	token, err := jwt.ParseWithClaims(bearer(r), &jwt.RegisteredClaims{}, func(t *jwt.Token) (any, error) {
		return []byte(s.cfg.secret), nil
	}, jwt.WithValidMethods([]string{"HS256"}), jwt.WithIssuer(s.cfg.issuer),
		jwt.WithAudience(s.cfg.audience), jwt.WithExpirationRequired())
	if err != nil || !token.Valid {
		return u, denied()
	}
	subject, err := token.Claims.GetSubject()
	if err != nil {
		return u, denied()
	}
	id, err := uuid.Parse(subject)
	if err != nil {
		return u, denied()
	}
	err = s.db.QueryRow(r.Context(), "SELECT id::text,username,role FROM users WHERE id=$1 AND active", id).
		Scan(&u.ID, &u.Username, &u.Role)
	if errors.Is(err, pgx.ErrNoRows) {
		return u, denied()
	}
	return u, err
}

var dummyPasswordHash = []byte("$2a$12$RkwF32QtMh25ZUJJ6HkqcO8ctT8ECGYa.wEZfcfv4hGeI1nwodNiq")

func (s *server) login(w http.ResponseWriter, r *http.Request) error {
	var in struct{ Username, Password string }
	if err := readJSON(w, r, &in); err != nil {
		return err
	}
	in.Username = strings.TrimSpace(in.Username)
	if !validText(in.Username, 80) || in.Password == "" || len(in.Password) > 72 {
		return denied()
	}
	var u user
	var hash string
	err := s.db.QueryRow(r.Context(), `SELECT id::text,username,role,password_hash FROM users
		WHERE lower(username)=lower($1) AND active`, in.Username).Scan(&u.ID, &u.Username, &u.Role, &hash)
	if errors.Is(err, pgx.ErrNoRows) {
		_ = bcrypt.CompareHashAndPassword(dummyPasswordHash, []byte(in.Password))
		return denied()
	}
	if err != nil {
		return err
	}
	if bcrypt.CompareHashAndPassword([]byte(hash), []byte(in.Password)) != nil {
		return denied()
	}
	now := time.Now().UTC()
	exp := now.Add(s.cfg.sessionTTL)
	claims := jwt.MapClaims{"iss": s.cfg.issuer, "aud": []string{s.cfg.audience}, "sub": u.ID, "username": u.Username,
		"role": u.Role, "iat": now.Unix(), "exp": exp.Unix(), "jti": uuid.NewString()}
	signed, err := jwt.NewWithClaims(jwt.SigningMethodHS256, claims).SignedString([]byte(s.cfg.secret))
	if err != nil {
		return err
	}
	if err := recordAudit(r.Context(), s.db, u.ID, "ADMIN_LOGIN", "user", u.ID, nil); err != nil {
		return err
	}
	writeJSON(w, 200, M{"token": signed, "expiresAt": exp, "user": u})
	return nil
}
