package main

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"time"

	"github.com/jackc/pgx/v5"
)

// Display presence is independent of the existing heartbeat and action lease.
const presenceRealtimeSQL = `(dp.device_id IS NOT NULL AND
	(d.last_seen IS NULL OR d.last_seen <= dp.last_seen + interval '15 seconds'))`

const presenceOnlineSQL = `CASE WHEN d.recovery_pending THEN false
	WHEN ` + presenceRealtimeSQL + ` THEN dp.last_seen >= now() - interval '6 seconds'
	ELSE COALESCE(d.last_seen >= now()-make_interval(secs=>$1::int),false) END`

type presenceStatus struct {
	ID       string `json:"id"`
	Online   bool   `json:"online"`
	Realtime bool   `json:"realtime"`
}

func (s *server) devicePresence(w http.ResponseWriter, r *http.Request) error {
	if err := readJSON(w, r, &struct{}{}); err != nil {
		return err
	}
	ctx := r.Context()
	err := transaction(ctx, s.db, func(tx pgx.Tx) error {
		id, err := deviceAuth(ctx, tx, r)
		if err != nil {
			return err
		}
		_, err = tx.Exec(ctx, `INSERT INTO device_presence(device_id,last_seen) VALUES($1,now())
			ON CONFLICT(device_id) DO UPDATE SET last_seen=EXCLUDED.last_seen`, id)
		return err
	})
	if err == nil {
		w.WriteHeader(http.StatusNoContent)
	}
	return err
}

func (s *server) presenceSnapshot(ctx context.Context) ([]presenceStatus, error) {
	rows, err := s.db.Query(ctx, `SELECT d.id::text,`+presenceOnlineSQL+`,`+presenceRealtimeSQL+`
		FROM devices d LEFT JOIN device_presence dp ON dp.device_id=d.id AND dp.last_seen>=d.enrolled_at
		WHERE d.revoked_at IS NULL ORDER BY d.id`, s.cfg.onlineSeconds)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	status := make([]presenceStatus, 0)
	for rows.Next() {
		var entry presenceStatus
		if err := rows.Scan(&entry.ID, &entry.Online, &entry.Realtime); err != nil {
			return nil, err
		}
		status = append(status, entry)
	}
	return status, rows.Err()
}

// A short SSE stream re-authenticates viewers on reconnect. Pulses are persisted
// so multiple backend instances agree on the displayed connection status.
func (s *server) presenceEvents(w http.ResponseWriter, r *http.Request, _ user) error {
	ctx := r.Context()
	status, err := s.presenceSnapshot(ctx)
	if err != nil {
		return err
	}
	previous, err := json.Marshal(status)
	if err != nil {
		return err
	}
	w.Header().Set("Content-Type", "text/event-stream; charset=utf-8")
	w.Header().Set("X-Accel-Buffering", "no")
	controller := http.NewResponseController(w)
	if _, err := fmt.Fprintf(w, "retry: 1000\ndata: %s\n\n", previous); err != nil || controller.Flush() != nil {
		return nil
	}
	ticker := time.NewTicker(time.Second)
	defer ticker.Stop()
	end := time.NewTimer(15 * time.Second)
	defer end.Stop()
	for {
		select {
		case <-ctx.Done():
			return nil
		case <-end.C:
			return nil
		case <-ticker.C:
			status, err := s.presenceSnapshot(ctx)
			if err != nil {
				return nil
			}
			current, err := json.Marshal(status)
			if err != nil {
				return nil
			}
			if !bytes.Equal(previous, current) {
				if _, err := fmt.Fprintf(w, "data: %s\n\n", current); err != nil {
					return nil
				}
				previous = current
			} else if _, err := fmt.Fprint(w, "event: ping\ndata: {}\n\n"); err != nil {
				return nil
			}
			if controller.Flush() != nil {
				return nil
			}
		}
	}
}
