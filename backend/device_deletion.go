package main

import (
	"errors"
	"net/http"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
)

func (s *server) deleteOfflineDevice(w http.ResponseWriter, r *http.Request, actor user) error {
	id, err := uuid.Parse(r.PathValue("id"))
	if err != nil {
		return invalid("ID perangkat tidak valid")
	}
	ctx := r.Context()
	err = transaction(ctx, s.db, func(tx pgx.Tx) error {
		// Heartbeat locks the same row. Recheck status while holding that lock.
		var name string
		var online bool
		err := tx.QueryRow(ctx, `SELECT name,
			COALESCE(last_seen >= now()-make_interval(secs=>$2::int),false) AND NOT recovery_pending
			FROM devices WHERE id=$1 AND revoked_at IS NULL FOR UPDATE`, id, s.cfg.onlineSeconds).Scan(&name, &online)
		if errors.Is(err, pgx.ErrNoRows) {
			return missing("Perangkat tidak ditemukan")
		}
		if err != nil {
			return err
		}
		if online {
			return conflict("Perangkat sedang online dan tidak dapat dihapus")
		}
		if _, err := tx.Exec(ctx, "INSERT INTO deleted_device_credentials(device_id,token_hash) SELECT id,device_token_hash FROM devices WHERE id=$1", id); err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, "DELETE FROM devices WHERE id=$1", id); err != nil {
			return err
		}
		return recordAudit(ctx, tx, actor.ID, "DEVICE_DELETED", "device", id.String(), M{"name": name})
	})
	if err != nil {
		return err
	}
	w.WriteHeader(http.StatusNoContent)
	return nil
}
