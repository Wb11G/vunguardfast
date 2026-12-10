package main

import (
	"context"
	"errors"
	"log/slog"
	"net/http"
	"net/http/httputil"
	"net/url"
	"strings"
	"sync"
	"time"

	"github.com/google/uuid"
)

const scrcpyViewerJoinTimeout = 45 * time.Second

type scrcpyRelay struct {
	server   *server
	device   uuid.UUID
	client   *http.Client
	manager  string
	upstream *url.URL
	mu       sync.Mutex
	active   *scrcpySession
}

type scrcpySession struct {
	id, owner string
	ctx       context.Context
	cancel    context.CancelFunc
	streaming bool
}

func newScrcpyRelay(s *server, device uuid.UUID) *scrcpyRelay {
	return &scrcpyRelay{
		server: s, device: device,
		client:   &http.Client{Timeout: 8 * time.Second},
		manager:  "http://scrcpy:6081",
		upstream: &url.URL{Scheme: "http", Host: "scrcpy:6080"},
	}
}

func (relay *scrcpyRelay) control(ctx context.Context, method, path string) (int, error) {
	req, err := http.NewRequestWithContext(ctx, method, relay.manager+path, nil)
	if err != nil {
		return 0, err
	}
	resp, err := relay.client.Do(req)
	if err != nil {
		return 0, &httpError{503, "scrcpy_unavailable", "Layanan scrcpy tidak dapat dijangkau"}
	}
	defer resp.Body.Close()
	return resp.StatusCode, nil
}

func (relay *scrcpyRelay) matches(r *http.Request) bool {
	return r.PathValue("id") == relay.device.String()
}

func (relay *scrcpyRelay) enrolled(ctx context.Context) error {
	var exists bool
	err := relay.server.db.QueryRow(ctx, "SELECT EXISTS (SELECT 1 FROM devices WHERE id=$1 AND revoked_at IS NULL)", relay.device).Scan(&exists)
	if err != nil {
		return err
	}
	if !exists {
		return missing("Perangkat belum terdaftar atau sudah dicabut")
	}
	return nil
}

func (relay *scrcpyRelay) start(w http.ResponseWriter, r *http.Request, actor user) error {
	if !relay.matches(r) {
		return missing("Perangkat belum dipasangkan ke scrcpy")
	}
	if err := relay.enrolled(r.Context()); err != nil {
		return err
	}
	relay.mu.Lock()
	defer relay.mu.Unlock()
	if relay.active != nil {
		return conflict("Sesi scrcpy sudah dibuka")
	}

	// The manager is reachable only from the dedicated Docker network.
	status, err := relay.control(r.Context(), "POST", "/start")
	if err != nil {
		return err
	}
	if status != 204 {
		return conflict("Layanan scrcpy belum siap. Coba lagi sebentar.")
	}
	ctx, cancel := context.WithCancel(context.Background())
	session := &scrcpySession{id: uuid.NewString(), owner: actor.ID, ctx: ctx, cancel: cancel}
	if err := recordAudit(r.Context(), relay.server.db, actor.ID, "SCRCPY_STARTED", "device", relay.device.String(), M{"sessionId": session.id}); err != nil {
		cancel()
		_, _ = relay.control(context.Background(), "POST", "/stop")
		return err
	}
	relay.active = session
	joinDeadline := time.AfterFunc(scrcpyViewerJoinTimeout, func() {
		relay.mu.Lock()
		defer relay.mu.Unlock()
		if relay.active == session && !session.streaming {
			cancel()
		}
	})
	go func() {
		<-ctx.Done()
		joinDeadline.Stop()
		relay.end(session)
	}()
	writeJSON(w, 201, M{"sessionId": session.id})
	return nil
}

func (relay *scrcpyRelay) end(session *scrcpySession) error {
	relay.mu.Lock()
	defer relay.mu.Unlock()
	if relay.active != session {
		return nil
	}
	session.cancel()
	_, stopErr := relay.control(context.Background(), "POST", "/stop")
	relay.active = nil
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	auditErr := recordAudit(ctx, relay.server.db, session.owner, "SCRCPY_STOPPED", "device", relay.device.String(), M{"sessionId": session.id})
	return errors.Join(stopErr, auditErr)
}

func (relay *scrcpyRelay) owned(r *http.Request, actor user) *scrcpySession {
	relay.mu.Lock()
	defer relay.mu.Unlock()
	session := relay.active
	if session == nil || session.id != r.PathValue("session") || session.owner != actor.ID || session.ctx.Err() != nil {
		return nil
	}
	return session
}

func (relay *scrcpyRelay) status(w http.ResponseWriter, r *http.Request, actor user) error {
	if !relay.matches(r) {
		return missing("Perangkat belum dipasangkan ke scrcpy")
	}
	session := relay.owned(r, actor)
	if session == nil {
		return screenEnded
	}
	if err := relay.enrolled(r.Context()); err != nil {
		_ = relay.end(session)
		return err
	}
	state, err := relay.control(r.Context(), "GET", "/status")
	if err != nil || (state != 200 && state != 202) {
		_ = relay.end(session)
		return &httpError{410, "scrcpy_ended", "Sesi scrcpy berakhir. Periksa koneksi ADB perangkat."}
	}
	if state == 200 {
		writeJSON(w, 200, M{"ready": true})
	} else {
		writeJSON(w, 200, M{"ready": false})
	}
	return nil
}

func (relay *scrcpyRelay) stop(w http.ResponseWriter, r *http.Request, actor user) error {
	if !relay.matches(r) {
		return missing("Perangkat belum dipasangkan ke scrcpy")
	}
	if session := relay.owned(r, actor); session != nil {
		if err := relay.end(session); err != nil {
			return err
		}
	}
	w.WriteHeader(http.StatusNoContent)
	return nil
}

func (relay *scrcpyRelay) display(w http.ResponseWriter, r *http.Request) error {
	cookie, err := r.Cookie("vendguard_session")
	if err != nil {
		return denied()
	}
	auth := r.Clone(r.Context())
	auth.Header.Set("Authorization", "Bearer "+cookie.Value)
	actor, err := relay.server.authenticateUser(auth)
	if err != nil {
		return err
	}
	if roleRank(actor.Role) < 2 {
		return &httpError{403, "forbidden", "Peran tidak memiliki izin"}
	}
	session := relay.owned(r, actor)
	if session == nil {
		return screenEnded
	}

	asset := r.PathValue("asset")
	socket := asset == "websockify"
	if socket {
		origin, err := url.Parse(r.Header.Get("Origin"))
		if err != nil || origin.Host != r.Host || (origin.Scheme != "http" && origin.Scheme != "https") || !strings.EqualFold(r.Header.Get("Upgrade"), "websocket") {
			return &httpError{403, "origin_forbidden", "Koneksi browser tidak diizinkan"}
		}
		if err := relay.enrolled(r.Context()); err != nil {
			return err
		}
		relay.mu.Lock()
		if relay.active != session || session.streaming || session.ctx.Err() != nil {
			relay.mu.Unlock()
			return conflict("Sesi layar sudah tersambung atau ditutup")
		}
		session.streaming = true
		relay.mu.Unlock()
		defer func() {
			if err := relay.end(session); err != nil {
				slog.Warn("Penghentian sesi scrcpy", "error", err)
			}
		}()
	} else if asset != "vnc.html" && asset != "defaults.json" && asset != "mandatory.json" && asset != "package.json" &&
		!strings.HasPrefix(asset, "app/") &&
		!strings.HasPrefix(asset, "core/") && !strings.HasPrefix(asset, "vendor/") {
		return missing("Berkas layar tidak tersedia")
	}

	ctx, cancel := context.WithCancel(r.Context())
	defer cancel()
	stopCancel := context.AfterFunc(session.ctx, cancel)
	defer stopCancel()
	if socket {
		go func() {
			timer := time.NewTicker(15 * time.Second)
			defer timer.Stop()
			for {
				select {
				case <-ctx.Done():
					return
				case <-timer.C:
					check, finish := context.WithTimeout(ctx, 3*time.Second)
					current, err := relay.server.authenticateUser(auth.WithContext(check))
					active := err == nil && roleRank(current.Role) >= 2 && relay.enrolled(check) == nil
					finish()
					if !active {
						cancel()
						return
					}
				}
			}
		}()
	}
	proxy := &httputil.ReverseProxy{Rewrite: func(p *httputil.ProxyRequest) {
		p.SetURL(relay.upstream)
		p.Out.URL.Path = "/" + asset
		p.Out.URL.RawPath = ""
		p.Out.URL.RawQuery = ""
		p.Out.Header.Del("Cookie")
		p.Out.Header.Del("Authorization")
	}, ModifyResponse: func(resp *http.Response) error {
		resp.Header.Set("Cache-Control", "no-store")
		resp.Header.Set("Content-Security-Policy", "frame-ancestors 'self'")
		resp.Header.Set("Referrer-Policy", "no-referrer")
		resp.Header.Del("Set-Cookie")
		return nil
	}}
	proxy.ServeHTTP(w, r.WithContext(ctx))
	return nil
}
