package main

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"regexp"
	"strings"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"
	"github.com/jackc/pgx/v5/pgxpool"
	"golang.org/x/crypto/bcrypt"
)

type executor interface {
	Exec(context.Context, string, ...any) (pgconn.CommandTag, error)
}

func recordAudit(ctx context.Context, db executor, actor, action, kind, target string, details M) error {
	if details == nil {
		details = M{}
	}
	_, err := db.Exec(ctx, `INSERT INTO audit_logs(actor_user_id,action,target_type,target_id,details)
		VALUES(NULLIF($1,'')::uuid,$2,$3,$4,$5)`, actor, action, kind, target, details)
	return err
}

func transaction(ctx context.Context, db *pgxpool.Pool, fn func(pgx.Tx) error) error {
	return pgx.BeginFunc(ctx, db, fn)
}

func (s *server) listJSON(w http.ResponseWriter, r *http.Request, sql string, args ...any) error {
	rows, err := s.db.Query(r.Context(), sql, args...)
	if err != nil {
		return err
	}
	defer rows.Close()
	list := make([]json.RawMessage, 0)
	for rows.Next() {
		var item json.RawMessage
		if err := rows.Scan(&item); err != nil {
			return err
		}
		list = append(list, item)
	}
	if err := rows.Err(); err != nil {
		return err
	}
	writeJSON(w, 200, list)
	return nil
}

func (s *server) users(w http.ResponseWriter, r *http.Request, _ user) error {
	return s.listJSON(w, r, `SELECT jsonb_build_object('id',id,'username',username,'role',role)
		FROM users WHERE active ORDER BY username`)
}

func (s *server) createUser(w http.ResponseWriter, r *http.Request, actor user) error {
	var in struct{ Username, Password, Role string }
	if err := readJSON(w, r, &in); err != nil {
		return err
	}
	in.Username = strings.TrimSpace(in.Username)
	if !validText(in.Username, 80) || !validPassword(in.Password) || roleRank(in.Role) == 0 {
		return invalid("Periksa nama pengguna, password 12–72 byte, dan peran")
	}
	hash, err := bcrypt.GenerateFromPassword([]byte(in.Password), 12)
	if err != nil {
		return err
	}
	u := user{uuid.NewString(), in.Username, in.Role}
	ctx := r.Context()
	err = transaction(ctx, s.db, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, `INSERT INTO users(id,username,password_hash,role) VALUES($1,$2,$3,$4)`,
			u.ID, u.Username, string(hash), u.Role); err != nil {
			return err
		}
		return recordAudit(ctx, tx, actor.ID, "USER_CREATED", "user", u.ID, M{"role": u.Role})
	})
	if err == nil {
		writeJSON(w, 201, u)
	}
	return err
}

var codePattern = regexp.MustCompile("^[A-Z0-9_-]{2,32}$")

func (s *server) stores(w http.ResponseWriter, r *http.Request, _ user) error {
	return s.listJSON(w, r, `SELECT jsonb_strip_nulls(jsonb_build_object('id',id,'code',code,'name',name,
		'address',address,'timezone',timezone)) FROM stores ORDER BY name`)
}

func (s *server) createStore(w http.ResponseWriter, r *http.Request, actor user) error {
	var in struct{ Code, Name, Address, Timezone string }
	if err := readJSON(w, r, &in); err != nil {
		return err
	}
	code := strings.ToUpper(strings.TrimSpace(in.Code))
	name, address, zone := strings.TrimSpace(in.Name), strings.TrimSpace(in.Address), strings.TrimSpace(in.Timezone)
	if zone == "" {
		zone = "Asia/Bangkok"
	}
	if !codePattern.MatchString(code) || !validText(name, 120) ||
		(address != "" && !validText(address, 300)) || !validText(zone, 80) {
		return invalid("Periksa kode toko, nama, alamat, dan zona waktu")
	}
	if _, err := time.LoadLocation(zone); err != nil {
		return invalid("Gunakan zona waktu IANA, misalnya Asia/Jakarta")
	}
	id := uuid.NewString()
	ctx := r.Context()
	err := transaction(ctx, s.db, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, `INSERT INTO stores(id,code,name,address,timezone)
			VALUES($1,$2,$3,NULLIF($4,''),$5)`, id, code, name, address, zone); err != nil {
			return err
		}
		return recordAudit(ctx, tx, actor.ID, "STORE_CREATED", "store", id, nil)
	})
	if err == nil {
		out := M{"id": id, "code": code, "name": name, "timezone": zone}
		if address != "" {
			out["address"] = address
		}
		writeJSON(w, 201, out)
	}
	return err
}

func (s *server) locations(w http.ResponseWriter, r *http.Request, _ user) error {
	id := r.URL.Query().Get("storeId")
	if id != "" {
		if _, err := uuid.Parse(id); err != nil {
			return invalid("storeId tidak valid")
		}
	}
	return s.listJSON(w, r, `SELECT jsonb_strip_nulls(jsonb_build_object('id',l.id,'storeId',l.store_id,
		'storeName',s.name,'code',l.code,'name',l.name,'description',l.description))
		FROM locations l JOIN stores s ON s.id=l.store_id WHERE ($1::text='' OR s.id=NULLIF($1,'')::uuid)
		ORDER BY s.name,l.name`, id)
}

func (s *server) createLocation(w http.ResponseWriter, r *http.Request, actor user) error {
	var in struct {
		StoreID                 string `json:"storeId"`
		Code, Name, Description string
	}
	if err := readJSON(w, r, &in); err != nil {
		return err
	}
	store, err := uuid.Parse(in.StoreID)
	code := strings.ToUpper(strings.TrimSpace(in.Code))
	name, description := strings.TrimSpace(in.Name), strings.TrimSpace(in.Description)
	if err != nil || !codePattern.MatchString(code) || !validText(name, 120) ||
		(description != "" && !validText(description, 300)) {
		return invalid("Periksa toko, kode, nama, dan deskripsi lokasi")
	}
	id := uuid.NewString()
	var storeName string
	ctx := r.Context()
	err = transaction(ctx, s.db, func(tx pgx.Tx) error {
		err := tx.QueryRow(ctx, "SELECT name FROM stores WHERE id=$1", store).Scan(&storeName)
		if errors.Is(err, pgx.ErrNoRows) {
			return missing("Toko tidak ditemukan")
		}
		if err != nil {
			return err
		}
		if _, err = tx.Exec(ctx, `INSERT INTO locations(id,store_id,code,name,description)
			VALUES($1,$2,$3,$4,NULLIF($5,''))`, id, store, code, name, description); err != nil {
			return err
		}
		return recordAudit(ctx, tx, actor.ID, "LOCATION_CREATED", "location", id, nil)
	})
	if err == nil {
		out := M{"id": id, "storeId": store, "storeName": storeName, "code": code, "name": name}
		if description != "" {
			out["description"] = description
		}
		writeJSON(w, 201, out)
	}
	return err
}

func (s *server) createEnrollment(w http.ResponseWriter, r *http.Request, actor user) error {
	in := struct {
		LocationID string `json:"locationId"`
		Unassigned bool   `json:"unassigned"`
		ExpiresAt  time.Time
		MaxUses    int
	}{MaxUses: 1}
	if err := readJSON(w, r, &in); err != nil {
		return err
	}
	if in.Unassigned {
		if in.LocationID != "" || in.MaxUses != 1 {
			return invalid("Kode setup awal hanya untuk satu perangkat tanpa lokasi")
		}
	} else if _, err := uuid.Parse(in.LocationID); err != nil {
		return invalid("Pilih lokasi atau gunakan setup awal")
	}
	if !in.ExpiresAt.After(time.Now()) || in.MaxUses < 1 || in.MaxUses > 1000 {
		return invalid("Periksa lokasi, waktu kedaluwarsa, dan kuota 1–1000")
	}
	code, id := "VG-"+randomSecret(24), uuid.NewString()
	ctx := r.Context()
	err := transaction(ctx, s.db, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, `INSERT INTO enrollment_codes(id,location_id,code_hash,expires_at,max_uses,created_by)
			VALUES($1,NULLIF($2,'')::uuid,$3,$4,$5,$6)`, id, in.LocationID, hashSecret(code), in.ExpiresAt, in.MaxUses, actor.ID); err != nil {
			return err
		}
		if in.Unassigned {
			return recordAudit(ctx, tx, actor.ID, "SETUP_CODE_CREATED", "enrollment_code", id, nil)
		}
		return recordAudit(ctx, tx, actor.ID, "ENROLLMENT_CODE_CREATED", "location", in.LocationID, nil)
	})
	if err == nil {
		writeJSON(w, 201, M{"id": id, "code": code, "locationId": in.LocationID, "expiresAt": in.ExpiresAt.UTC(), "maxUses": in.MaxUses})
	}
	return err
}

func (s *server) createRecoveryCode(w http.ResponseWriter, r *http.Request, actor user, endScreen func(uuid.UUID)) error {
	if err := readJSON(w, r, &struct{}{}); err != nil {
		return err
	}
	id, err := uuid.Parse(r.PathValue("id"))
	if err != nil {
		return invalid("ID perangkat tidak valid")
	}
	code, codeID := "VG-"+randomSecret(24), uuid.NewString()
	ctx := r.Context()
	var location string
	var expiresAt time.Time
	err = transaction(ctx, s.db, func(tx pgx.Tx) error {
		if err := tx.QueryRow(ctx, `SELECT COALESCE(location_id::text,'') FROM devices WHERE id=$1 AND revoked_at IS NULL FOR UPDATE`, id).Scan(&location); errors.Is(err, pgx.ErrNoRows) {
			return missing("Perangkat tidak ditemukan atau sudah dinonaktifkan")
		} else if err != nil {
			return err
		}
		// Stop the old installation from authenticating while keeping the inventory row visible.
		if _, err := tx.Exec(ctx, `UPDATE enrollment_codes SET revoked_at=now() WHERE target_device_id=$1 AND used_count=0 AND revoked_at IS NULL`, id); err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `UPDATE devices SET recovery_pending=true,remote_readiness=NULL WHERE id=$1`, id); err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `UPDATE device_actions SET status='EXPIRED',completed_at=now(),result_message='Pemulihan perangkat dimulai'
			WHERE device_id=$1 AND status IN ('PENDING','DELIVERED')`, id); err != nil {
			return err
		}
		if err := tx.QueryRow(ctx, `INSERT INTO enrollment_codes(id,location_id,code_hash,expires_at,max_uses,created_by,target_device_id)
			VALUES($1,NULLIF($2,'')::uuid,$3,now()+interval '30 minutes',1,$4,$5) RETURNING expires_at`, codeID, location, hashSecret(code), actor.ID, id).
			Scan(&expiresAt); err != nil {
			return err
		}
		return recordAudit(ctx, tx, actor.ID, "DEVICE_RECOVERY_CODE_CREATED", "device", id.String(), nil)
	})
	if err == nil {
		endScreen(id)
		writeJSON(w, 201, M{"id": codeID, "code": code, "locationId": location, "expiresAt": expiresAt.UTC(), "maxUses": 1})
	}
	return err
}

func (s *server) audit(w http.ResponseWriter, r *http.Request, _ user) error {
	return s.listJSON(w, r, `SELECT jsonb_strip_nulls(jsonb_build_object('id',a.id,'actorUsername',u.username,
		'action',a.action,'targetType',a.target_type,'targetId',a.target_id,
		'details',a.details::text,'createdAt',a.created_at)) FROM audit_logs a
		LEFT JOIN users u ON u.id=a.actor_user_id ORDER BY a.created_at DESC,a.id DESC LIMIT 200`)
}

// assignLocation only places a previously unassigned device. Concurrent
// assignments and recovery issuance serialize on the same device row.
func (s *server) assignLocation(w http.ResponseWriter, r *http.Request, actor user) error {
	var in struct {
		LocationID string `json:"locationId"`
	}
	if err := readJSON(w, r, &in); err != nil {
		return err
	}
	id, err := uuid.Parse(r.PathValue("id"))
	if err != nil {
		return invalid("ID perangkat tidak valid")
	}
	location, err := uuid.Parse(in.LocationID)
	if err != nil {
		return invalid("Pilih lokasi yang valid")
	}
	ctx := r.Context()
	err = transaction(ctx, s.db, func(tx pgx.Tx) error {
		var assigned, recovering bool
		err := tx.QueryRow(ctx, `SELECT location_id IS NOT NULL,recovery_pending FROM devices
            WHERE id=$1 AND revoked_at IS NULL FOR UPDATE`, id).Scan(&assigned, &recovering)
		if errors.Is(err, pgx.ErrNoRows) {
			return missing("Perangkat tidak ditemukan")
		}
		if err != nil {
			return err
		}
		if assigned {
			return conflict("Mesin sudah ditempatkan. Segarkan daftar.")
		}
		if recovering {
			return conflict("Selesaikan pemulihan perangkat sebelum penempatan.")
		}
		if _, err := tx.Exec(ctx, "UPDATE devices SET location_id=$2 WHERE id=$1", id, location); err != nil {
			return err
		}
		return recordAudit(ctx, tx, actor.ID, "DEVICE_LOCATION_ASSIGNED", "device", id.String(), M{"locationId": location})
	})
	if err == nil {
		w.WriteHeader(http.StatusNoContent)
	}
	return err
}
