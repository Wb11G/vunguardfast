package main

import (
	"net/http"
	"os"
	"time"

	"github.com/google/uuid"
)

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
	m.HandleFunc("POST /api/v1/device/heartbeat", endpoint(s.heartbeatWithDeletion))
	m.HandleFunc("POST /api/v1/device/diagnostics/storage", endpoint(s.storageDiagnostic))
	m.HandleFunc("POST /api/v1/device/diagnostics/checkup", endpoint(s.hardwareCheckup))
	m.HandleFunc("POST /api/v1/device/vending/telemetry", endpoint(s.vendingTelemetry))
	m.HandleFunc("POST /api/v1/device/vending/commands/poll", endpoint(s.pollVendingCommand))
	m.HandleFunc("POST /api/v1/device/vending/commands/{id}/result", endpoint(s.vendingCommandResult))
	m.HandleFunc("POST /api/v1/device/presence", endpoint(s.devicePresence))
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
	admin("GET /api/v1/devices/presence", 1, s.presenceEvents)
	admin("GET /api/v1/devices/{id}", 1, s.deviceDetail)
	admin("DELETE /api/v1/devices/{id}", 3, s.deleteOfflineDevice)
	admin("POST /api/v1/devices/{id}/type", 3, s.changeDeviceType)
	admin("POST /api/v1/devices/{id}/location", 3, s.assignLocation)
	admin("POST /api/v1/devices/{id}/recovery-code", 3, func(w http.ResponseWriter, r *http.Request, actor user) error {
		return s.createRecoveryCode(w, r, actor, screen.endDeviceSession)
	})
	admin("POST /api/v1/devices/{id}/actions", 2, s.createAction)
	admin("POST /api/v1/devices/{id}/vending/commands", 2, s.createVendingCommand)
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
