package main

import (
	"context"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"net/http"
	"slices"
	"strings"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
)

func validAction(name string) bool {
	return name == "OPEN_MAINTENANCE" || name == "REFRESH_STATUS" || name == "DEVICE_OWNER_REBOOT" ||
		slices.Contains(kioskNavigationActions, name)
}

// The Android installation opts into these app-only actions during local setup.
var kioskNavigationActions = []string{"KIOSK_HOME", "KIOSK_BACK", "KIOSK_DIAGNOSTICS"}

const actionPollHeader = "X-VendGuard-Action-Poll"

type metadata struct {
	SDKVersion     string   `json:"sdkVersion"`
	AndroidVersion string   `json:"androidVersion"`
	Model          string   `json:"model"`
	AllowedActions []string `json:"allowedActions"`
}

func (m metadata) valid() bool {
	if !validText(m.SDKVersion, 32) || !validText(m.AndroidVersion, 32) || !validText(m.Model, 120) || len(m.AllowedActions) > 3+len(kioskNavigationActions) {
		return false
	}
	for _, name := range m.AllowedActions {
		if !validAction(name) {
			return false
		}
	}
	return true
}

type telemetry struct {
	MemoryFreeBytes     int64
	MemoryTotalBytes    int64
	StorageFreeBytes    int64
	StorageTotalBytes   int64
	BatteryLevelPercent *int
	BatteryTemperatureC *float64
	Charging            *bool
}

func (t telemetry) valid() bool {
	return t.MemoryTotalBytes > 0 && t.MemoryFreeBytes >= 0 && t.MemoryFreeBytes <= t.MemoryTotalBytes &&
		t.StorageTotalBytes > 0 && t.StorageFreeBytes >= 0 && t.StorageFreeBytes <= t.StorageTotalBytes &&
		(t.BatteryLevelPercent == nil || (*t.BatteryLevelPercent >= 0 && *t.BatteryLevelPercent <= 100)) &&
		(t.BatteryTemperatureC == nil || (*t.BatteryTemperatureC >= -100 && *t.BatteryTemperatureC <= 200))
}

func (s *server) enroll(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		metadata
		EnrollmentCode string
		Profile        struct {
			Name           string
			InstallationID string `json:"installationId"`
		}
	}
	if err := readJSON(w, r, &in); err != nil {
		return err
	}
	installation, err := uuid.Parse(in.Profile.InstallationID)
	name := strings.TrimSpace(in.Profile.Name)
	code := strings.TrimSpace(in.EnrollmentCode)
	if err != nil || !validText(name, 64) || !in.metadata.valid() || len(in.AllowedActions) == 0 {
		return invalid("Profil atau allowlist perangkat tidak valid")
	}
	if !strings.HasPrefix(code, "VG-") || len(code) > 128 {
		return denied()
	}
	id, token := uuid.NewString(), randomSecret(32)
	codeHash := hashSecret(code)
	ctx := r.Context()
	var location string
	err = transaction(ctx, s.db, func(tx pgx.Tx) error {
		var uses, max int
		err := tx.QueryRow(ctx, `SELECT location_id::text,used_count,max_uses FROM enrollment_codes
			WHERE code_hash=$1 AND revoked_at IS NULL AND expires_at>now() FOR UPDATE`, codeHash).Scan(&location, &uses, &max)
		if errors.Is(err, pgx.ErrNoRows) || (err == nil && uses >= max) {
			return denied()
		}
		if err != nil {
			return err
		}
		result, err := tx.Exec(ctx, `INSERT INTO devices(id,installation_id,location_id,name,device_token_hash,
			sdk_version,android_version,model,allowed_actions) VALUES($1,$2,$3,$4,$5,$6,$7,$8,$9)
			ON CONFLICT(installation_id) DO NOTHING`, id, installation, location, name, hashSecret(token),
			in.SDKVersion, in.AndroidVersion, in.Model, in.AllowedActions)
		if err != nil {
			return err
		}
		if result.RowsAffected() != 1 {
			return conflict("Instalasi ini sudah terdaftar")
		}
		if _, err = tx.Exec(ctx, "UPDATE enrollment_codes SET used_count=used_count+1 WHERE code_hash=$1", codeHash); err != nil {
			return err
		}
		return recordAudit(ctx, tx, "", "DEVICE_ENROLLED", "device", id, nil)
	})
	if err == nil {
		writeJSON(w, 201, M{"deviceId": id, "deviceToken": token, "locationId": location})
	}
	return err
}

func deviceAuth(ctx context.Context, tx pgx.Tx, r *http.Request) (uuid.UUID, error) {
	id, err := uuid.Parse(r.Header.Get("X-Device-Id"))
	token := bearer(r)
	if err != nil || token == "" {
		return uuid.Nil, denied()
	}
	var expected string
	err = tx.QueryRow(ctx, "SELECT device_token_hash FROM devices WHERE id=$1 AND revoked_at IS NULL FOR UPDATE", id).Scan(&expected)
	if errors.Is(err, pgx.ErrNoRows) {
		return uuid.Nil, denied()
	}
	if err != nil {
		return uuid.Nil, err
	}
	if subtle.ConstantTimeCompare([]byte(expected), []byte(hashSecret(token))) != 1 {
		return uuid.Nil, denied()
	}
	return id, nil
}

func expireActions(ctx context.Context, tx pgx.Tx, id uuid.UUID) error {
	_, err := tx.Exec(ctx, `UPDATE device_actions SET status='EXPIRED',completed_at=now(),
		result_message='Batas waktu terlewati' WHERE device_id=$1 AND status IN ('PENDING','DELIVERED')
		AND expires_at<=now()`, id)
	return err
}

// Call after locking the device for authentication so heartbeat and poll cannot deliver the same action.
func claimAction(ctx context.Context, tx pgx.Tx, id uuid.UUID) (M, error) {
	var actionID, kind string
	var expires time.Time
	err := tx.QueryRow(ctx, `UPDATE device_actions SET status='DELIVERED',delivered_at=now()
		WHERE id=(SELECT id FROM device_actions WHERE device_id=$1 AND status='PENDING' AND expires_at>now()
		ORDER BY requested_at LIMIT 1) RETURNING id::text,action_type,expires_at`, id).Scan(&actionID, &kind, &expires)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	return M{"id": actionID, "type": kind, "expiresAt": expires.UTC()}, nil
}

func (s *server) pollAction(w http.ResponseWriter, r *http.Request) error {
	ctx := r.Context()
	var action M
	err := transaction(ctx, s.db, func(tx pgx.Tx) error {
		id, err := deviceAuth(ctx, tx, r)
		if err != nil {
			return err
		}
		var enabled bool
		err = tx.QueryRow(ctx, `SELECT $2::text[] <@ allowed_actions FROM devices WHERE id=$1`, id, kioskNavigationActions).Scan(&enabled)
		if err != nil || !enabled {
			return err
		}
		action, err = claimAction(ctx, tx, id)
		return err
	})
	if err != nil {
		return err
	}
	if action == nil {
		w.WriteHeader(http.StatusNoContent)
	} else {
		writeJSON(w, http.StatusOK, action)
	}
	return nil
}

func (s *server) heartbeat(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		metadata
		Telemetry telemetry
	}
	if err := readJSON(w, r, &in); err != nil {
		return err
	}
	if !in.metadata.valid() || !in.Telemetry.valid() {
		return invalid("Heartbeat atau telemetri tidak valid")
	}
	enabledNavigation := make([]string, 0, len(kioskNavigationActions))
	for _, name := range kioskNavigationActions {
		if slices.Contains(in.AllowedActions, name) {
			enabledNavigation = append(enabledNavigation, name)
		}
	}
	t := in.Telemetry
	ctx := r.Context()
	out := M{"serverTime": time.Now().UTC(), "nextHeartbeatSeconds": 30}
	err := transaction(ctx, s.db, func(tx pgx.Tx) error {
		id, err := deviceAuth(ctx, tx, r)
		if err != nil {
			return err
		}
		if _, err = tx.Exec(ctx, `UPDATE devices SET last_seen=now(),sdk_version=$2,android_version=$3,model=$4,
			allowed_actions=ARRAY(SELECT action FROM unnest(allowed_actions) AS a(action) WHERE action <> ALL($5::text[])) || $6::text[]
			WHERE id=$1`, id, in.SDKVersion, in.AndroidVersion, in.Model, kioskNavigationActions, enabledNavigation); err != nil {
			return err
		}
		if _, err = tx.Exec(ctx, `INSERT INTO telemetry(device_id,memory_free_bytes,memory_total_bytes,
			storage_free_bytes,storage_total_bytes,battery_level_percent,battery_temperature_c,charging)
			VALUES($1,$2,$3,$4,$5,$6,$7,$8)`, id, t.MemoryFreeBytes, t.MemoryTotalBytes, t.StorageFreeBytes, t.StorageTotalBytes,
			t.BatteryLevelPercent, t.BatteryTemperatureC, t.Charging); err != nil {
			return err
		}
		if err = expireActions(ctx, tx, id); err != nil {
			return err
		}
		// Cancel queued navigation immediately when the kiosk disables it.
		if _, err = tx.Exec(ctx, `UPDATE device_actions SET status='FAILED',completed_at=now(),result_message='Navigasi kiosk dinonaktifkan'
			WHERE device_id=$1 AND status='PENDING' AND action_type=ANY($2::text[]) AND action_type<>ALL($3::text[])`,
			id, kioskNavigationActions, enabledNavigation); err != nil {
			return err
		}
		if r.Header.Get(actionPollHeader) == "1" && len(enabledNavigation) == len(kioskNavigationActions) {
			out["nextActionPollSeconds"] = 2
		}
		action, err := claimAction(ctx, tx, id)
		if err != nil {
			return err
		}
		if action != nil {
			out["action"] = action
		}
		return nil
	})
	if err == nil {
		writeJSON(w, 200, out)
	}
	return err
}

func (s *server) actionResult(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		Success *bool
		Message string
	}
	if err := readJSON(w, r, &in); err != nil {
		return err
	}
	actionID, err := uuid.Parse(r.PathValue("id"))
	msg := strings.TrimSpace(in.Message)
	if err != nil || in.Success == nil || !validText(msg, 500) {
		return invalid("ID atau hasil aksi tidak valid")
	}
	status := "FAILED"
	if *in.Success {
		status = "SUCCEEDED"
	}
	ctx := r.Context()
	err = transaction(ctx, s.db, func(tx pgx.Tx) error {
		id, err := deviceAuth(ctx, tx, r)
		if err != nil {
			return err
		}
		result, err := tx.Exec(ctx, `UPDATE device_actions SET status=$3,result_message=$4,completed_at=now()
			WHERE id=$1 AND device_id=$2 AND status='DELIVERED' AND expires_at>now()`, actionID, id, status, msg)
		if err != nil {
			return err
		}
		if result.RowsAffected() != 1 {
			return conflict("Aksi tidak aktif atau sudah selesai")
		}
		return recordAudit(ctx, tx, "", "DEVICE_ACTION_RESULT", "action", actionID.String(), M{"status": status})
	})
	if err == nil {
		w.WriteHeader(http.StatusNoContent)
	}
	return err
}

func (s *server) createAction(w http.ResponseWriter, r *http.Request, actor user) error {
	var in struct{ Type string }
	if err := readJSON(w, r, &in); err != nil {
		return err
	}
	id, err := uuid.Parse(r.PathValue("id"))
	if err != nil || !validAction(in.Type) {
		return invalid("ID perangkat atau jenis aksi tidak valid")
	}
	actionID := uuid.NewString()
	ctx := r.Context()
	var requested, expires time.Time
	err = transaction(ctx, s.db, func(tx pgx.Tx) error {
		var allowed []string
		var online bool
		err := tx.QueryRow(ctx, `SELECT allowed_actions,COALESCE(last_seen>=now()-make_interval(secs=>$2::int),false)
			FROM devices WHERE id=$1 AND revoked_at IS NULL FOR UPDATE`, id, s.cfg.onlineSeconds).Scan(&allowed, &online)
		if errors.Is(err, pgx.ErrNoRows) {
			return missing("Perangkat tidak ditemukan")
		}
		if err != nil {
			return err
		}
		if !slices.Contains(allowed, in.Type) {
			return conflict("Aksi tidak diizinkan oleh aplikasi host")
		}
		if !online {
			return conflict("Perangkat sedang offline")
		}
		if err = expireActions(ctx, tx, id); err != nil {
			return err
		}
		var active bool
		err = tx.QueryRow(ctx, `SELECT EXISTS(SELECT 1 FROM device_actions WHERE device_id=$1
			AND status IN ('PENDING','DELIVERED'))`, id).Scan(&active)
		if err != nil {
			return err
		}
		if active {
			return conflict("Masih ada aksi aktif untuk perangkat ini")
		}
		err = tx.QueryRow(ctx, `INSERT INTO device_actions(id,device_id,action_type,requested_by,expires_at,status)
			VALUES($1,$2,$3,$4,now()+make_interval(secs=>$5::int),'PENDING') RETURNING requested_at,expires_at`,
			actionID, id, in.Type, actor.ID, s.cfg.actionSeconds).Scan(&requested, &expires)
		if err != nil {
			return err
		}
		return recordAudit(ctx, tx, actor.ID, "DEVICE_ACTION_QUEUED", "device", id.String(), M{"type": in.Type})
	})
	if err == nil {
		writeJSON(w, 202, M{"id": actionID, "type": in.Type, "status": "PENDING", "requestedAt": requested.UTC(), "expiresAt": expires.UTC()})
	}
	return err
}

const deviceSelect = `SELECT jsonb_strip_nulls(jsonb_build_object(
	'id',d.id,'name',d.name,'installationId',d.installation_id,'locationId',l.id,'locationName',l.name,
	'storeId',s.id,'storeName',s.name,'sdkVersion',d.sdk_version,'androidVersion',d.android_version,
	'model',d.model,'allowedActions',d.allowed_actions,'lastSeen',d.last_seen,
	'online',COALESCE(d.last_seen>=now()-make_interval(secs=>$1::int),false),
	'telemetry',CASE WHEN t.id IS NOT NULL THEN jsonb_build_object('recordedAt',t.recorded_at,
	'memoryFreeBytes',t.memory_free_bytes,'memoryTotalBytes',t.memory_total_bytes,
	'storageFreeBytes',t.storage_free_bytes,'storageTotalBytes',t.storage_total_bytes,
	'batteryLevelPercent',t.battery_level_percent,'batteryTemperatureC',t.battery_temperature_c,'charging',t.charging) END,
	'lastAction',CASE WHEN a.id IS NOT NULL THEN jsonb_build_object('id',a.id,'type',a.action_type,
	'status',CASE WHEN a.status IN ('PENDING','DELIVERED') AND a.expires_at<=now() THEN 'EXPIRED' ELSE a.status END,
	'requestedAt',a.requested_at,'expiresAt',a.expires_at,'resultMessage',a.result_message) END
	)) FROM devices d JOIN locations l ON l.id=d.location_id JOIN stores s ON s.id=l.store_id
	LEFT JOIN LATERAL(SELECT * FROM telemetry WHERE device_id=d.id ORDER BY recorded_at DESC,id DESC LIMIT 1)t ON true
	LEFT JOIN LATERAL(SELECT * FROM device_actions WHERE device_id=d.id ORDER BY requested_at DESC LIMIT 1)a ON true
	WHERE d.revoked_at IS NULL`

func (s *server) devices(w http.ResponseWriter, r *http.Request, _ user) error {
	return s.listJSON(w, r, deviceSelect+" ORDER BY d.name,d.id", s.cfg.onlineSeconds)
}

func (s *server) deviceDetail(w http.ResponseWriter, r *http.Request, _ user) error {
	id, err := uuid.Parse(r.PathValue("id"))
	if err != nil {
		return invalid("ID perangkat tidak valid")
	}
	var out json.RawMessage
	err = s.db.QueryRow(r.Context(), deviceSelect+" AND d.id=$2", s.cfg.onlineSeconds, id).Scan(&out)
	if errors.Is(err, pgx.ErrNoRows) {
		return missing("Perangkat tidak ditemukan")
	}
	if err == nil {
		writeJSON(w, 200, out)
	}
	return err
}
