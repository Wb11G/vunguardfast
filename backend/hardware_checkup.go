package main

import (
	"encoding/json"
	"math"
	"net/http"
	"slices"
	"unicode/utf8"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
)

var hardwareCheckupTests = []string{
	"DISPLAY", "TOUCH", "MULTI_TOUCH", "SPEAKER", "EARPIECE", "VIBRATION", "FLASHLIGHT",
	"VOLUME_KEYS", "PROXIMITY", "LIGHT", "MOTION", "GYROSCOPE", "CHARGING", "HEADPHONES",
	"CAMERA_BACK", "CAMERA_FRONT", "WIFI", "BLUETOOTH", "GPS", "BATTERY_DRAIN",
}

type checkupEntry struct {
	Test   string `json:"test"`
	Status string `json:"status"`
	Detail string `json:"detail"`
}

type hardwareCheckupReport struct {
	ReportID string         `json:"reportId"`
	Results  []checkupEntry `json:"results"`
}

func validProcessorTemperature(value *float64, source string) bool {
	if value == nil {
		return source == ""
	}
	return !math.IsNaN(*value) && !math.IsInf(*value, 0) && *value > 0 && *value <= 150 &&
		(source == "ANDROID_CPU" || source == "SYSFS_CPU" || source == "SYSFS_SOC")
}

func (report hardwareCheckupReport) valid() bool {
	if _, err := uuid.Parse(report.ReportID); err != nil || len(report.Results) == 0 || len(report.Results) > len(hardwareCheckupTests) {
		return false
	}
	seen := make(map[string]bool)
	for _, entry := range report.Results {
		if seen[entry.Test] || !slices.Contains(hardwareCheckupTests, entry.Test) || utf8.RuneCountInString(entry.Detail) > 160 {
			return false
		}
		switch entry.Status {
		case "NOT_RUN", "PASSED", "FAILED", "SKIPPED", "UNAVAILABLE", "DETECTED":
		default:
			return false
		}
		seen[entry.Test] = true
	}
	return true
}

func (s *server) hardwareCheckup(w http.ResponseWriter, r *http.Request) error {
	var in hardwareCheckupReport
	if err := readJSON(w, r, &in); err != nil {
		return err
	}
	if !in.valid() {
		return invalid("Hasil tes perangkat tidak valid")
	}
	reportID, _ := uuid.Parse(in.ReportID)
	payload, err := json.Marshal(in.Results)
	if err != nil {
		return err
	}
	ctx := r.Context()
	err = transaction(ctx, s.db, func(tx pgx.Tx) error {
		id, err := deviceAuth(ctx, tx, r)
		if err != nil {
			return err
		}
		updated, err := tx.Exec(ctx, `INSERT INTO device_hardware_checkups(device_id,report_id,results)
			VALUES($1,$2,$3::jsonb) ON CONFLICT(device_id) DO UPDATE
			SET report_id=EXCLUDED.report_id,received_at=now(),results=EXCLUDED.results
			WHERE device_hardware_checkups.report_id<>EXCLUDED.report_id`, id, reportID, payload)
		if err != nil || updated.RowsAffected() == 0 {
			return err
		}
		return recordAudit(ctx, tx, "", "DEVICE_CHECKUP_REPORTED", "device", id.String(), M{"testCount": len(in.Results)})
	})
	if err == nil {
		w.WriteHeader(http.StatusNoContent)
	}
	return err
}
