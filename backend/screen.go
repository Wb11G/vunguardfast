package main

import (
	"bytes"
	"crypto/subtle"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"image/jpeg"
	"io"
	"mime"
	"net/http"
	"sync"
	"time"
	"unicode"
	"unicode/utf8"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
)

const (
	screenRequestTTL     = 2 * time.Minute
	screenViewerTTL      = 90 * time.Second
	screenVideoIdle      = 20 * time.Second
	screenStreamWrite    = 10 * time.Second
	screenFrameTTL       = 5 * time.Second
	screenMaxBytes       = 2 << 20
	screenMaxSessions    = 16
	screenVideoMaxPacket = 1 << 20
	screenInputWait      = 2500 * time.Millisecond
)

type screenRelay struct {
	server   *server
	mu       sync.Mutex
	sessions map[uuid.UUID]*screenSession
	now      func() time.Time
}

type screenSession struct {
	ID             uuid.UUID
	Owner          string
	Operator       string
	AndroidConsent bool
	AndroidControl bool
	RequestUntil   time.Time
	Active         bool
	ViewerUntil    time.Time
	Frame          []byte
	FrameAt        time.Time
	Seq            int
	Quality        int
	TargetFPS      int
	Codec          string
	VideoPackets   chan []byte
	DropUntilKey   bool
	LatestVideoKey []byte
	Inputs         []screenInput
	InputReady     chan struct{}
	PathInput      bool
	InputStream    bool
	Done           chan struct{}
}

type screenPoint struct {
	X float64 `json:"x"`
	Y float64 `json:"y"`
}

type screenInput struct {
	Points     []screenPoint `json:"points,omitempty"`
	Kind       string        `json:"kind"`
	Action     string        `json:"action,omitempty"`
	Key        string        `json:"key,omitempty"`
	Text       string        `json:"text,omitempty"`
	KeyCode    string        `json:"keyCode,omitempty"`
	X          float64       `json:"x"`
	Y          float64       `json:"y"`
	EndX       float64       `json:"endX"`
	EndY       float64       `json:"endY"`
	DurationMs int           `json:"durationMs"`
	QueuedAt   time.Time     `json:"-"`
}

var screenEnded = &httpError{410, "screen_ended", "Sesi layar sudah berakhir"}

func (session *screenSession) renewViewer(now time.Time) time.Time {
	session.ViewerUntil = now.Add(screenViewerTTL)
	if !session.Active && session.RequestUntil.Before(session.ViewerUntil) {
		return session.RequestUntil
	}
	return session.ViewerUntil
}

func (relay *screenRelay) removeExpired(now time.Time) {
	for device, session := range relay.sessions {
		if !now.Before(session.ViewerUntil) || (!session.Active && !now.Before(session.RequestUntil)) {
			relay.removeSession(device)
		} else if len(session.Frame) > 0 && now.Sub(session.FrameAt) >= screenFrameTTL {
			session.Frame = nil
		}
	}
}

func (relay *screenRelay) sweep() {
	relay.mu.Lock()
	defer relay.mu.Unlock()
	relay.removeExpired(relay.now())
}

func (relay *screenRelay) endDeviceSession(device uuid.UUID) {
	relay.mu.Lock()
	defer relay.mu.Unlock()
	relay.removeSession(device)
}

// The caller holds relay.mu.
func (relay *screenRelay) removeSession(device uuid.UUID) {
	if session := relay.sessions[device]; session != nil {
		session.notifyInputWaiters()
		if session.Done != nil {
			close(session.Done)
		}
	}
	delete(relay.sessions, device)
}

// The caller holds relay.mu.
func (session *screenSession) notifyInputWaiters() {
	if session.InputReady != nil {
		close(session.InputReady)
		session.InputReady = nil
	}
}

// The caller holds relay.mu.
func (session *screenSession) takeInput(now time.Time) *screenInput {
	for len(session.Inputs) > 0 {
		input := session.Inputs[0]
		session.Inputs = session.Inputs[1:]
		if now.Sub(input.QueuedAt) <= 3*time.Second {
			return &input
		}
	}
	return nil
}

// The caller holds relay.mu.
func (session *screenSession) waitForInput() <-chan struct{} {
	if session.InputReady == nil {
		session.InputReady = make(chan struct{})
	}
	return session.InputReady
}

func (relay *screenRelay) withSession(device, id uuid.UUID, operation func(*screenSession, time.Time) error) error {
	relay.mu.Lock()
	defer relay.mu.Unlock()
	now := relay.now()
	relay.removeExpired(now)
	session := relay.sessions[device]
	if session == nil || session.ID != id {
		return screenEnded
	}
	return operation(session, now)
}

func webScreenIDs(r *http.Request) (uuid.UUID, uuid.UUID, error) {
	device, err := uuid.Parse(r.PathValue("id"))
	if err != nil {
		return uuid.Nil, uuid.Nil, invalid("ID perangkat tidak valid")
	}
	if r.PathValue("session") == "" {
		return device, uuid.Nil, nil
	}
	id, err := uuid.Parse(r.PathValue("session"))
	if err != nil {
		return uuid.Nil, uuid.Nil, invalid("ID sesi layar tidak valid")
	}
	return device, id, nil
}

func (relay *screenRelay) webDevice(r *http.Request, device uuid.UUID) (bool, error) {
	var online bool
	err := relay.server.db.QueryRow(r.Context(), `SELECT COALESCE(last_seen>=now()-make_interval(secs=>$2::int),false)
		FROM devices WHERE id=$1 AND revoked_at IS NULL AND NOT recovery_pending`, device, relay.server.cfg.onlineSeconds).Scan(&online)
	if errors.Is(err, pgx.ErrNoRows) {
		return false, missing("Perangkat tidak ditemukan")
	}
	return online, err
}

func (relay *screenRelay) request(w http.ResponseWriter, r *http.Request, actor user) error {
	var options struct {
		Quality        int    `json:"quality"`
		Codec          string `json:"codec"`
		FPS            int    `json:"fps"`
		AndroidConsent bool   `json:"androidConsent"`
		AndroidControl bool   `json:"androidControl"`
	}
	if r.ContentLength != 0 {
		if err := readJSON(w, r, &options); err != nil {
			return err
		}
	}
	if options.AndroidControl && !options.AndroidConsent {
		return invalid("Kendali sentuh memerlukan sesi Android")
	}
	if options.Quality == 0 {
		options.Quality = 720
	}
	if options.Quality != 420 && options.Quality != 720 && options.Quality != 1080 {
		return invalid("Kualitas layar harus 420, 720, atau 1080")
	}
	if options.Codec == "" {
		options.Codec = "jpeg"
	}
	if options.Codec != "jpeg" && options.Codec != "h264" {
		return invalid("Codec layar tidak valid")
	}
	if options.FPS == 0 {
		options.FPS = 30
	}
	if options.FPS != 30 && options.FPS != 60 {
		return invalid("FPS harus 30 atau 60")
	}
	device, _, err := webScreenIDs(r)
	if err != nil {
		return err
	}
	relay.mu.Lock()
	defer relay.mu.Unlock()
	online, err := relay.webDevice(r, device)
	if err != nil {
		return err
	}
	if !online {
		return conflict("Perangkat sedang offline")
	}
	now := relay.now()
	relay.removeExpired(now)
	if previous := relay.sessions[device]; previous != nil {
		if previous.Owner != actor.ID {
			return conflict("Operator lain sedang memakai sesi layar perangkat ini")
		}
		if previous.AndroidConsent != options.AndroidConsent || previous.AndroidControl != options.AndroidControl {
			return conflict("Hentikan sesi sebelumnya sebelum mengganti mode video")
		}
		writeJSON(w, 200, M{"id": previous.ID, "quality": previous.Quality, "codec": previous.Codec, "fps": previous.TargetFPS})
		return nil
	}
	if len(relay.sessions) >= screenMaxSessions {
		return &httpError{503, "screen_capacity", "Kapasitas sesi layar sedang penuh"}
	}
	session := &screenSession{ID: uuid.New(), Owner: actor.ID, Operator: actor.Username, AndroidConsent: options.AndroidConsent, AndroidControl: options.AndroidControl, Quality: options.Quality, Codec: options.Codec, TargetFPS: options.FPS, RequestUntil: now.Add(screenRequestTTL), ViewerUntil: now.Add(screenViewerTTL)}
	if err := recordAudit(r.Context(), relay.server.db, actor.ID, "SCREEN_REQUESTED", "device", device.String(), M{"screenId": session.ID, "quality": session.Quality}); err != nil {
		return err
	}
	relay.sessions[device] = session
	time.AfterFunc(screenRequestTTL, relay.sweep)
	writeJSON(w, 201, M{"id": session.ID, "quality": session.Quality, "codec": session.Codec, "fps": session.TargetFPS})
	return nil
}

func (relay *screenRelay) webAccess(r *http.Request, actor user, operation func(uuid.UUID, *screenSession, time.Time) error) error {
	device, id, err := webScreenIDs(r)
	if err != nil {
		return err
	}
	if _, err := relay.webDevice(r, device); err != nil {
		return err
	}
	return relay.withSession(device, id, func(session *screenSession, now time.Time) error {
		if session.Owner != actor.ID {
			return missing("Sesi layar tidak ditemukan")
		}
		return operation(device, session, now)
	})
}

func (relay *screenRelay) status(w http.ResponseWriter, r *http.Request, actor user) error {
	var result M
	err := relay.webAccess(r, actor, func(device uuid.UUID, session *screenSession, now time.Time) error {
		expires := session.renewViewer(now)
		state := "PENDING"
		if session.Active {
			state = "ACTIVE"
		}
		result = M{"state": state, "expiresAt": expires.UTC(), "sequence": 0, "quality": session.Quality, "codec": session.Codec, "fps": session.TargetFPS}
		if session.AndroidConsent {
			result["androidConsent"] = true
			result["androidControl"] = session.AndroidControl
		}
		if session.PathInput {
			result["pathInput"] = true
		}
		if session.Frame != nil || session.Codec == "h264" {
			result["sequence"] = session.Seq
		}
		return nil
	})
	if err == nil {
		writeJSON(w, 200, result)
	}
	return err
}

func (relay *screenRelay) download(w http.ResponseWriter, r *http.Request, actor user) error {
	var frame []byte
	err := relay.webAccess(r, actor, func(device uuid.UUID, session *screenSession, now time.Time) error {
		frame = session.Frame
		return nil
	})
	if err != nil {
		return err
	}
	if frame == nil {
		w.WriteHeader(204)
		return nil
	}
	w.Header().Set("Content-Type", "image/jpeg")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	_, _ = w.Write(frame)
	return nil
}

// Bound each write without imposing a deadline on the entire stream.
func flushScreen(w http.ResponseWriter, write func() error) error {
	controller := http.NewResponseController(w)
	if err := controller.SetWriteDeadline(time.Now().Add(screenStreamWrite)); err != nil {
		return err
	}
	if err := write(); err != nil {
		return err
	}
	if err := controller.Flush(); err != nil {
		return err
	}
	return controller.SetWriteDeadline(time.Time{})
}

// One authenticated multipart response carries successive JPEG frames without browser polling.
func (relay *screenRelay) stream(w http.ResponseWriter, r *http.Request, actor user) error {
	device, id, err := webScreenIDs(r)
	if err != nil {
		return err
	}
	if err := relay.webAccess(r, actor, func(_ uuid.UUID, _ *screenSession, _ time.Time) error { return nil }); err != nil {
		return err
	}
	w.Header().Set("Content-Type", "multipart/x-mixed-replace; boundary=vendguardframe")
	w.Header().Set("Cache-Control", "no-store, no-transform")
	w.Header().Set("X-Accel-Buffering", "no")
	if err := flushScreen(w, func() error { w.WriteHeader(http.StatusOK); return nil }); err != nil {
		return nil
	}
	ticker := time.NewTicker(80 * time.Millisecond)
	defer ticker.Stop()
	lastSeq := 0
	for {
		select {
		case <-r.Context().Done():
			return nil
		case <-ticker.C:
			var frame []byte
			var seq int
			err := relay.withSession(device, id, func(session *screenSession, now time.Time) error {
				if session.Owner != actor.ID {
					return missing("Sesi layar tidak ditemukan")
				}
				if session.Active && session.Frame != nil && session.Seq != lastSeq {
					frame, seq = session.Frame, session.Seq
				}
				return nil
			})
			if err != nil {
				return nil
			}
			if frame == nil {
				continue
			}
			if err := flushScreen(w, func() error {
				if _, err := fmt.Fprintf(w, "--vendguardframe\r\nContent-Type: image/jpeg\r\nContent-Length: %d\r\n\r\n", len(frame)); err != nil {
					return err
				}
				if _, err := w.Write(frame); err != nil {
					return err
				}
				_, err := w.Write([]byte("\r\n"))
				return err
			}); err != nil {
				return nil
			}
			lastSeq = seq
		}
	}
}

// H.264 packets use a 4-byte big-endian length, one key-frame flag, then Annex-B bytes.
// A bounded channel discards lagged pictures until the next IDR instead of growing latency.
func (relay *screenRelay) videoStream(w http.ResponseWriter, r *http.Request, actor user) error {
	device, id, err := webScreenIDs(r)
	if err != nil {
		return err
	}
	packets := make(chan []byte, 16)
	err = relay.webAccess(r, actor, func(_ uuid.UUID, session *screenSession, now time.Time) error {
		if session.Codec != "h264" || session.VideoPackets != nil {
			return conflict("Aliran video tidak tersedia")
		}
		session.VideoPackets = packets
		session.DropUntilKey = true
		if session.LatestVideoKey != nil {
			packets <- session.LatestVideoKey
		}
		return nil
	})
	if err != nil {
		return err
	}
	defer relay.withSession(device, id, func(session *screenSession, _ time.Time) error {
		if session.VideoPackets == packets {
			session.VideoPackets = nil
		}
		return nil
	})
	w.Header().Set("Content-Type", "application/octet-stream")
	w.Header().Set("Cache-Control", "no-store, no-transform")
	w.Header().Set("X-Accel-Buffering", "no")
	if err := flushScreen(w, func() error { w.WriteHeader(http.StatusOK); return nil }); err != nil {
		return nil
	}
	ticker := time.NewTicker(2 * time.Second)
	defer ticker.Stop()
	lastWrite := time.Now()
	writePacket := func(packet []byte) error {
		lastWrite = time.Now()
		return flushScreen(w, func() error { _, err := w.Write(packet); return err })
	}
	for {
		select {
		case <-r.Context().Done():
			return nil
		case packet := <-packets:
			if err := relay.withSession(device, id, func(*screenSession, time.Time) error { return nil }); err != nil {
				return nil
			}
			if err := writePacket(packet); err != nil {
				return nil
			}
		case <-ticker.C:
			if err := relay.withSession(device, id, func(session *screenSession, now time.Time) error {
				if session.Owner != actor.ID {
					return screenEnded
				}
				return nil
			}); err != nil {
				return nil
			}
			if r.URL.Query().Get("keepalive") == "1" && time.Since(lastWrite) >= 5*time.Second {
				if err := writePacket(make([]byte, 5)); err != nil {
					return nil
				}
			}
		}
	}
}

func (relay *screenRelay) sendInput(w http.ResponseWriter, r *http.Request, actor user) error {
	var input screenInput
	if err := readJSON(w, r, &input); err != nil {
		return err
	}
	valid := func(x, y float64) bool { return x >= 0 && x <= 1 && y >= 0 && y <= 1 }
	keys := map[string]bool{"HOME": true, "BACK": true, "APP_SWITCH": true,
		"VOLUME_UP": true, "VOLUME_DOWN": true, "LOCK": true}
	touchActions := map[string]bool{"down": true, "move": true, "up": true, "cancel": true}
	keyCodes := map[string]bool{
		"KEYCODE_ENTER": true, "KEYCODE_DEL": true, "KEYCODE_FORWARD_DEL": true,
		"KEYCODE_TAB": true, "KEYCODE_ESCAPE": true, "KEYCODE_SPACE": true,
		"KEYCODE_DPAD_UP": true, "KEYCODE_DPAD_DOWN": true, "KEYCODE_DPAD_LEFT": true,
		"KEYCODE_DPAD_RIGHT": true, "KEYCODE_MOVE_HOME": true, "KEYCODE_MOVE_END": true,
		"KEYCODE_PAGE_UP": true, "KEYCODE_PAGE_DOWN": true, "KEYCODE_BACK": true,
		"KEYCODE_HOME": true, "KEYCODE_APP_SWITCH": true, "KEYCODE_WAKEUP": true,
	}
	noExtras := input.Action == "" && input.Text == "" && input.KeyCode == ""
	validGesture := (input.Kind == "tap" || input.Kind == "swipe") && input.Key == "" && noExtras &&
		valid(input.X, input.Y) && valid(input.EndX, input.EndY) && input.DurationMs >= 0 && input.DurationMs <= 1500
	validKey := input.Kind == "key" && keys[input.Key] && noExtras && input.X == 0 && input.Y == 0 &&
		input.EndX == 0 && input.EndY == 0 && input.DurationMs == 0
	validTouch := input.Kind == "touch" && touchActions[input.Action] && input.Key == "" &&
		input.Text == "" && input.KeyCode == "" && len(input.Points) == 0 &&
		valid(input.X, input.Y) && input.EndX == 0 && input.EndY == 0 && input.DurationMs == 0
	validKeyCode := input.Kind == "keycode" && keyCodes[input.KeyCode] && input.Key == "" &&
		input.Action == "" && input.Text == "" && len(input.Points) == 0 &&
		input.X == 0 && input.Y == 0 && input.EndX == 0 && input.EndY == 0 && input.DurationMs == 0
	validText := input.Kind == "text" && input.Text != "" && utf8.ValidString(input.Text) &&
		utf8.RuneCountInString(input.Text) <= 256 &&
		!stringsContainsDisallowedControl(input.Text) && input.Key == "" &&
		input.Action == "" && input.KeyCode == "" && len(input.Points) == 0 &&
		input.X == 0 && input.Y == 0 && input.EndX == 0 && input.EndY == 0 && input.DurationMs == 0
	if len(input.Points) > 32 || (len(input.Points) > 0 && input.Kind != "swipe") {
		return invalid("Lintasan tidak valid")
	}
	for _, point := range input.Points {
		if !valid(point.X, point.Y) {
			return invalid("Titik di luar layar")
		}
	}
	if !validGesture && !validKey && !validTouch && !validKeyCode && !validText {
		return invalid("Koordinat atau gestur tidak valid")
	}
	err := relay.webAccess(r, actor, func(device uuid.UUID, session *screenSession, now time.Time) error {
		if session.AndroidConsent && (!session.AndroidControl || !validGesture) {
			return conflict("Sesi Android ini hanya menerima gestur jika kendali sentuh diaktifkan")
		}
		if !session.Active || session.Seq == 0 {
			return conflict("Layar belum aktif")
		}
		if len(input.Points) > 0 && !session.PathInput {
			return conflict("Versi Android belum mendukung lintasan")
		}
		if len(session.Inputs) >= 64 {
			return conflict("Antrean input penuh")
		}
		input.QueuedAt = now
		details := M{"screenId": session.ID, "kind": input.Kind}
		switch input.Kind {
		case "key":
			details["key"] = input.Key
		case "keycode":
			details["keyCode"] = input.KeyCode
		case "touch":
			details["action"] = input.Action
		case "text":
			// Never log typed characters in audit logs.
			details["textLength"] = utf8.RuneCountInString(input.Text)
		}
		if err := recordAudit(r.Context(), relay.server.db, actor.ID, "SCREEN_INPUT", "device", device.String(), details); err != nil {
			return err
		}
		session.Inputs = append(session.Inputs, input)
		session.notifyInputWaiters()
		return nil
	})
	if err == nil {
		w.WriteHeader(http.StatusAccepted)
	}
	return err
}

func (relay *screenRelay) nextInput(w http.ResponseWriter, r *http.Request) error {
	watch := r.URL.Query().Get("watch") == "1"
	wait := !watch && r.URL.Query().Get("wait") == "1"
	var timeout <-chan time.Time
	if wait {
		timer := time.NewTimer(screenInputWait)
		defer timer.Stop()
		timeout = timer.C
	}
	for {
		var input *screenInput
		var ready <-chan struct{}
		err := relay.deviceAccess(r, func(_ uuid.UUID, session *screenSession, now time.Time) error {
			if !session.Active {
				return screenEnded
			}
			if watch || session.InputStream {
				return nil
			}
			input = session.takeInput(now)
			if input == nil && wait {
				ready = session.waitForInput()
			}
			return nil
		})
		if err != nil {
			return err
		}
		if input != nil {
			writeJSON(w, http.StatusOK, input)
			return nil
		}
		if ready == nil {
			w.WriteHeader(http.StatusNoContent)
			return nil
		}
		select {
		case <-r.Context().Done():
			return nil
		case <-timeout:
			w.WriteHeader(http.StatusNoContent)
			return nil
		case <-ready:
		}
	}
}

func (relay *screenRelay) streamInput(w http.ResponseWriter, r *http.Request) error {
	var device, id uuid.UUID
	var done <-chan struct{}
	err := relay.deviceAccess(r, func(deviceID uuid.UUID, session *screenSession, _ time.Time) error {
		if !session.Active {
			return screenEnded
		}
		if session.InputStream {
			return conflict("Aliran input sudah terbuka")
		}
		if session.Done == nil {
			session.Done = make(chan struct{})
		}
		device, id, done = deviceID, session.ID, session.Done
		session.InputStream = true
		return nil
	})
	if err != nil {
		return err
	}
	defer relay.withSession(device, id, func(session *screenSession, _ time.Time) error {
		session.InputStream = false
		return nil
	})

	w.Header().Set("Content-Type", "text/event-stream; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store, no-transform")
	w.Header().Set("X-Accel-Buffering", "no")
	writeEvent := func(event string) error {
		return flushScreen(w, func() error { _, err := io.WriteString(w, event); return err })
	}
	if err := writeEvent(": connected\n\n"); err != nil {
		return nil
	}
	ticker := time.NewTicker(4 * time.Second)
	defer ticker.Stop()
	for {
		var input *screenInput
		var ready <-chan struct{}
		if err := relay.withSession(device, id, func(session *screenSession, now time.Time) error {
			input = session.takeInput(now)
			if input == nil {
				ready = session.waitForInput()
			}
			return nil
		}); err != nil {
			return nil
		}
		if input != nil {
			payload, err := json.Marshal(input)
			if err != nil || writeEvent("data: "+string(payload)+"\n\n") != nil {
				return nil
			}
			// A gesture already dispatched to AccessibilityService must finish before the next one.
			// Privileged Tier 1 clients (pace=none) and real-time touch/text/keycode deliver immediately.
			pace := r.URL.Query().Get("pace")
			pause := 150 * time.Millisecond
			if pace == "none" || input.Kind == "touch" || input.Kind == "text" || input.Kind == "keycode" {
				pause = 0
			} else if pace == "gesture" {
				pause = 65 * time.Millisecond
			}
			if pace != "none" && input.Kind == "swipe" {
				pause = max(pause, time.Duration(input.DurationMs)*time.Millisecond)
			}
			if pause <= 0 {
				continue
			}
			timer := time.NewTimer(pause)
			select {
			case <-r.Context().Done():
				timer.Stop()
				return nil
			case <-done:
				timer.Stop()
				return nil
			case <-timer.C:
			}
			continue
		}
		select {
		case <-r.Context().Done():
			return nil
		case <-done:
			return nil
		case <-ready:
		case <-ticker.C:
			if err := writeEvent(": keepalive\n\n"); err != nil {
				return nil
			}
		}
	}
}

func (relay *screenRelay) stopWeb(w http.ResponseWriter, r *http.Request, actor user) error {
	err := relay.webAccess(r, actor, func(device uuid.UUID, session *screenSession, now time.Time) error {
		relay.removeSession(device)
		return recordAudit(r.Context(), relay.server.db, actor.ID, "SCREEN_STOPPED", "device", device.String(), M{"screenId": session.ID})
	})
	if err == nil || errors.Is(err, screenEnded) {
		w.WriteHeader(204)
		return nil
	}
	return err
}

func (relay *screenRelay) device(r *http.Request) (uuid.UUID, error) {
	device, err := uuid.Parse(r.Header.Get("X-Device-Id"))
	token := bearer(r)
	if err != nil || token == "" {
		return uuid.Nil, denied()
	}
	var expected string
	err = relay.server.db.QueryRow(r.Context(), "SELECT device_token_hash FROM devices WHERE id=$1 AND revoked_at IS NULL AND NOT recovery_pending", device).Scan(&expected)
	if errors.Is(err, pgx.ErrNoRows) {
		return uuid.Nil, denied()
	}
	if err != nil {
		return uuid.Nil, err
	}
	if subtle.ConstantTimeCompare([]byte(expected), []byte(hashSecret(token))) != 1 {
		return uuid.Nil, denied()
	}
	return device, nil
}

func (relay *screenRelay) pending(w http.ResponseWriter, r *http.Request) error {
	device, err := relay.device(r)
	if err != nil {
		return err
	}
	var response M
	relay.mu.Lock()
	now := relay.now()
	relay.removeExpired(now)
	if session := relay.sessions[device]; session != nil && !session.Active && now.Before(session.ViewerUntil) && (!session.AndroidConsent || r.URL.Query().Get("androidConsent") == "1") {
		response = M{"id": session.ID, "operator": session.Operator}
		if session.AndroidConsent {
			response["androidConsent"] = true
			if session.AndroidControl {
				response["androidControl"] = true
			}
		}
		if r.URL.Query().Get("quality") == "1" {
			response["quality"] = session.Quality
		}
		if r.URL.Query().Get("video") == "1" {
			response["codec"] = session.Codec
			response["fps"] = session.TargetFPS
		}
		if r.URL.Query().Get("keepalive") == "1" {
			response["keepalive"] = true
		}
	}
	relay.mu.Unlock()
	if response == nil {
		w.WriteHeader(204)
		return nil
	}
	writeJSON(w, 200, response)
	return nil
}

func (relay *screenRelay) deviceAccess(r *http.Request, operation func(uuid.UUID, *screenSession, time.Time) error) error {
	id, err := uuid.Parse(r.PathValue("session"))
	if err != nil {
		return invalid("ID sesi layar tidak valid")
	}
	device, err := relay.device(r)
	if err != nil {
		return err
	}
	return relay.withSession(device, id, func(session *screenSession, now time.Time) error {
		return operation(device, session, now)
	})
}

func (relay *screenRelay) start(w http.ResponseWriter, r *http.Request) error {
	var options struct {
		Codec string `json:"codec"`
	}
	if err := readJSON(w, r, &options); err != nil {
		return err
	}
	if options.Codec == "" {
		options.Codec = "jpeg"
	}
	if options.Codec != "jpeg" && options.Codec != "h264" {
		return invalid("Codec layar tidak valid")
	}
	err := relay.deviceAccess(r, func(device uuid.UUID, session *screenSession, now time.Time) error {
		if session.Active {
			return conflict("Sesi layar sudah berjalan")
		}
		if !now.Before(session.ViewerUntil) {
			return screenEnded
		}
		if session.AndroidConsent && r.URL.Query().Get("source") != "mediaProjection" {
			return conflict("Sesi memerlukan persetujuan Android")
		}
		if session.AndroidControl && r.URL.Query().Get("touchReady") != "1" {
			return conflict("Layanan kendali sentuh belum tersambung")
		}
		if options.Codec == "h264" && session.Codec != "h264" {
			return conflict("Sesi tidak meminta H.264")
		}
		if err := recordAudit(r.Context(), relay.server.db, "", "SCREEN_STARTED", "device", device.String(), M{"screenId": session.ID}); err != nil {
			return err
		}
		session.PathInput = r.URL.Query().Get("path") == "1"
		session.Active = true
		session.Codec = options.Codec
		relay.expireFrame(device, session.ID)
		return nil
	})
	if err == nil {
		w.WriteHeader(204)
	}
	return err
}

func (relay *screenRelay) uploadVideo(w http.ResponseWriter, r *http.Request) error {
	if err := relay.deviceAccess(r, func(_ uuid.UUID, session *screenSession, _ time.Time) error {
		if !session.Active || session.Codec != "h264" {
			return conflict("Sesi H.264 tidak aktif")
		}
		return nil
	}); err != nil {
		return err
	}
	if r.Header.Get("Content-Type") != "application/octet-stream" {
		return invalid("Format video tidak valid")
	}
	device, _ := uuid.Parse(r.Header.Get("X-Device-Id"))
	id, _ := uuid.Parse(r.PathValue("session"))
	controller := http.NewResponseController(w)
	if err := controller.SetWriteDeadline(time.Time{}); err != nil && !errors.Is(err, http.ErrNotSupported) {
		return err
	}
	idle := screenVideoIdle
	if r.URL.Query().Get("keepalive") != "1" {
		// Older APKs don't send idle packets and still limit their own capture duration.
		idle = 12 * time.Minute
	}
	var header [5]byte
	for {
		if err := controller.SetReadDeadline(time.Now().Add(idle)); err != nil && !errors.Is(err, http.ErrNotSupported) {
			return err
		}
		_, err := io.ReadFull(r.Body, header[:])
		if errors.Is(err, io.EOF) {
			w.WriteHeader(http.StatusNoContent)
			return nil
		}
		if err != nil {
			return invalid("Paket video terpotong")
		}
		size := binary.BigEndian.Uint32(header[:4])
		if size > screenVideoMaxPacket || header[4] > 1 || (size == 0 && header[4] != 0) {
			return invalid("Paket video tidak valid")
		}
		packet := make([]byte, 5+size)
		copy(packet[:5], header[:])
		if _, err := io.ReadFull(r.Body, packet[5:]); err != nil {
			return invalid("Paket video terpotong")
		}
		if err := relay.withSession(device, id, func(session *screenSession, now time.Time) error {
			if !session.Active || session.Codec != "h264" {
				return screenEnded
			}
			if size == 0 {
				return nil
			}
			session.Seq++
			session.FrameAt = now
			key := header[4] == 1
			if key {
				session.LatestVideoKey = packet
			}
			ch := session.VideoPackets
			if ch == nil {
				return nil
			}
			if session.DropUntilKey && !key {
				return nil
			}
			if key && session.DropUntilKey {
				session.DropUntilKey = false
			}
			select {
			case ch <- packet:
			default:
				drainVideoPackets(ch)
				session.DropUntilKey = true
				if key {
					ch <- packet
					session.DropUntilKey = false
				}
			}
			return nil
		}); err != nil {
			return err
		}
	}
}

func drainVideoPackets(ch chan []byte) {
	for {
		select {
		case <-ch:
		default:
			return
		}
	}
}

func (relay *screenRelay) upload(w http.ResponseWriter, r *http.Request) error {
	err := relay.deviceAccess(r, func(device uuid.UUID, session *screenSession, now time.Time) error {
		if !session.Active {
			return conflict("Sesi layar belum disetujui di perangkat")
		}
		return nil
	})
	if err != nil {
		return err
	}
	media, _, err := mime.ParseMediaType(r.Header.Get("Content-Type"))
	if err != nil || media != "image/jpeg" {
		return invalid("Format gambar harus JPEG")
	}
	frame, err := io.ReadAll(http.MaxBytesReader(w, r.Body, screenMaxBytes))
	if err != nil {
		return invalid("Ukuran gambar melebihi batas atau tidak valid")
	}
	cfg, err := jpeg.DecodeConfig(bytes.NewReader(frame))
	if err != nil || cfg.Width < 1 || cfg.Height < 1 || cfg.Width > 1920 || cfg.Height > 1920 {
		return invalid("Dimensi atau format gambar tidak valid")
	}
	device, idErr := uuid.Parse(r.Header.Get("X-Device-Id"))
	if idErr != nil {
		return denied()
	}
	id, idErr := uuid.Parse(r.PathValue("session"))
	if idErr != nil {
		return invalid("ID sesi layar tidak valid")
	}
	err = relay.withSession(device, id, func(session *screenSession, now time.Time) error {
		if !session.Active {
			return screenEnded
		}
		interval := 60 * time.Millisecond
		if session.Quality == 720 {
			interval = 80 * time.Millisecond
		} else if session.Quality == 1080 {
			interval = 100 * time.Millisecond
		}
		if now.Sub(session.FrameAt) < interval {
			return nil
		}
		session.Frame = frame
		session.FrameAt = now
		session.Seq++
		return nil
	})
	if err == nil {
		w.WriteHeader(204)
	}
	return err
}

func (relay *screenRelay) expireFrame(device, id uuid.UUID) {
	time.AfterFunc(screenFrameTTL, func() {
		relay.mu.Lock()
		defer relay.mu.Unlock()
		relay.removeExpired(relay.now())
		if session := relay.sessions[device]; session != nil && session.ID == id {
			relay.expireFrame(device, id)
		}
	})
}

func (relay *screenRelay) stopDevice(w http.ResponseWriter, r *http.Request) error {
	err := relay.deviceAccess(r, func(device uuid.UUID, session *screenSession, now time.Time) error {
		relay.removeSession(device)
		return recordAudit(r.Context(), relay.server.db, "", "SCREEN_STOPPED", "device", device.String(), M{"screenId": session.ID})
	})
	if err == nil || errors.Is(err, screenEnded) {
		w.WriteHeader(204)
		return nil
	}
	return err
}

func stringsContainsDisallowedControl(s string) bool {
	for _, r := range s {
		if unicode.IsControl(r) && r != '\n' && r != '\t' {
			return true
		}
	}
	return false
}
