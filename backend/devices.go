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
	MemoryFreeBytes      int64
	MemoryTotalBytes     int64
	StorageFreeBytes     int64
	StorageTotalBytes    int64
	BatteryLevelPercent  *int
	BatteryTemperatureC  *float64
	Charging             *bool
	BatteryPresent       *bool
	CPUTemperatureC      *float64
	CPUTemperatureSource string
}

type machineTelemetry struct {
	DoorStatus         string `json:"doorStatus"`
	TemperatureDisplay string `json:"temperatureDisplay"`
}

type remoteReadiness struct {
	APILevel             int    `json:"apiLevel"`
	DeviceOwner          bool   `json:"deviceOwner"`
	TouchEnabled         bool   `json:"touchEnabled"`
	BatteryExempt        bool   `json:"batteryExempt"`
	NotificationsEnabled bool   `json:"notificationsEnabled"`
	MonitorRunning       bool   `json:"monitorRunning"`
	DeviceLocked         bool   `json:"deviceLocked"`
	CaptureTier          string `json:"captureTier,omitempty"`
	HasRoot              *bool  `json:"hasRoot,omitempty"`
	HomeSelected         *bool  `json:"homeSelected,omitempty"`
	ScreenInteractive    *bool  `json:"screenInteractive,omitempty"`
	TouchReady           *bool  `json:"touchReady,omitempty"`
	RequestNotifications *bool  `json:"requestNotifications,omitempty"`
	SessionNotifications *bool  `json:"sessionNotifications,omitempty"`
	PollAgeSeconds       *int64 `json:"pollAgeSeconds,omitempty"`
	UptimeSeconds        *int64 `json:"uptimeSeconds,omitempty"`
	Sharing              *bool  `json:"sharing,omitempty"`
	HostView             string `json:"hostView,omitempty"`
}

func (m *machineTelemetry) valid() bool {
	if m == nil {
		return true
	}
	if m.DoorStatus != "" && m.DoorStatus != "OPEN" && m.DoorStatus != "CLOSED" && m.DoorStatus != "UNKNOWN" {
		return false
	}
	return len(m.TemperatureDisplay) <= 64 && !strings.ContainsAny(m.TemperatureDisplay, "\r\n")
}

type storageDiagnostic struct {
	Source               string `json:"source"`
	LifeTimeAUsedPercent *int   `json:"lifeTimeAUsedPercent"`
	LifeTimeBUsedPercent *int   `json:"lifeTimeBUsedPercent"`
	PreEOLInfo           *int   `json:"preEolInfo"`
	Detail               string `json:"detail"`
}

func (d storageDiagnostic) valid() bool {
	validPercent := func(value *int) bool { return value == nil || (*value >= 0 && *value <= 100 && *value%10 == 0) }
	return (d.Source == "SYSFS_ROOT" || d.Source == "SYSFS_USER" || d.Source == "UNAVAILABLE") &&
		validPercent(d.LifeTimeAUsedPercent) && validPercent(d.LifeTimeBUsedPercent) &&
		(d.PreEOLInfo == nil || (*d.PreEOLInfo >= 1 && *d.PreEOLInfo <= 3)) &&
		len(d.Detail) <= 160 && (d.Source != "UNAVAILABLE" || (d.LifeTimeAUsedPercent == nil && d.LifeTimeBUsedPercent == nil && d.PreEOLInfo == nil))
}

func (s *server) storageDiagnostic(w http.ResponseWriter, r *http.Request) error {
	var in storageDiagnostic
	if err := readJSON(w, r, &in); err != nil {
		return err
	}
	if !in.valid() {
		return invalid("Hasil diagnostik storage tidak valid")
	}
	err := transaction(r.Context(), s.db, func(tx pgx.Tx) error {
		id, err := deviceAuth(r.Context(), tx, r)
		if err != nil {
			return err
		}
		_, err = tx.Exec(r.Context(), `INSERT INTO device_storage_diagnostics(device_id,source,life_time_a_used_percent,
			life_time_b_used_percent,pre_eol_info,detail) VALUES($1,$2,$3,$4,$5,NULLIF($6,''))
			ON CONFLICT(device_id) DO UPDATE SET checked_at=now(),source=EXCLUDED.source,
			life_time_a_used_percent=EXCLUDED.life_time_a_used_percent,life_time_b_used_percent=EXCLUDED.life_time_b_used_percent,
			pre_eol_info=EXCLUDED.pre_eol_info,detail=EXCLUDED.detail`, id, in.Source, in.LifeTimeAUsedPercent,
			in.LifeTimeBUsedPercent, in.PreEOLInfo, in.Detail)
		if err != nil {
			return err
		}
		return recordAudit(r.Context(), tx, "", "DEVICE_STORAGE_DIAGNOSTIC", "device", id.String(), M{"source": in.Source})
	})
	if err == nil {
		w.WriteHeader(http.StatusNoContent)
	}
	return err
}

func (t telemetry) valid() bool {
	return t.MemoryTotalBytes > 0 && t.MemoryFreeBytes >= 0 && t.MemoryFreeBytes <= t.MemoryTotalBytes &&
		t.StorageTotalBytes > 0 && t.StorageFreeBytes >= 0 && t.StorageFreeBytes <= t.StorageTotalBytes &&
		(t.BatteryLevelPercent == nil || (*t.BatteryLevelPercent >= 0 && *t.BatteryLevelPercent <= 100)) &&
		(t.BatteryTemperatureC == nil || (*t.BatteryTemperatureC >= -100 && *t.BatteryTemperatureC <= 200)) &&
		validProcessorTemperature(t.CPUTemperatureC, t.CPUTemperatureSource)
}

func (s *server) enroll(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		metadata
		EnrollmentCode string
		Profile        struct {
			Name           string
			InstallationID string `json:"installationId"`
			DeviceType     string `json:"deviceType"`
		}
	}
	if err := readJSON(w, r, &in); err != nil {
		return err
	}
	installation, err := uuid.Parse(in.Profile.InstallationID)
	name := strings.TrimSpace(in.Profile.Name)
	code := strings.TrimSpace(in.EnrollmentCode)
	if in.Profile.DeviceType == "" {
		in.Profile.DeviceType = "UNSPECIFIED"
	}
	if !validDeviceType(in.Profile.DeviceType) {
		return invalid("Tipe perangkat tidak valid")
	}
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
	var targetDevice *string
	err = transaction(ctx, s.db, func(tx pgx.Tx) error {
		// Recovery issuance also locks the device before updating codes.
		err := tx.QueryRow(ctx, `SELECT target_device_id::text FROM enrollment_codes
			WHERE code_hash=$1 AND revoked_at IS NULL AND expires_at>now()`, codeHash).Scan(&targetDevice)
		if errors.Is(err, pgx.ErrNoRows) {
			return denied()
		}
		if err != nil {
			return err
		}
		if targetDevice != nil {
			var lockedID string
			err := tx.QueryRow(ctx, `SELECT id::text FROM devices WHERE id=$1 AND revoked_at IS NULL
				AND recovery_pending FOR UPDATE`, *targetDevice).Scan(&lockedID)
			if errors.Is(err, pgx.ErrNoRows) {
				return denied()
			}
			if err != nil {
				return err
			}
		}
		var uses, max int
		err = tx.QueryRow(ctx, `SELECT COALESCE(location_id::text,''),used_count,max_uses FROM enrollment_codes
			WHERE code_hash=$1 AND revoked_at IS NULL AND expires_at>now() FOR UPDATE`, codeHash).Scan(&location, &uses, &max)
		if errors.Is(err, pgx.ErrNoRows) || (err == nil && uses >= max) {
			return denied()
		}
		if err != nil {
			return err
		}
		if targetDevice != nil {
			result, err := tx.Exec(ctx, `UPDATE devices SET installation_id=$2,name=$3,device_token_hash=$4,
				sdk_version=$5,android_version=$6,model=$7,allowed_actions=$8,last_seen=NULL,enrolled_at=now(),
				revoked_at=NULL,recovery_pending=false WHERE id=$1 AND recovery_pending=true`, *targetDevice, installation, name,
				hashSecret(token), in.SDKVersion, in.AndroidVersion, in.Model, in.AllowedActions)
			if err != nil {
				return err
			}
			if result.RowsAffected() != 1 {
				return conflict("Kode pemulihan tidak lagi berlaku")
			}
		} else {
			result, err := tx.Exec(ctx, `INSERT INTO devices(id,installation_id,location_id,name,device_token_hash,
			sdk_version,android_version,model,allowed_actions) VALUES($1,$2,NULLIF($3,'')::uuid,$4,$5,$6,$7,$8,$9)
			ON CONFLICT(installation_id) DO NOTHING`, id, installation, location, name, hashSecret(token),
				in.SDKVersion, in.AndroidVersion, in.Model, in.AllowedActions)
			if err != nil {
				return err
			}
			if result.RowsAffected() != 1 {
				return conflict("Instalasi ini sudah terdaftar")
			}
		}
		if in.Profile.DeviceType != "UNSPECIFIED" {
			typedID := id
			if targetDevice != nil {
				typedID = *targetDevice
			}
			if _, err := tx.Exec(ctx, "UPDATE devices SET device_type=$2 WHERE id=$1", typedID, in.Profile.DeviceType); err != nil {
				return err
			}
		}
		if _, err = tx.Exec(ctx, "UPDATE enrollment_codes SET used_count=used_count+1 WHERE code_hash=$1", codeHash); err != nil {
			return err
		}
		if targetDevice != nil {
			return recordAudit(ctx, tx, "", "DEVICE_REENROLLED", "device", *targetDevice, nil)
		}
		return recordAudit(ctx, tx, "", "DEVICE_ENROLLED", "device", id, nil)
	})
	if err == nil {
		if targetDevice != nil {
			id = *targetDevice
		}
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
	err = tx.QueryRow(ctx, "SELECT device_token_hash FROM devices WHERE id=$1 AND revoked_at IS NULL AND recovery_pending=false FOR UPDATE", id).Scan(&expected)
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
		Telemetry        telemetry
		MachineTelemetry *machineTelemetry `json:"machineTelemetry"`
		RemoteReadiness  *remoteReadiness  `json:"remoteReadiness"`
	}
	if err := readJSON(w, r, &in); err != nil {
		return err
	}
	if !in.metadata.valid() || !in.Telemetry.valid() || !in.MachineTelemetry.valid() {
		return invalid("Heartbeat atau telemetri tidak valid")
	}
	if in.RemoteReadiness != nil && (in.RemoteReadiness.APILevel < 24 || in.RemoteReadiness.APILevel > 1000) {
		return invalid("Level API Android tidak valid")
	}
	if v := in.RemoteReadiness; v != nil {
		switch v.CaptureTier {
		case "", "ANDROID_CONSENT", "AUTO_CONSENT", "PRIVILEGED_ROOT", "PRIVILEGED_SYSTEM":
		default:
			return invalid("Jalur layar tidak dikenal")
		}
		switch v.HostView {
		case "", "BACKGROUND", "HOME", "DIAGNOSTICS", "MAINTENANCE", "SETUP", "SUPPORT":
		default:
			return invalid("Tampilan kiosk tidak dikenal")
		}
		if v.UptimeSeconds != nil && (*v.UptimeSeconds < 0 || *v.UptimeSeconds > 3155760000) ||
			v.PollAgeSeconds != nil && (*v.PollAgeSeconds < 0 || v.UptimeSeconds == nil || *v.PollAgeSeconds > *v.UptimeSeconds) {
			return invalid("Waktu pemantau tidak valid")
		}
	}
	enabledNavigation := make([]string, 0, len(kioskNavigationActions))
	for _, name := range kioskNavigationActions {
		if slices.Contains(in.AllowedActions, name) {
			enabledNavigation = append(enabledNavigation, name)
		}
	}
	t := in.Telemetry
	if t.BatteryPresent != nil && !*t.BatteryPresent {
		t.BatteryLevelPercent = nil
		t.BatteryTemperatureC = nil
		t.Charging = nil
	}
	ctx := r.Context()
	out := M{"serverTime": time.Now().UTC(), "nextHeartbeatSeconds": 30}
	if r.Header.Get("X-VendGuard-Remote-Readiness") == "1" {
		out["supportsRemoteReadiness"] = true
		if r.Header.Get("X-VendGuard-Recovery") == "2" {
			out["supportsRecoveryV2"] = true
		}
	}
	err := transaction(ctx, s.db, func(tx pgx.Tx) error {
		id, err := deviceAuth(ctx, tx, r)
		if err != nil {
			return err
		}
		if _, err = tx.Exec(ctx, `UPDATE devices SET last_seen=now(),sdk_version=$2,android_version=$3,model=$4,remote_readiness=$7::jsonb,
			allowed_actions=ARRAY(SELECT action FROM unnest(allowed_actions) AS a(action) WHERE action <> ALL($5::text[])) || $6::text[]
			WHERE id=$1`, id, in.SDKVersion, in.AndroidVersion, in.Model, kioskNavigationActions, enabledNavigation, in.RemoteReadiness); err != nil {
			return err
		}
		if _, err = tx.Exec(ctx, `INSERT INTO telemetry(device_id,memory_free_bytes,memory_total_bytes,
			storage_free_bytes,storage_total_bytes,battery_level_percent,battery_temperature_c,charging,battery_present,cpu_temperature_c,cpu_temperature_source)
			VALUES($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,NULLIF($11,''))`, id, t.MemoryFreeBytes, t.MemoryTotalBytes, t.StorageFreeBytes, t.StorageTotalBytes,
			t.BatteryLevelPercent, t.BatteryTemperatureC, t.Charging, t.BatteryPresent, t.CPUTemperatureC, t.CPUTemperatureSource); err != nil {
			return err
		}
		if in.MachineTelemetry != nil && (in.MachineTelemetry.DoorStatus != "" || in.MachineTelemetry.TemperatureDisplay != "") {
			if _, err = tx.Exec(ctx, `INSERT INTO device_machine_telemetry(device_id,door_status,temperature_display)
				VALUES($1,NULLIF($2,''),NULLIF($3,'')) ON CONFLICT(device_id) DO UPDATE SET recorded_at=now(),
				door_status=COALESCE(NULLIF(EXCLUDED.door_status,''),device_machine_telemetry.door_status),
				temperature_display=COALESCE(NULLIF(EXCLUDED.temperature_display,''),device_machine_telemetry.temperature_display)`,
				id, in.MachineTelemetry.DoorStatus, in.MachineTelemetry.TemperatureDisplay); err != nil {
				return err
			}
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
		err := tx.QueryRow(ctx, `SELECT allowed_actions,COALESCE(last_seen>=now()-make_interval(secs=>$2::int),false) AND NOT recovery_pending
			FROM devices WHERE id=$1 AND revoked_at IS NULL AND recovery_pending=false FOR UPDATE`, id, s.cfg.onlineSeconds).Scan(&allowed, &online)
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
	'id',d.id,'name',d.name,'installationId',d.installation_id,'locationId',COALESCE(l.id::text,''),'locationName',COALESCE(l.name,''),
	'storeId',COALESCE(s.id::text,''),'storeName',COALESCE(s.name,''),'sdkVersion',d.sdk_version,'androidVersion',d.android_version,
	'model',d.model,'deviceType',d.device_type,'allowedActions',d.allowed_actions,'lastSeen',d.last_seen,
	'online',COALESCE(d.last_seen>=now()-make_interval(secs=>$1::int),false) AND NOT d.recovery_pending,
	'connectionOnline',` + presenceOnlineSQL + `,'connectionRealtime',` + presenceRealtimeSQL + `,
	'recoveryPending',d.recovery_pending,
	'remoteReadiness',d.remote_readiness,
	'telemetry',CASE WHEN t.id IS NOT NULL THEN jsonb_build_object('recordedAt',t.recorded_at,
	'memoryFreeBytes',t.memory_free_bytes,'memoryTotalBytes',t.memory_total_bytes,
	'storageFreeBytes',t.storage_free_bytes,'storageTotalBytes',t.storage_total_bytes,
	'batteryLevelPercent',t.battery_level_percent,'batteryTemperatureC',t.battery_temperature_c,'charging',t.charging,
	'batteryPresent',t.battery_present,'cpuTemperatureC',t.cpu_temperature_c,'cpuTemperatureSource',t.cpu_temperature_source) END,
	'lastAction',CASE WHEN a.id IS NOT NULL THEN jsonb_build_object('id',a.id,'type',a.action_type,
	'status',CASE WHEN a.status IN ('PENDING','DELIVERED') AND a.expires_at<=now() THEN 'EXPIRED' ELSE a.status END,
	'requestedAt',a.requested_at,'expiresAt',a.expires_at,'resultMessage',a.result_message) END,
	'storageDiagnostic',CASE WHEN sd.checked_at IS NOT NULL THEN jsonb_build_object('checkedAt',sd.checked_at,
	'source',sd.source,'lifeTimeAUsedPercent',sd.life_time_a_used_percent,'lifeTimeBUsedPercent',sd.life_time_b_used_percent,
	'preEolInfo',sd.pre_eol_info,'detail',sd.detail) END,
	'machineTelemetry',CASE WHEN mt.recorded_at IS NOT NULL THEN jsonb_strip_nulls(jsonb_build_object(
	'recordedAt',mt.recorded_at,'source',mt.source,'doorStatus',mt.door_status,'temperatureDisplay',mt.temperature_display,
	'temperatureC',mt.temperature_c,'temperatureSensorOk',mt.temperature_sensor_ok,'boardConnected',mt.board_connected,
	'serialPort',mt.serial_port,'baudRate',mt.baud_rate,'dropSensorEnabled',mt.drop_sensor_enabled,
	'driveBoardVersion',mt.drive_board_version,'coolerMode',mt.cooler_mode,'targetTemperatureC',mt.target_temperature_c,
	'glassHeaterOn',mt.glass_heater_on,'ledOn',mt.led_on,'totalSlots',mt.total_slots,
	'greenSlots',mt.green_slots,'yellowSlots',mt.yellow_slots,'redSlots',mt.red_slots,
	'slots',mt.slots,'lastDispense',mt.last_dispense,'lastSerialError',mt.last_serial_error)) END,
	'vendingCommands',(SELECT COALESCE(jsonb_agg(jsonb_strip_nulls(jsonb_build_object(
	'id',vc.id,'commandType',vc.command_type,'payload',vc.payload,
	'status',CASE WHEN vc.status IN ('PENDING','DELIVERED') AND vc.expires_at<=now() THEN 'EXPIRED' ELSE vc.status END,
	'requestedAt',vc.requested_at,'expiresAt',vc.expires_at,'completedAt',vc.completed_at,'resultMessage',vc.result_message))),'[]'::jsonb)
	FROM (SELECT * FROM vending_commands WHERE device_id=d.id ORDER BY requested_at DESC LIMIT 10) vc),
	'hardwareCheckup',CASE WHEN hc.received_at IS NOT NULL THEN jsonb_build_object('receivedAt',hc.received_at,'results',hc.results) END
	)) FROM devices d LEFT JOIN locations l ON l.id=d.location_id LEFT JOIN stores s ON s.id=l.store_id
	LEFT JOIN LATERAL(SELECT * FROM telemetry WHERE device_id=d.id ORDER BY recorded_at DESC,id DESC LIMIT 1)t ON true
	LEFT JOIN LATERAL(SELECT * FROM device_actions WHERE device_id=d.id ORDER BY requested_at DESC LIMIT 1)a ON true
	LEFT JOIN device_storage_diagnostics sd ON sd.device_id=d.id
	LEFT JOIN device_machine_telemetry mt ON mt.device_id=d.id
	LEFT JOIN device_hardware_checkups hc ON hc.device_id=d.id
	LEFT JOIN device_presence dp ON dp.device_id=d.id AND dp.last_seen>=d.enrolled_at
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
