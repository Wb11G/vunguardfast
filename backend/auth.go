package main

import (
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"github.com/golang-jwt/jwt/v5"
	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"golang.org/x/crypto/bcrypt"
	"net/http"
	"strings"
	"time"
	"unicode"
	"unicode/utf8"
)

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
