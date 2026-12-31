package main

import (
	"context"
	"encoding/json"
	"errors"
	"math"
	"net/http"
	"strings"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
)

type vendingSlotStatus struct {
	SlotNo        int    `json:"slotNo"`
	ProductName   string `json:"productName,omitempty"`
	Stock         *int   `json:"stock,omitempty"`
	Active        *bool  `json:"active,omitempty"`
	BoardStatus   *int   `json:"boardStatus,omitempty"`
	SuccessCount  int    `json:"successCount"`
	FailureCount  int    `json:"failureCount"`
	Health        string `json:"health"`
	LastSuccessAt string `json:"lastSuccessAt,omitempty"`
	LastFailureAt string `json:"lastFailureAt,omitempty"`
	LastEventAt   string `json:"lastEventAt,omitempty"`
	LastEventType string `json:"lastEventType,omitempty"`
	LastErrCode   *int   `json:"lastErrCode,omitempty"`
	LastErrLabel  string `json:"lastErrLabel,omitempty"`
}

type vendingDispenseEvent struct {
	SlotNo       int    `json:"slotNo"`
	Status       string `json:"status"`
	ErrCode      *int   `json:"errCode,omitempty"`
	Message      string `json:"message,omitempty"`
	Source       string `json:"source,omitempty"`
	At           string `json:"at,omitempty"`
	ProductName  string `json:"productName,omitempty"`
}

type vendingTelemetryPayload struct {
	DoorStatus          string                `json:"doorStatus"`
	TemperatureDisplay  string                `json:"temperatureDisplay"`
	TemperatureC        *float64              `json:"temperatureC"`
	TemperatureSensorOK *bool                 `json:"temperatureSensorOk"`
	BoardConnected      *bool                 `json:"boardConnected"`
	SerialPort          string                `json:"serialPort"`
	BaudRate            string                `json:"baudRate"`
	DropSensorEnabled   *bool                 `json:"dropSensorEnabled"`
	DriveBoardVersion   string                `json:"driveBoardVersion"`
	CoolerMode          string                `json:"coolerMode"`
	TargetTemperatureC  *int                  `json:"targetTemperatureC"`
	GlassHeaterOn       *bool                 `json:"glassHeaterOn"`
	LedOn               *bool                 `json:"ledOn"`
	Slots               []vendingSlotStatus   `json:"slots"`
	LastDispense        *vendingDispenseEvent `json:"lastDispense"`
	LastSerialError     string                `json:"lastSerialError"`
}

func classifySlotHealth(s vendingSlotStatus) string {
	boardFault := s.BoardStatus != nil && *s.BoardStatus != 0 && *s.BoardStatus != 255
	switch {
	case s.SuccessCount == 0 && (s.FailureCount > 0 || boardFault):
		return "RED"
	case s.SuccessCount > 0 && (s.FailureCount > 0 || boardFault):
		return "YELLOW"
	case s.SuccessCount > 0 && s.FailureCount == 0 && !boardFault:
		return "GREEN"
	default:
		return "UNKNOWN"
	}
}

func validShortText(s string, max int) bool {
	return len(s) <= max && !strings.ContainsAny(s, "\r\n\x00")
}

func (p *vendingTelemetryPayload) valid() bool {
	if p == nil {
		return false
	}
	if p.DoorStatus != "" && p.DoorStatus != "OPEN" && p.DoorStatus != "CLOSED" && p.DoorStatus != "UNKNOWN" {
		return false
	}
	if !validShortText(p.TemperatureDisplay, 64) || !validShortText(p.SerialPort, 48) ||
		!validShortText(p.BaudRate, 16) || !validShortText(p.DriveBoardVersion, 64) ||
		!validShortText(p.LastSerialError, 160) {
		return false
	}
	if p.TemperatureC != nil && (math.IsNaN(*p.TemperatureC) || math.IsInf(*p.TemperatureC, 0) || *p.TemperatureC < -40 || *p.TemperatureC > 85) {
		return false
	}
	if p.CoolerMode != "" && p.CoolerMode != "COOL" && p.CoolerMode != "HEAT" && p.CoolerMode != "OFF" && p.CoolerMode != "UNKNOWN" {
		return false
	}
	if p.TargetTemperatureC != nil && (*p.TargetTemperatureC < -20 || *p.TargetTemperatureC > 60) {
		return false
	}
	if len(p.Slots) > 200 {
		return false
	}
	seen := make(map[int]struct{}, len(p.Slots))
	for _, slot := range p.Slots {
		if slot.SlotNo < 1 || slot.SlotNo > 300 || slot.SuccessCount < 0 || slot.FailureCount < 0 {
			return false
		}
		if _, dup := seen[slot.SlotNo]; dup {
			return false
		}
		seen[slot.SlotNo] = struct{}{}
		if !validShortText(slot.ProductName, 80) || !validShortText(slot.LastErrLabel, 120) ||
			!validShortText(slot.LastEventType, 32) || !validShortText(slot.LastSuccessAt, 40) ||
			!validShortText(slot.LastFailureAt, 40) || !validShortText(slot.LastEventAt, 40) {
			return false
		}
		if slot.Stock != nil && (*slot.Stock < 0 || *slot.Stock > 999) {
			return false
		}
	}
	if p.LastDispense != nil {
		d := p.LastDispense
		if d.SlotNo < 0 || d.SlotNo > 300 || !validShortText(d.Status, 24) ||
			!validShortText(d.Message, 160) || !validShortText(d.Source, 24) ||
			!validShortText(d.At, 40) || !validShortText(d.ProductName, 80) {
			return false
		}
	}
	return true
}

func (s *server) vendingTelemetry(w http.ResponseWriter, r *http.Request) error {
	var in vendingTelemetryPayload
	if err := readJSON(w, r, &in); err != nil {
		return err
	}
	if !in.valid() {
		return invalid("Payload telemetri vending tidak valid")
	}

	normalizedSlots := make([]vendingSlotStatus, len(in.Slots))
	var greenCount, yellowCount, redCount int
	for i, slot := range in.Slots {
		slot.Health = classifySlotHealth(slot)
		switch slot.Health {
		case "GREEN":
			greenCount++
		case "YELLOW":
			yellowCount++
		case "RED":
			redCount++
		}
		normalizedSlots[i] = slot
	}
	slotsJSON, err := json.Marshal(normalizedSlots)
	if err != nil {
		return err
	}
	var lastDispenseJSON []byte
	if in.LastDispense != nil {
		lastDispenseJSON, err = json.Marshal(in.LastDispense)
		if err != nil {
			return err
		}
	}

	ctx := r.Context()
	if err := transaction(ctx, s.db, func(tx pgx.Tx) error {
		id, err := deviceAuth(ctx, tx, r)
		if err != nil {
			return err
		}
		_, err = tx.Exec(ctx, `INSERT INTO device_machine_telemetry(
				device_id, door_status, temperature_display, temperature_c, temperature_sensor_ok,
				board_connected, serial_port, baud_rate, drop_sensor_enabled, drive_board_version,
				cooler_mode, target_temperature_c, glass_heater_on, led_on,
				total_slots, green_slots, yellow_slots, red_slots, slots, last_dispense, last_serial_error
			) VALUES (
				$1, NULLIF($2,''), NULLIF($3,''), $4, $5,
				$6, NULLIF($7,''), NULLIF($8,''), $9, NULLIF($10,''),
				NULLIF($11,''), $12, $13, $14,
				$15, $16, $17, $18, $19::jsonb, $20::jsonb, NULLIF($21,'')
			)
			ON CONFLICT(device_id) DO UPDATE SET
				recorded_at = now(),
				door_status = COALESCE(NULLIF(EXCLUDED.door_status,''), device_machine_telemetry.door_status),
				temperature_display = COALESCE(NULLIF(EXCLUDED.temperature_display,''), device_machine_telemetry.temperature_display),
				temperature_c = COALESCE(EXCLUDED.temperature_c, device_machine_telemetry.temperature_c),
				temperature_sensor_ok = COALESCE(EXCLUDED.temperature_sensor_ok, device_machine_telemetry.temperature_sensor_ok),
				board_connected = COALESCE(EXCLUDED.board_connected, device_machine_telemetry.board_connected),
				serial_port = COALESCE(NULLIF(EXCLUDED.serial_port,''), device_machine_telemetry.serial_port),
				baud_rate = COALESCE(NULLIF(EXCLUDED.baud_rate,''), device_machine_telemetry.baud_rate),
				drop_sensor_enabled = COALESCE(EXCLUDED.drop_sensor_enabled, device_machine_telemetry.drop_sensor_enabled),
				drive_board_version = COALESCE(NULLIF(EXCLUDED.drive_board_version,''), device_machine_telemetry.drive_board_version),
				cooler_mode = COALESCE(NULLIF(EXCLUDED.cooler_mode,''), device_machine_telemetry.cooler_mode),
				target_temperature_c = COALESCE(EXCLUDED.target_temperature_c, device_machine_telemetry.target_temperature_c),
				glass_heater_on = COALESCE(EXCLUDED.glass_heater_on, device_machine_telemetry.glass_heater_on),
				led_on = COALESCE(EXCLUDED.led_on, device_machine_telemetry.led_on),
				total_slots = CASE WHEN jsonb_array_length(EXCLUDED.slots) > 0 THEN EXCLUDED.total_slots ELSE device_machine_telemetry.total_slots END,
				green_slots = CASE WHEN jsonb_array_length(EXCLUDED.slots) > 0 THEN EXCLUDED.green_slots ELSE device_machine_telemetry.green_slots END,
				yellow_slots = CASE WHEN jsonb_array_length(EXCLUDED.slots) > 0 THEN EXCLUDED.yellow_slots ELSE device_machine_telemetry.yellow_slots END,
				red_slots = CASE WHEN jsonb_array_length(EXCLUDED.slots) > 0 THEN EXCLUDED.red_slots ELSE device_machine_telemetry.red_slots END,
				slots = CASE WHEN jsonb_array_length(EXCLUDED.slots) > 0 THEN EXCLUDED.slots ELSE device_machine_telemetry.slots END,
				last_dispense = COALESCE(EXCLUDED.last_dispense, device_machine_telemetry.last_dispense),
				last_serial_error = COALESCE(NULLIF(EXCLUDED.last_serial_error,''), device_machine_telemetry.last_serial_error)`,
			id, in.DoorStatus, in.TemperatureDisplay, in.TemperatureC, in.TemperatureSensorOK,
			in.BoardConnected, in.SerialPort, in.BaudRate, in.DropSensorEnabled, in.DriveBoardVersion,
			in.CoolerMode, in.TargetTemperatureC, in.GlassHeaterOn, in.LedOn,
			len(normalizedSlots), greenCount, yellowCount, redCount, string(slotsJSON),
			nullableJSON(lastDispenseJSON), in.LastSerialError)
		return err
	}); err != nil {
		return err
	}
	w.WriteHeader(204)
	return nil
}

func nullableJSON(raw []byte) any {
	if len(raw) == 0 {
		return nil
	}
	return string(raw)
}

func validVendingCommand(cmdType string, payload map[string]any) (map[string]any, error) {
	clean := map[string]any{}
	switch cmdType {
	case "QUERY_ALL_SLOTS", "SYNC_SNAPSHOT":
		return clean, nil
	case "QUERY_SLOT", "TEST_SLOT":
		raw, ok := payload["slotNo"].(float64)
		slotNo := int(raw)
		if !ok || raw != float64(slotNo) || slotNo < 1 || slotNo > 300 {
			return nil, invalid("slotNo wajib bilangan bulat 1–300")
		}
		clean["slotNo"] = slotNo
		return clean, nil
	case "SET_COOLER":
		raw, ok := payload["targetTempC"].(float64)
		temp := int(raw)
		if !ok || raw != float64(temp) || temp < 0 || temp > 25 {
			return nil, invalid("targetTempC wajib bilangan bulat 0–25 °C")
		}
		clean["targetTempC"] = temp
		return clean, nil
	case "SET_LED", "SET_GLASS_HEATER":
		enabled, ok := payload["enabled"].(bool)
		if !ok {
			return nil, invalid("enabled wajib bernilai true atau false")
		}
		clean["enabled"] = enabled
		return clean, nil
	default:
		return nil, invalid("Jenis perintah vending tidak didukung")
	}
}

func expireVendingCommands(ctx context.Context, tx pgx.Tx, deviceID uuid.UUID) error {
	_, err := tx.Exec(ctx, `UPDATE vending_commands SET status='EXPIRED',completed_at=now(),
		result_message='Perintah kedaluwarsa sebelum selesai di mesin vending'
		WHERE device_id=$1 AND status IN ('PENDING','DELIVERED') AND expires_at<=now()`, deviceID)
	return err
}

func (s *server) createVendingCommand(w http.ResponseWriter, r *http.Request, actor user) error {
	deviceID, err := uuid.Parse(r.PathValue("id"))
	if err != nil {
		return invalid("ID perangkat tidak valid")
	}
	var in struct {
		CommandType string         `json:"commandType"`
		Payload     map[string]any `json:"payload"`
	}
	if err := readJSON(w, r, &in); err != nil {
		return err
	}
	cleanPayload, err := validVendingCommand(in.CommandType, in.Payload)
	if err != nil {
		return err
	}
	payloadBytes, err := json.Marshal(cleanPayload)
	if err != nil {
		return err
	}
	var resp M
	ctx := r.Context()
	if err := transaction(ctx, s.db, func(tx pgx.Tx) error {
		var deviceType string
		var recoveryPending bool
		var revoked *time.Time
		err := tx.QueryRow(ctx, `SELECT device_type, recovery_pending, revoked_at FROM devices WHERE id=$1`, deviceID).
			Scan(&deviceType, &recoveryPending, &revoked)
		if errors.Is(err, pgx.ErrNoRows) || revoked != nil {
			return missing("Perangkat tidak ditemukan")
		}
		if err != nil {
			return err
		}
		if recoveryPending {
			return conflict("Perangkat sedang menunggu pemulihan identitas")
		}
		if deviceType != "VENDING" {
			return invalid("Perintah kontroler vending hanya tersedia untuk perangkat bertipe VENDING")
		}
		if err := expireVendingCommands(ctx, tx, deviceID); err != nil {
			return err
		}
		cmdID := uuid.New()
		expires := time.Now().UTC().Add(time.Duration(s.cfg.actionSeconds) * time.Second)
		if _, err := tx.Exec(ctx, `INSERT INTO vending_commands(id,device_id,command_type,payload,requested_by,expires_at,status)
			VALUES($1,$2,$3,$4::jsonb,$5,$6,'PENDING')`,
			cmdID, deviceID, in.CommandType, string(payloadBytes), actor.ID, expires); err != nil {
			return err
		}
		resp = M{
			"id":          cmdID.String(),
			"commandType": in.CommandType,
			"payload":     cleanPayload,
			"status":      "PENDING",
			"expiresAt":   expires,
		}
		return recordAudit(ctx, tx, actor.ID, "VENDING_COMMAND_REQUESTED", "DEVICE", deviceID.String(), M{
			"commandId":   cmdID.String(),
			"commandType": in.CommandType,
			"payload":     cleanPayload,
		})
	}); err != nil {
		return err
	}
	writeJSON(w, 201, resp)
	return nil
}

func (s *server) pollVendingCommand(w http.ResponseWriter, r *http.Request) error {
	if err := readJSON(w, r, &struct{}{}); err != nil {
		return err
	}
	var cmd M
	ctx := r.Context()
	if err := transaction(ctx, s.db, func(tx pgx.Tx) error {
		id, err := deviceAuth(ctx, tx, r)
		if err != nil {
			return err
		}
		if err := expireVendingCommands(ctx, tx, id); err != nil {
			return err
		}
		var cmdID uuid.UUID
		var cmdType string
		var payloadRaw []byte
		var expires time.Time
		err = tx.QueryRow(ctx, `SELECT id, command_type, payload, expires_at FROM vending_commands
			WHERE device_id=$1 AND status='PENDING' AND expires_at>now()
			ORDER BY requested_at ASC LIMIT 1 FOR UPDATE SKIP LOCKED`, id).
			Scan(&cmdID, &cmdType, &payloadRaw, &expires)
		if errors.Is(err, pgx.ErrNoRows) {
			return nil
		}
		if err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `UPDATE vending_commands SET status='DELIVERED', delivered_at=now() WHERE id=$1`, cmdID); err != nil {
			return err
		}
		var payload map[string]any
		_ = json.Unmarshal(payloadRaw, &payload)
		if payload == nil {
			payload = map[string]any{}
		}
		cmd = M{
			"id":          cmdID.String(),
			"commandType": cmdType,
			"payload":     payload,
			"expiresAt":   expires,
		}
		return nil
	}); err != nil {
		return err
	}
	if cmd == nil {
		w.WriteHeader(204)
		return nil
	}
	writeJSON(w, 200, cmd)
	return nil
}

func (s *server) vendingCommandResult(w http.ResponseWriter, r *http.Request) error {
	cmdID, err := uuid.Parse(r.PathValue("id"))
	if err != nil {
		return invalid("ID perintah vending tidak valid")
	}
	var in struct {
		Success bool   `json:"success"`
		Message string `json:"message"`
	}
	if err := readJSON(w, r, &in); err != nil {
		return err
	}
	if len(in.Message) > 500 || strings.ContainsRune(in.Message, '\x00') {
		return invalid("Pesan hasil tidak valid")
	}
	ctx := r.Context()
	if err := transaction(ctx, s.db, func(tx pgx.Tx) error {
		deviceID, err := deviceAuth(ctx, tx, r)
		if err != nil {
			return err
		}
		status := "FAILED"
		if in.Success {
			status = "SUCCEEDED"
		}
		var cmdType string
		err = tx.QueryRow(ctx, `UPDATE vending_commands SET status=$1, completed_at=now(), result_message=$2
			WHERE id=$3 AND device_id=$4 AND status IN ('PENDING','DELIVERED') RETURNING command_type`,
			status, in.Message, cmdID, deviceID).Scan(&cmdType)
		if errors.Is(err, pgx.ErrNoRows) {
			return missing("Perintah vending tidak ditemukan atau sudah selesai")
		}
		if err != nil {
			return err
		}
		return recordAudit(ctx, tx, "", "VENDING_COMMAND_COMPLETED", "DEVICE", deviceID.String(), M{
			"commandId":   cmdID.String(),
			"commandType": cmdType,
			"status":      status,
			"message":     in.Message,
		})
	}); err != nil {
		return err
	}
	w.WriteHeader(204)
	return nil
}
