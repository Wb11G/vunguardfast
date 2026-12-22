package main

import (
	"net/http"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
)

func validDeviceType(value string) bool {
	return value == "UNSPECIFIED" || value == "KIOSK" || value == "VENDING"
}

func (s *server) changeDeviceType(w http.ResponseWriter, r *http.Request, actor user) error {
	id, err := uuid.Parse(r.PathValue("id"))
	if err != nil {
		return invalid("ID perangkat tidak valid")
	}
	var in struct {
		DeviceType string `json:"deviceType"`
	}
	if err := readJSON(w, r, &in); err != nil {
		return err
	}
	if in.DeviceType != "KIOSK" && in.DeviceType != "VENDING" {
		return invalid("Pilih Kiosk atau Vending")
	}
	err = transaction(r.Context(), s.db, func(tx pgx.Tx) error {
		result, err := tx.Exec(r.Context(), "UPDATE devices SET device_type=$2 WHERE id=$1 AND revoked_at IS NULL", id, in.DeviceType)
		if err != nil {
			return err
		}
		if result.RowsAffected() != 1 {
			return missing("Perangkat tidak ditemukan")
		}
		return recordAudit(r.Context(), tx, actor.ID, "DEVICE_TYPE_CHANGED", "device", id.String(), M{"deviceType": in.DeviceType})
	})
	if err != nil {
		return err
	}
	w.WriteHeader(http.StatusNoContent)
	return nil
}

func (s *server) deviceDeleted(r *http.Request) bool {
	id, err := uuid.Parse(r.Header.Get("X-Device-Id"))
	token := bearer(r)
	if err != nil || token == "" {
		return false
	}
	var found bool
	err = s.db.QueryRow(r.Context(), "SELECT EXISTS(SELECT 1 FROM deleted_device_credentials WHERE device_id=$1 AND token_hash=$2)", id, hashSecret(token)).Scan(&found)
	return err == nil && found
}

func (s *server) heartbeatWithDeletion(w http.ResponseWriter, r *http.Request) error {
	if s.deviceDeleted(r) {
		return &httpError{410, "device_deleted", "Perangkat telah dihapus oleh admin"}
	}
	return s.heartbeat(w, r)
}
