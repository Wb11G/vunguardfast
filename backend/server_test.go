package main

import (
	"bufio"
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"image"
	"image/jpeg"
	"io"
	"mime"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/golang-jwt/jwt/v5"
	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
	"golang.org/x/crypto/bcrypt"
)

func TestValidation(t *testing.T) {
	if validText("a\x00b", 80) || validPassword(strings.Repeat("a", 73)) || validAction("arbitrary") {
		t.Fatal("input di luar batas diterima")
	}
	if roleRank("VIEWER") >= roleRank("OPERATOR") || roleRank("ADMIN") <= roleRank("OPERATOR") {
		t.Fatal("hierarki peran salah")
	}
	intPtr := func(v int) *int { return &v }
	validUfs := storageDiagnostic{
		Source:               "SYSFS_ROOT",
		LifeTimeAUsedPercent: intPtr(100),
		LifeTimeBUsedPercent: intPtr(30),
		PreEOLInfo:           intPtr(2),
		Detail:               "UFS 3.1: A=100% (>100% terlampaui) · B=30% · Pre-EOL=Perhatian (80%+)",
	}
	if !validUfs.valid() {
		t.Fatal("diagnostik penyimpanan UFS valid ditolak")
	}
	validUnavailable := storageDiagnostic{
		Source: "UNAVAILABLE",
		Detail: "Node sysfs eMMC/UFS tidak terbaca tanpa akses root",
	}
	if !validUnavailable.valid() {
		t.Fatal("diagnostik penyimpanan UNAVAILABLE valid ditolak")
	}
	invalidCases := []storageDiagnostic{
		{Source: "SYSFS_ROOT", LifeTimeAUsedPercent: intPtr(15)},
		{Source: "SYSFS_ROOT", LifeTimeBUsedPercent: intPtr(110)},
		{Source: "SYSFS_ROOT", PreEOLInfo: intPtr(4)},
		{Source: "SYSFS_USER", Detail: strings.Repeat("a", 161)},
		{Source: "UNAVAILABLE", PreEOLInfo: intPtr(1)},
	}
	for i, tc := range invalidCases {
		if tc.valid() {
			t.Fatalf("diagnostik penyimpanan tidak valid #%d diterima", i)
		}
	}
	temp := 6.5
	zero := 0
	errCode := 4
	vendingPayload := vendingTelemetryPayload{
		DoorStatus:         "CLOSED",
		TemperatureDisplay: "6.5°C",
		TemperatureC:       &temp,
		CoolerMode:         "COOL",
		Slots: []vendingSlotStatus{
			{SlotNo: 1, BoardStatus: &zero, SuccessCount: 5, FailureCount: 0},
			{SlotNo: 2, BoardStatus: &zero, SuccessCount: 3, FailureCount: 1, LastErrCode: &errCode},
			{SlotNo: 3, BoardStatus: &errCode, SuccessCount: 0, FailureCount: 2, LastErrCode: &errCode},
			{SlotNo: 4, BoardStatus: &zero, SuccessCount: 0, FailureCount: 0},
		},
	}
	if !vendingPayload.valid() {
		t.Fatal("payload telemetri vending valid ditolak")
	}
	if classifySlotHealth(vendingPayload.Slots[0]) != "GREEN" ||
		classifySlotHealth(vendingPayload.Slots[1]) != "YELLOW" ||
		classifySlotHealth(vendingPayload.Slots[2]) != "RED" ||
		classifySlotHealth(vendingPayload.Slots[3]) != "UNKNOWN" {
		t.Fatal("klasifikasi warna indikator jalur salah")
	}
	if _, err := validVendingCommand("TEST_SLOT", map[string]any{"slotNo": float64(12)}); err != nil {
		t.Fatalf("perintah TEST_SLOT valid ditolak: %v", err)
	}
	if _, err := validVendingCommand("SET_COOLER", map[string]any{"targetTempC": float64(30)}); err == nil {
		t.Fatal("targetTempC di luar batas diterima")
	}
	if _, err := validVendingCommand("INVALID_CMD", nil); err == nil {
		t.Fatal("perintah vending tidak dikenal diterima")
	}
}

func TestScreenSessionFollowsViewer(t *testing.T) {
	started := time.Now()
	now := started
	device, id := uuid.New(), uuid.New()
	session := &screenSession{ID: id, RequestUntil: started.Add(screenRequestTTL), Active: true}
	session.renewViewer(now)
	relay := &screenRelay{sessions: map[uuid.UUID]*screenSession{device: session}, now: func() time.Time { return now }}
	for now.Before(started.Add(11 * time.Minute)) {
		now = now.Add(30 * time.Second)
		if err := relay.withSession(device, id, func(s *screenSession, at time.Time) error {
			s.renewViewer(at)
			return nil
		}); err != nil {
			t.Fatalf("session ended after %s while viewer was connected: %v", now.Sub(started), err)
		}
	}
	now = now.Add(screenViewerTTL)
	if err := relay.withSession(device, id, func(*screenSession, time.Time) error { return nil }); err != screenEnded {
		t.Fatalf("session without viewer = %v, want screenEnded", err)
	}
}

func TestFleetPostgres(t *testing.T) {
	if os.Getenv("VENDGUARD_TEST_DATABASE_URL") == "" {
		t.Skip("set VENDGUARD_TEST_DATABASE_URL")
	}
	for _, legacy := range []bool{false, true} {
		name := "fresh"
		if legacy {
			name = "existing_schema"
		}
		t.Run(name, func(t *testing.T) { exerciseFleet(t, legacy) })
	}
}

func exerciseFleet(t *testing.T, legacy bool) {
	t.Helper()
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	cfg, err := pgxpool.ParseConfig(os.Getenv("VENDGUARD_TEST_DATABASE_URL"))
	if err != nil {
		t.Fatal(err)
	}
	adminConn, err := pgxpool.NewWithConfig(ctx, cfg.Copy())
	if err != nil {
		t.Fatal(err)
	}
	defer adminConn.Close()
	schema := pgx.Identifier{"vg_" + strings.ReplaceAll(uuid.NewString(), "-", "")}.Sanitize()
	if _, err = adminConn.Exec(ctx, "CREATE SCHEMA "+schema); err != nil {
		t.Fatal(err)
	}
	defer func() {
		_, err := adminConn.Exec(context.Background(), "DROP SCHEMA "+schema+" CASCADE")
		if err != nil {
			t.Error(err)
		}
	}()
	cfg.ConnConfig.RuntimeParams["search_path"] = schema
	db, err := pgxpool.NewWithConfig(ctx, cfg)
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	c := config{admin: "test-admin", password: "test-admin-password", secret: randomSecret(32), issuer: "test", audience: "test",
		sessionTTL: time.Minute, onlineSeconds: 90, actionSeconds: 120}
	oldAdmin := uuid.NewString()
	oldDevice, oldToken := uuid.New(), randomSecret(32)
	if legacy {
		if _, err = db.Exec(ctx, initialSchema); err != nil {
			t.Fatal(err)
		}
		hash, err := bcrypt.GenerateFromPassword([]byte(c.password), 12)
		if err != nil {
			t.Fatal(err)
		}
		// A leading 2a marker matches the bcrypt format used by the Kotlin service.
		if _, err = db.Exec(ctx, `INSERT INTO users(id,username,role,password_hash) VALUES($1,$2,'ADMIN',$3)`,
			oldAdmin, c.admin, string(hash)); err != nil {
			t.Fatal(err)
		}
		store, location := uuid.New(), uuid.New()
		if _, err = db.Exec(ctx, "INSERT INTO stores(id,code,name) VALUES($1,'OLD','Toko lama')", store); err != nil {
			t.Fatal(err)
		}
		if _, err = db.Exec(ctx, "INSERT INTO locations(id,store_id,code,name) VALUES($1,$2,'OLD','Lokasi lama')", location, store); err != nil {
			t.Fatal(err)
		}
		if _, err = db.Exec(ctx, `INSERT INTO devices(id,installation_id,location_id,name,device_token_hash,allowed_actions)
			VALUES($1,$2,$3,'Kiosk lama',$4,ARRAY['REFRESH_STATUS'])`, oldDevice, uuid.New(), location, hashSecret(oldToken)); err != nil {
			t.Fatal(err)
		}
	}
	for range 2 {
		if err = migrate(ctx, db); err != nil {
			t.Fatal(err)
		}
	}
	if err = bootstrap(ctx, db, c); err != nil {
		t.Fatal(err)
	}
	api := (&server{db: db, cfg: c}).routes()
	req := func(method, path string, body M, token, device string, want int, fastPoll ...bool) map[string]json.RawMessage {
		t.Helper()
		payload, _ := json.Marshal(body)
		r := httptest.NewRequest(method, path, strings.NewReader(string(payload)))
		if token != "" {
			r.Header.Set("Authorization", "Bearer "+token)
		}
		if device != "" {
			r.Header.Set("X-Device-Id", device)
		}
		if len(fastPoll) > 0 && fastPoll[0] {
			r.Header.Set(actionPollHeader, "1")
		}
		if len(fastPoll) > 1 && fastPoll[1] {
			r.Header.Set("X-VendGuard-Remote-Readiness", "1")
			r.Header.Set("X-VendGuard-Recovery", "2")
		}
		w := httptest.NewRecorder()
		api.ServeHTTP(w, r)
		if w.Code != want {
			t.Fatalf("%s %s got %d want %d: %s", method, path, w.Code, want, w.Body.String())
		}
		var result map[string]json.RawMessage
		if w.Body.Len() > 0 && w.Body.Bytes()[0] == '{' {
			if err := json.Unmarshal(w.Body.Bytes(), &result); err != nil {
				t.Fatal(err)
			}
		}
		return result
	}
	field := func(in map[string]json.RawMessage, k string) string {
		t.Helper()
		var value string
		if err := json.Unmarshal(in[k], &value); err != nil {
			t.Fatalf("%s: %v", k, err)
		}
		return value
	}
	login := req("POST", "/api/v1/auth/login", M{"username": c.admin, "password": c.password}, "", "", 200)
	token := field(login, "token")
	if legacy {
		old, err := jwt.NewWithClaims(jwt.SigningMethodHS256, jwt.MapClaims{"sub": oldAdmin, "iss": c.issuer,
			"aud": c.audience, "exp": time.Now().Add(time.Minute).Unix(), "role": "ADMIN"}).SignedString([]byte(c.secret))
		if err != nil {
			t.Fatal(err)
		}
		if field(req("GET", "/api/v1/me", nil, old, "", 200), "id") != oldAdmin {
			t.Fatal("ID admin lama berubah")
		}
	}
	req("GET", "/api/v1/stores", nil, token, "", 200)
	store := field(req("POST", "/api/v1/stores", M{"name": "Toko Uji", "code": "TEST"}, token, "", 201), "id")
	location := field(req("POST", "/api/v1/locations", M{"storeId": store, "name": "Lobi", "code": "LOBBY"}, token, "", 201), "id")
	req("GET", "/api/v1/locations?storeId="+store, nil, token, "", 200)
	code := field(req("POST", "/api/v1/enrollment-codes", M{"locationId": location,
		"expiresAt": time.Now().Add(time.Minute).UTC()}, token, "", 201), "code")
	meta := M{"sdkVersion": "2.0.0", "androidVersion": "13", "model": "Demo", "allowedActions": []string{"REFRESH_STATUS"}}
	enrollment := M{"enrollmentCode": code, "profile": M{"name": "Kiosk", "installationId": uuid.NewString()}}
	for k, v := range meta {
		enrollment[k] = v
	}
	device := req("POST", "/api/v1/device/enroll", enrollment, "", "", 201)
	req("POST", "/api/v1/device/enroll", enrollment, "", "", 401)
	did, key := field(device, "deviceId"), field(device, "deviceToken")
	meta["telemetry"] = M{"memoryFreeBytes": 100, "memoryTotalBytes": 200, "storageFreeBytes": 200,
		"storageTotalBytes": 300, "batteryTemperatureC": 34.1, "batteryLevelPercent": 80, "charging": true}
	if legacy {
		req("POST", "/api/v1/device/heartbeat", meta, oldToken, oldDevice.String(), 200)
		oldDetail := req("GET", "/api/v1/devices/"+oldDevice.String(), nil, token, "", 200)
		if field(oldDetail, "name") != "Kiosk lama" || string(oldDetail["online"]) != "true" {
			t.Fatal("perangkat lama gagal kembali online")
		}
	}
	req("POST", "/api/v1/device/heartbeat", meta, key, did, 200)
	meta["allowedActions"] = []string{"REFRESH_STATUS", "OPEN_MAINTENANCE"}
	req("POST", "/api/v1/device/heartbeat", meta, key, did, 200)
	req("POST", "/api/v1/users", M{"username": "viewer", "password": "temporary-test", "role": "VIEWER"}, token, "", 201)
	viewer := field(req("POST", "/api/v1/auth/login", M{"username": "viewer", "password": "temporary-test"}, "", "", 200), "token")
	screenPath := "/api/v1/devices/" + did + "/screen"
	req("POST", screenPath, nil, viewer, "", 403)
	req("POST", screenPath, M{"quality": 999}, token, "", 400)
	screenStart := req("POST", screenPath, M{"quality": 1080}, token, "", 201)
	screenID := field(screenStart, "id")
	if string(screenStart["quality"]) != "1080" {
		t.Fatal("kualitas layar tidak tersimpan")
	}
	webScreen := screenPath + "/" + screenID
	deviceScreen := "/api/v1/device/screen/" + screenID
	req("POST", "/api/v1/users", M{"username": "operator", "password": "temporary-test", "role": "OPERATOR"}, token, "", 201)
	other := field(req("POST", "/api/v1/auth/login", M{"username": "operator", "password": "temporary-test"}, "", "", 200), "token")
	req("GET", webScreen, nil, other, "", 404)
	req("GET", webScreen+"/frame", nil, viewer, "", 403)
	req("POST", screenPath, nil, other, "", 409)
	req("GET", "/api/v1/device/screen/request", nil, "wrong-token", did, 401)
	if pending := req("GET", "/api/v1/device/screen/request", nil, key, did, 200); field(pending, "id") != screenID || field(pending, "operator") != c.admin || pending["quality"] != nil {
		t.Fatal("permintaan layar lama tidak kompatibel")
	}
	if pending := req("GET", "/api/v1/device/screen/request?quality=1", nil, key, did, 200); field(pending, "id") != screenID || field(pending, "operator") != c.admin || string(pending["quality"]) != "1080" {
		t.Fatal("permintaan layar tidak cocok")
	}
	if status := req("GET", webScreen, nil, token, "", 200); field(status, "state") != "PENDING" {
		t.Fatal("sesi harus menunggu perangkat")
	}
	req("POST", deviceScreen+"/frame", nil, key, did, 409)
	req("POST", deviceScreen+"/start?path=1", nil, key, did, 204)
	req("GET", webScreen+"/frame", nil, token, "", 204)
	var jpegBody bytes.Buffer
	if err := jpeg.Encode(&jpegBody, image.NewRGBA(image.Rect(0, 0, 5, 5)), nil); err != nil {
		t.Fatal(err)
	}
	upload := httptest.NewRequest("POST", deviceScreen+"/frame", bytes.NewReader(jpegBody.Bytes()))
	upload.Header.Set("X-Device-Id", did)
	upload.Header.Set("Authorization", "Bearer "+key)
	upload.Header.Set("Content-Type", "image/jpeg")
	w := httptest.NewRecorder()
	api.ServeHTTP(w, upload)
	if w.Code != 204 {
		t.Fatalf("unggah gambar: %d, %s", w.Code, w.Body.String())
	}
	streamServer := httptest.NewServer(api)
	streamCtx, streamCancel := context.WithTimeout(context.Background(), 3*time.Second)
	streamRequest, err := http.NewRequestWithContext(streamCtx, "GET", streamServer.URL+webScreen+"/stream", nil)
	if err != nil {
		t.Fatal(err)
	}
	streamRequest.Header.Set("Authorization", "Bearer "+token)
	streamResponse, err := streamServer.Client().Do(streamRequest)
	if err != nil {
		t.Fatal(err)
	}
	if streamResponse.StatusCode != 200 {
		t.Fatalf("stream layar: %d", streamResponse.StatusCode)
	}
	_, params, err := mime.ParseMediaType(streamResponse.Header.Get("Content-Type"))
	if err != nil || params["boundary"] != "vendguardframe" {
		t.Fatal("boundary stream tidak valid")
	}
	streamReader := multipart.NewReader(streamResponse.Body, params["boundary"])
	part, err := streamReader.NextPart()
	if err != nil {
		t.Fatal(err)
	}
	streamFrame := make([]byte, jpegBody.Len())
	if _, err := io.ReadFull(part, streamFrame); err != nil || !bytes.Equal(streamFrame, jpegBody.Bytes()) {
		t.Fatal("frame pertama tidak diterima melalui stream")
	}
	time.Sleep(120 * time.Millisecond)
	secondUpload := httptest.NewRequest("POST", deviceScreen+"/frame", bytes.NewReader(jpegBody.Bytes()))
	secondUpload.Header.Set("X-Device-Id", did)
	secondUpload.Header.Set("Authorization", "Bearer "+key)
	secondUpload.Header.Set("Content-Type", "image/jpeg")
	secondResult := httptest.NewRecorder()
	api.ServeHTTP(secondResult, secondUpload)
	if secondResult.Code != 204 {
		t.Fatalf("unggah frame kedua: %d", secondResult.Code)
	}
	part, err = streamReader.NextPart()
	if err != nil {
		t.Fatal(err)
	}
	if _, err := io.ReadFull(part, streamFrame); err != nil || !bytes.Equal(streamFrame, jpegBody.Bytes()) {
		t.Fatal("frame kedua tidak diterima melalui stream")
	}
	streamResponse.Body.Close()
	streamCancel()
	streamServer.Close()
	if status := req("GET", webScreen, nil, token, "", 200); field(status, "state") != "ACTIVE" || string(status["sequence"]) != "2" {
		t.Fatal("gambar aktif belum diumumkan")
	}
	download := httptest.NewRequest("GET", webScreen+"/frame", nil)
	download.Header.Set("Authorization", "Bearer "+token)
	w = httptest.NewRecorder()
	api.ServeHTTP(w, download)
	if w.Code != 200 || w.Header().Get("Cache-Control") != "no-store" || !bytes.Equal(w.Body.Bytes(), jpegBody.Bytes()) {
		t.Fatalf("pengambilan JPEG: %d, header %v", w.Code, w.Header())
	}
	input := M{"kind": "tap", "x": 0.5, "y": 0.5, "endX": 0.5, "endY": 0.5, "durationMs": 60}
	req("POST", webScreen+"/input", input, viewer, "", 403)
	req("POST", webScreen+"/input", input, other, "", 404)
	req("POST", webScreen+"/input", M{"kind": "tap", "x": 2.0, "y": 0.5, "endX": 0.5, "endY": 0.5}, token, "", 400)
	req("POST", webScreen+"/input", input, token, "", 202)
	req("GET", deviceScreen+"/input", nil, "wrong-token", did, 401)
	if received := req("GET", deviceScreen+"/input", nil, key, did, 200); field(received, "kind") != "tap" {
		t.Fatal("input layar tidak terkirim")
	}
	req("GET", deviceScreen+"/input", nil, key, did, 204)
	drag := M{"kind": "swipe", "x": 0.2, "y": 0.3, "endX": 0.7, "endY": 0.8, "durationMs": 500}
	drag["points"] = []M{{"x": -0.1, "y": 0.4}}
	req("POST", webScreen+"/input", drag, token, "", 400)
	drag["points"] = make([]M, 33)
	req("POST", webScreen+"/input", drag, token, "", 400)
	drag["points"] = []M{{"x": 0.5, "y": 0.4}}
	req("POST", webScreen+"/input", drag, viewer, "", 403)
	req("POST", webScreen+"/input", drag, token, "", 202)
	pathInput := req("GET", deviceScreen+"/input", nil, key, did, 200)
	if !strings.Contains(string(pathInput["points"]), "0.5") {
		t.Fatal("missing drag path")
	}
	longPoll := httptest.NewRequest("GET", deviceScreen+"/input?wait=1", nil)
	longPoll.Header.Set("Authorization", "Bearer "+key)
	longPoll.Header.Set("X-Device-Id", did)
	inputResult := make(chan *httptest.ResponseRecorder, 1)
	go func() {
		recorder := httptest.NewRecorder()
		api.ServeHTTP(recorder, longPoll)
		inputResult <- recorder
	}()
	req("POST", webScreen+"/input", input, token, "", 202)
	select {
	case result := <-inputResult:
		if result.Code != 200 || !strings.Contains(result.Body.String(), "tap") {
			t.Fatalf("long poll input: %d, %s", result.Code, result.Body.String())
		}
	case <-time.After(2 * screenInputWait):
		t.Fatal("long poll tidak menerima input")
	}
	req("POST", webScreen+"/input", M{"kind": "key", "key": "SHELL"}, token, "", 400)
	req("POST", webScreen+"/input", M{"kind": "key", "key": "HOME", "x": 0.5}, token, "", 400)
	req("POST", webScreen+"/input", M{"kind": "key", "key": "HOME"}, token, "", 202)
	if received := req("GET", deviceScreen+"/input", nil, key, did, 200); field(received, "key") != "HOME" {
		t.Fatal("tombol perangkat tidak terkirim")
	}
	inputServer := httptest.NewServer(api)
	defer inputServer.Close()
	inputCtx, cancelInput := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancelInput()
	inputStreamRequest, err := http.NewRequestWithContext(inputCtx, "GET", inputServer.URL+deviceScreen+"/input/stream", nil)
	if err != nil {
		t.Fatal(err)
	}
	inputStreamRequest.Header.Set("Authorization", "Bearer "+key)
	inputStreamRequest.Header.Set("X-Device-Id", did)
	req("GET", deviceScreen+"/input/stream", nil, "wrong-token", did, 401)
	inputStream, err := inputServer.Client().Do(inputStreamRequest)
	if err != nil {
		t.Fatal(err)
	}
	defer inputStream.Body.Close()
	if inputStream.StatusCode != 200 || !strings.HasPrefix(inputStream.Header.Get("Content-Type"), "text/event-stream") {
		t.Fatalf("stream input tidak aktif: %d, %s", inputStream.StatusCode, inputStream.Header.Get("Content-Type"))
	}
	req("GET", deviceScreen+"/input/stream", nil, key, did, 409)
	inputStreamReader := bufio.NewReader(inputStream.Body)
	for _, want := range []string{": connected\n", "\n"} {
		if line, err := inputStreamReader.ReadString('\n'); err != nil || line != want {
			t.Fatalf("pembuka SSE: %q, %v", line, err)
		}
	}
	req("POST", webScreen+"/input", input, token, "", 202)
	line, err := inputStreamReader.ReadString('\n')
	if err != nil || !strings.HasPrefix(line, "data: ") || !strings.Contains(line, `"kind":"tap"`) {
		t.Fatalf("input SSE tidak diterima: %q, %v", line, err)
	}
	if _, err := inputStreamReader.ReadString('\n'); err != nil {
		t.Fatal(err)
	}
	req("POST", webScreen+"/input", M{"kind": "touch", "action": "bad", "x": 0.5, "y": 0.5}, token, "", 400)
	req("POST", webScreen+"/input", M{"kind": "keycode", "keyCode": "KEYCODE_BAD"}, token, "", 400)
	req("POST", webScreen+"/input", M{"kind": "text", "text": ""}, token, "", 400)
	req("POST", webScreen+"/input", M{"kind": "touch", "action": "down", "x": 0.4, "y": 0.5}, token, "", 202)
	if touchLine, err := inputStreamReader.ReadString('\n'); err != nil || !strings.Contains(touchLine, `"kind":"touch"`) {
		t.Fatalf("touch SSE tidak diterima: %q, %v", touchLine, err)
	}
	if _, err := inputStreamReader.ReadString('\n'); err != nil {
		t.Fatal(err)
	}
	req("POST", webScreen+"/input", M{"kind": "text", "text": "rahasia-123"}, token, "", 202)
	if textLine, err := inputStreamReader.ReadString('\n'); err != nil || !strings.Contains(textLine, `"text":"rahasia-123"`) {
		t.Fatalf("text SSE tidak diterima: %q, %v", textLine, err)
	}
	if _, err := inputStreamReader.ReadString('\n'); err != nil {
		t.Fatal(err)
	}
	req("POST", webScreen+"/input", M{"kind": "keycode", "keyCode": "KEYCODE_ENTER"}, token, "", 202)
	if keyLine, err := inputStreamReader.ReadString('\n'); err != nil || !strings.Contains(keyLine, `"keyCode":"KEYCODE_ENTER"`) {
		t.Fatalf("keycode SSE tidak diterima: %q, %v", keyLine, err)
	}
	if _, err := inputStreamReader.ReadString('\n'); err != nil {
		t.Fatal(err)
	}
	var leaked int
	if err := db.QueryRow(ctx, "SELECT count(*) FROM audit_logs WHERE details::text LIKE '%rahasia-123%'").Scan(&leaked); err != nil || leaked != 0 {
		t.Fatalf("teks input tidak boleh masuk audit_logs: %d, %v", leaked, err)
	}
	req("POST", webScreen+"/stop", nil, token, "", 204)
	if tail, err := io.ReadAll(inputStreamReader); err != nil || string(tail) != "" {
		t.Fatalf("stream SSE tidak selesai saat stop: %q, %v", tail, err)
	}
	req("GET", webScreen+"/frame", nil, token, "", 410)
	req("GET", deviceScreen+"/input", nil, key, did, 410)
	req("POST", deviceScreen+"/stop", nil, key, did, 204)
	req("POST", screenPath, M{"codec": "invalid"}, token, "", 400)
	req("POST", screenPath, M{"codec": "h264", "fps": 59}, token, "", 400)
	videoSession := req("POST", screenPath, M{"quality": 720, "codec": "h264", "fps": 60}, token, "", 201)
	videoID := field(videoSession, "id")
	videoWeb := screenPath + "/" + videoID
	videoDevice := "/api/v1/device/screen/" + videoID
	if pending := req("GET", "/api/v1/device/screen/request?quality=1&video=1", nil, key, did, 200); field(pending, "codec") != "h264" || string(pending["fps"]) != "60" {
		t.Fatal("profil video tidak diterima perangkat")
	}
	req("POST", videoDevice+"/start", M{"codec": "h264"}, key, did, 204)
	videoServer := httptest.NewUnstartedServer(api)
	videoServer.Config.WriteTimeout = 500 * time.Millisecond
	videoServer.Start()
	defer videoServer.Close()
	videoCtx, videoCancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer videoCancel()
	videoRequest, _ := http.NewRequestWithContext(videoCtx, "GET", videoServer.URL+videoWeb+"/h264", nil)
	videoRequest.Header.Set("Authorization", "Bearer "+token)
	videoResponse, err := videoServer.Client().Do(videoRequest)
	if err != nil {
		t.Fatal(err)
	}
	if videoResponse.StatusCode != 200 || videoResponse.Header.Get("Content-Type") != "application/octet-stream" {
		t.Fatalf("stream H.264: %d", videoResponse.StatusCode)
	}
	defer videoResponse.Body.Close()
	nal := []byte{0, 0, 0, 1, 0x65, 1, 2, 3}
	packet := make([]byte, 5+len(nal))
	binary.BigEndian.PutUint32(packet[:4], uint32(len(nal)))
	packet[4] = 1
	copy(packet[5:], nal)
	deltaNAL := []byte{0, 0, 0, 1, 0x41, 4, 5}
	deltaPacket := make([]byte, 5+len(deltaNAL))
	binary.BigEndian.PutUint32(deltaPacket[:4], uint32(len(deltaNAL)))
	copy(deltaPacket[5:], deltaNAL)
	// Send the first video only after the HTTP server's normal write timeout.
	time.Sleep(600 * time.Millisecond)
	videoBody := bytes.Join([][]byte{packet, make([]byte, 5), deltaPacket}, nil)
	videoUpload := httptest.NewRequest("POST", videoDevice+"/h264?keepalive=1", bytes.NewReader(videoBody))
	videoUpload.Header.Set("X-Device-Id", did)
	videoUpload.Header.Set("Authorization", "Bearer "+key)
	videoUpload.Header.Set("Content-Type", "application/octet-stream")
	videoResult := httptest.NewRecorder()
	api.ServeHTTP(videoResult, videoUpload)
	if videoResult.Code != 204 {
		t.Fatalf("unggah H.264: %d, %s", videoResult.Code, videoResult.Body.String())
	}
	got := make([]byte, len(packet))
	if _, err := io.ReadFull(videoResponse.Body, got); err != nil || !bytes.Equal(got, packet) {
		t.Fatal("paket H.264 tidak diteruskan utuh")
	}
	gotDelta := make([]byte, len(deltaPacket))
	if _, err := io.ReadFull(videoResponse.Body, gotDelta); err != nil || !bytes.Equal(gotDelta, deltaPacket) {
		t.Fatal("paket delta H.264 tidak diteruskan dalam koneksi yang sama")
	}
	if status := req("GET", videoWeb, nil, token, "", 200); field(status, "codec") != "h264" || string(status["sequence"]) != "2" {
		t.Fatal("status video tidak sesuai")
	}
	videoResponse.Body.Close()
	videoCancel()

	// A returning browser gets a decodable initial packet without any new Android frames.
	reconnectCtx, stopReconnect := context.WithTimeout(context.Background(), 3*time.Second)
	defer stopReconnect()
	for {
		reconnect, err := http.NewRequestWithContext(reconnectCtx, "GET", videoServer.URL+videoWeb+"/h264", nil)
		if err != nil {
			t.Fatal(err)
		}
		reconnect.Header.Set("Authorization", "Bearer "+token)
		reply, err := videoServer.Client().Do(reconnect)
		if err != nil {
			t.Fatal(err)
		}
		if reply.StatusCode == http.StatusConflict {
			reply.Body.Close()
			time.Sleep(20 * time.Millisecond)
			continue
		}
		cached := make([]byte, len(packet))
		_, err = io.ReadFull(reply.Body, cached)
		reply.Body.Close()
		if reply.StatusCode != http.StatusOK || err != nil || !bytes.Equal(packet, cached) {
			t.Fatalf("reconnect without new Android frames: status %d, read %v", reply.StatusCode, err)
		}
		break
	}
	req("POST", videoWeb+"/stop", nil, token, "", 204)
	consentID := field(req("POST", screenPath, M{"androidConsent": true}, token, "", 201), "id")
	consentWeb := screenPath + "/" + consentID
	consentDevice := "/api/v1/device/screen/" + consentID
	req("GET", "/api/v1/device/screen/request", nil, key, did, 204)
	pendingConsent := req("GET", "/api/v1/device/screen/request?androidConsent=1", nil, key, did, 200)
	if string(pendingConsent["androidConsent"]) != "true" {
		t.Fatal("missing Android consent mode")
	}
	req("POST", consentDevice+"/start", nil, key, did, 409)
	req("POST", consentDevice+"/start?source=mediaProjection", nil, key, did, 204)
	consentUpload := httptest.NewRequest("POST", consentDevice+"/frame", bytes.NewReader(jpegBody.Bytes()))
	consentUpload.Header.Set("Authorization", "Bearer "+key)
	consentUpload.Header.Set("X-Device-Id", did)
	consentUpload.Header.Set("Content-Type", "image/jpeg")
	consentFrame := httptest.NewRecorder()
	api.ServeHTTP(consentFrame, consentUpload)
	if consentFrame.Code != 204 {
		t.Fatalf("Android consent frame: %d", consentFrame.Code)
	}
	req("POST", consentWeb+"/input", input, token, "", 409)
	req("POST", consentWeb+"/stop", nil, token, "", 204)
	controlID := field(req("POST", screenPath, M{"androidConsent": true, "androidControl": true}, token, "", 201), "id")
	controlDev := "/api/v1/device/screen/" + controlID
	controlWeb := screenPath + "/" + controlID
	req("POST", controlDev+"/start?source=mediaProjection", nil, key, did, 409)
	req("POST", controlDev+"/start?source=mediaProjection&touchReady=1", nil, key, did, 204)
	controlUpload := httptest.NewRequest("POST", controlDev+"/frame", bytes.NewReader(jpegBody.Bytes()))
	controlUpload.Header.Set("Authorization", "Bearer "+key)
	controlUpload.Header.Set("X-Device-Id", did)
	controlUpload.Header.Set("Content-Type", "image/jpeg")
	controlFrame := httptest.NewRecorder()
	api.ServeHTTP(controlFrame, controlUpload)
	if controlFrame.Code != 204 {
		t.Fatalf("Android control frame: %d", controlFrame.Code)
	}
	req("POST", controlWeb+"/input", input, token, "", 202)
	req("GET", controlDev+"/input", nil, key, did, 200)
	req("POST", controlWeb+"/input", M{"kind": "key", "key": "HOME"}, token, "", 409)
	req("POST", controlWeb+"/stop", nil, token, "", 204)
	path := "/api/v1/devices/" + did + "/actions"
	req("POST", path, M{"type": "REFRESH_STATUS"}, viewer, "", 403)
	req("POST", path, M{"type": "OPEN_MAINTENANCE"}, token, "", 409)
	action := field(req("POST", path, M{"type": "REFRESH_STATUS"}, token, "", 202), "id")
	resultPath := "/api/v1/device/actions/" + action + "/result"
	req("POST", resultPath, M{"success": true, "message": "berhasil"}, key, did, 409)
	received := req("POST", "/api/v1/device/heartbeat", meta, key, did, 200)
	var delivered map[string]json.RawMessage
	if err := json.Unmarshal(received["action"], &delivered); err != nil {
		t.Fatal(err)
	}
	if field(delivered, "id") != action {
		t.Fatal("ID aksi tidak cocok")
	}
	req("POST", resultPath, M{"success": true, "message": "berhasil"}, key, did, 204)
	req("GET", "/api/v1/devices", nil, viewer, "", 200)
	detail := req("GET", "/api/v1/devices/"+did, nil, viewer, "", 200)
	if string(detail["online"]) != "true" || !strings.Contains(string(detail["lastAction"]), "SUCCEEDED") {
		t.Fatal("status perangkat atau hasil aksi salah")
	}
	req("GET", "/api/v1/audit", nil, token, "", 200)
	var count int
	if err := db.QueryRow(ctx, "SELECT count(*) FROM audit_logs WHERE action='DEVICE_ACTION_RESULT'").Scan(&count); err != nil || count != 1 {
		t.Fatalf("audit hasil aksi: %d, %v", count, err)
	}
	if err := db.QueryRow(ctx, "SELECT count(*) FROM audit_logs WHERE action IN ('SCREEN_REQUESTED','SCREEN_STARTED','SCREEN_STOPPED')").Scan(&count); err != nil || count != 12 {
		t.Fatalf("audit sesi layar: %d, %v", count, err)
	}
	req("POST", path, M{"type": "KIOSK_HOME"}, token, "", 409)
	pollPath := "/api/v1/device/actions/poll"
	req("POST", pollPath, nil, "wrong-token", did, 401)
	req("POST", pollPath, nil, key, did, 204)
	meta["allowedActions"] = []string{"REFRESH_STATUS", "OPEN_MAINTENANCE", "KIOSK_HOME", "KIOSK_BACK", "KIOSK_DIAGNOSTICS"}
	req("POST", "/api/v1/device/heartbeat", meta, "wrong-token", did, 401)
	req("POST", path, M{"type": "KIOSK_HOME"}, token, "", 409)
	if reply := req("POST", "/api/v1/device/heartbeat", meta, key, did, 200); reply["nextActionPollSeconds"] != nil {
		t.Fatal("respons lama berubah tanpa negosiasi")
	}
	if reply := req("POST", "/api/v1/device/heartbeat", meta, key, did, 200, true); string(reply["nextActionPollSeconds"]) != "2" {
		t.Fatal("interval polling cepat tidak diiklankan")
	}
	req("POST", path, M{"type": "KIOSK_HOME"}, viewer, "", 403)
	req("POST", path, M{"type": "OPEN_MAINTENANCE"}, token, "", 409)
	for _, name := range kioskNavigationActions {
		id := field(req("POST", path, M{"type": name}, other, "", 202), "id")
		next := req("POST", pollPath, nil, key, did, 200)
		if field(next, "type") != name || field(next, "id") != id {
			t.Fatalf("navigasi %s tidak diteruskan", name)
		}
		req("POST", pollPath, nil, key, did, 204)
		if reply := req("POST", "/api/v1/device/heartbeat", meta, key, did, 200, true); reply["action"] != nil {
			t.Fatal("heartbeat mengirim ulang perintah yang diambil melalui poll")
		}
		req("POST", "/api/v1/device/actions/"+id+"/result", M{"success": true, "message": "navigasi berhasil"}, key, did, 204)
	}
	pendingAction := field(req("POST", path, M{"type": "KIOSK_BACK"}, token, "", 202), "id")
	meta["allowedActions"] = []string{"REFRESH_STATUS"}
	if reply := req("POST", "/api/v1/device/heartbeat", meta, key, did, 200); reply["action"] != nil {
		t.Fatal("perintah navigasi dikirim setelah dinonaktifkan")
	}
	if err := db.QueryRow(ctx, "SELECT count(*) FROM device_actions WHERE id=$1 AND status='FAILED'", pendingAction).Scan(&count); err != nil || count != 1 {
		t.Fatalf("perintah navigasi tidak dibatalkan: %d, %v", count, err)
	}
	req("POST", path, M{"type": "KIOSK_BACK"}, token, "", 409)
	req("POST", path, M{"type": "REFRESH_STATUS"}, token, "", 202)
	req("POST", pollPath, nil, key, did, 204)
	if reply := req("POST", "/api/v1/device/heartbeat", meta, key, did, 200, true); reply["nextActionPollSeconds"] != nil || reply["action"] == nil {
		t.Fatal("heartbeat fallback tidak mengirim aksi atau tetap menawarkan polling cepat setelah dicabut")
	}
	exerciseScrcpy(t, &server{db: db, cfg: c}, did, token, other, viewer)

	meta["remoteReadiness"] = M{"apiLevel": 23}
	req("POST", "/api/v1/device/heartbeat", meta, key, did, 400)
	meta["remoteReadiness"] = M{"apiLevel": 33, "monitorRunning": true}
	req("POST", "/api/v1/device/heartbeat", meta, key, did, 200)
	detail = req("GET", "/api/v1/devices/"+did, nil, viewer, "", 200)
	var readiness remoteReadiness
	if err := json.Unmarshal(detail["remoteReadiness"], &readiness); err != nil || !readiness.MonitorRunning || readiness.APILevel != 33 {
		t.Fatalf("kesiapan remote tidak terbaca: %+v, %v", readiness, err)
	}
	for _, bad := range []M{{"apiLevel": 33, "captureTier": "FAKE"}, {"apiLevel": 33, "uptimeSeconds": -1},
		{"apiLevel": 33, "hostView": "unknown"}, {"apiLevel": 33, "pollAgeSeconds": 22, "uptimeSeconds": 2}} {
		meta["remoteReadiness"] = bad
		req("POST", "/api/v1/device/heartbeat", meta, key, did, 400)
	}
	for _, tier := range []string{"PRIVILEGED_ROOT", "AUTO_CONSENT"} {
		meta["remoteReadiness"] = M{"apiLevel": 33, "captureTier": tier, "monitorRunning": true}
		req("POST", "/api/v1/device/heartbeat", meta, key, did, 200)
	}
	meta["remoteReadiness"] = M{"apiLevel": 33, "captureTier": "ANDROID_CONSENT", "homeSelected": true,
		"screenInteractive": true, "monitorRunning": true, "pollAgeSeconds": 0, "uptimeSeconds": 10,
		"touchReady": false, "requestNotifications": true, "sessionNotifications": true, "hostView": "HOME"}
	if reply := req("POST", "/api/v1/device/heartbeat", meta, key, did, 200); reply["supportsRecoveryV2"] != nil {
		t.Fatal("old clients must not receive the new capability")
	}
	replyV2 := req("POST", "/api/v1/device/heartbeat", meta, key, did, 200, true, true)
	if string(replyV2["supportsRecoveryV2"]) != "true" {
		t.Fatal("missing recovery negotiation")
	}
	detail = req("GET", "/api/v1/devices/"+did, nil, viewer, "", 200)
	if err := json.Unmarshal(detail["remoteReadiness"], &readiness); err != nil ||
		readiness.HomeSelected == nil || !*readiness.HomeSelected || readiness.TouchReady == nil || *readiness.TouchReady ||
		readiness.PollAgeSeconds == nil || *readiness.PollAgeSeconds != 0 || readiness.HasRoot != nil || readiness.HostView != "HOME" {
		t.Fatalf("invalid readiness v2: %+v %v", readiness, err)
	}
	recoveryPath := "/api/v1/devices/" + did + "/recovery-code"
	req("POST", recoveryPath, M{}, other, "", 403)
	recoveryScreenID := field(req("POST", screenPath, nil, token, "", 201), "id")
	firstRecovery := field(req("POST", recoveryPath, M{}, token, "", 201), "code")
	secondRecovery := field(req("POST", recoveryPath, M{}, token, "", 201), "code")
	req("GET", screenPath+"/"+recoveryScreenID, nil, token, "", 404)
	req("GET", "/api/v1/device/screen/request", nil, key, did, 401)
	req("POST", "/api/v1/device/heartbeat", meta, key, did, 401)
	enrollment["profile"] = M{"name": "Kiosk", "installationId": uuid.NewString()}
	enrollment["enrollmentCode"] = firstRecovery
	req("POST", "/api/v1/device/enroll", enrollment, "", "", 401)
	enrollment["enrollmentCode"] = secondRecovery
	recovered := req("POST", "/api/v1/device/enroll", enrollment, "", "", 201)
	if field(recovered, "deviceId") != did || field(recovered, "locationId") != location || field(recovered, "deviceToken") == key {
		t.Fatal("pemulihan harus mempertahankan perangkat dan lokasi serta mengganti token")
	}
	req("POST", "/api/v1/device/enroll", enrollment, "", "", 401)
	req("POST", "/api/v1/device/heartbeat", meta, field(recovered, "deviceToken"), did, 200)
	req("POST", "/api/v1/device/heartbeat", meta, key, did, 401)

	// A stock unit can be enrolled, recovered and monitored before placement.
	expires := time.Now().Add(time.Hour).UTC()
	setupCodePath := "/api/v1/enrollment-codes"
	setup := M{"unassigned": true, "expiresAt": expires}
	req("POST", setupCodePath, M{"expiresAt": expires}, token, "", 400)
	req("POST", setupCodePath, M{"unassigned": true, "locationId": location, "expiresAt": expires}, token, "", 400)
	req("POST", setupCodePath, M{"unassigned": true, "maxUses": 2, "expiresAt": expires}, token, "", 400)
	req("POST", setupCodePath, setup, other, "", 403)
	initial := req("POST", setupCodePath, setup, token, "", 201)
	enrollment["enrollmentCode"] = field(initial, "code")
	enrollment["profile"] = M{"name": "Unit stok", "installationId": uuid.NewString()}
	unit := req("POST", "/api/v1/device/enroll", enrollment, "", "", 201)
	uid, ukey := field(unit, "deviceId"), field(unit, "deviceToken")
	if field(unit, "locationId") != "" {
		t.Fatal("setup awal harus mengirim string kosong ke SDK")
	}
	req("POST", "/api/v1/device/enroll", enrollment, "", "", 401)
	unitPath := "/api/v1/devices/" + uid
	if field(req("GET", unitPath, nil, viewer, "", 200), "storeId") != "" {
		t.Fatal("toko tidak boleh diisi saat setup")
	}
	req("POST", "/api/v1/device/heartbeat", meta, ukey, uid, 200)
	place := M{"locationId": location}
	assign := unitPath + "/location"
	req("POST", assign, place, viewer, "", 403)
	req("POST", assign, place, other, "", 403)
	req("POST", assign, M{"locationId": "unknown"}, token, "", 400)
	req("POST", assign, M{"locationId": uuid.NewString()}, token, "", 404)
	recovery := req("POST", unitPath+"/recovery-code", M{}, token, "", 201)
	req("POST", assign, place, token, "", 409)
	enrollment["enrollmentCode"] = field(recovery, "code")
	enrollment["profile"] = M{"name": "Unit stok", "installationId": uuid.NewString()}
	restored := req("POST", "/api/v1/device/enroll", enrollment, "", "", 201)
	if field(restored, "deviceId") != uid || field(restored, "locationId") != "" {
		t.Fatal("pemulihan unit stok gagal")
	}
	ukey = field(restored, "deviceToken")
	req("POST", "/api/v1/device/diagnostics/storage", M{"source": "SYSFS_USER", "preEolInfo": 2, "lifeTimeAUsedPercent": 70}, ukey, uid, 204)
	req("POST", assign, place, token, "", 204)
	req("POST", assign, place, token, "", 409)
	req("POST", "/api/v1/device/heartbeat", meta, ukey, uid, 200)
	placed := req("GET", unitPath, nil, viewer, "", 200)
	var storage storageDiagnostic
	if field(placed, "storeId") != store || field(placed, "locationId") != location ||
		json.Unmarshal(placed["storageDiagnostic"], &storage) != nil || storage.PreEOLInfo == nil || *storage.PreEOLInfo != 2 {
		t.Fatal("lokasi atau diagnostik mesin hilang setelah penempatan")
	}
	if err := db.QueryRow(ctx, `SELECT count(*) FROM audit_logs WHERE action='DEVICE_LOCATION_ASSIGNED' AND target_id=$1`, uid).Scan(&count); err != nil || count != 1 {
		t.Fatalf("audit penempatan: %d, %v", count, err)
	}
	req("DELETE", unitPath, nil, viewer, "", 403)
	req("POST", unitPath+"/type", M{"deviceType": "KIOSK"}, viewer, "", 403)
	req("POST", unitPath+"/type", M{"deviceType": "UNKNOWN"}, token, "", 400)
	req("POST", unitPath+"/type", M{"deviceType": "VENDING"}, token, "", 204)
	if field(req("GET", unitPath, nil, viewer, "", 200), "deviceType") != "VENDING" {
		t.Fatal("tipe vending tidak tersimpan")
	}
	req("POST", unitPath+"/type", M{"deviceType": "KIOSK"}, token, "", 204)
	if field(req("GET", unitPath, nil, viewer, "", 200), "deviceType") != "KIOSK" {
		t.Fatal("tipe kiosk tidak tersimpan")
	}
	checkupPath := "/api/v1/device/diagnostics/checkup"
	report := M{"reportId": uuid.NewString(), "results": []M{
		{"test": "DISPLAY", "status": "PASSED"}, {"test": "TOUCH", "status": "FAILED"},
		{"test": "BATTERY_DRAIN", "status": "UNAVAILABLE"},
	}}
	req("POST", checkupPath, report, "wrong-token", uid, 401)
	req("POST", checkupPath, M{"reportId": uuid.NewString(), "results": []M{{"test": "TOUCH", "status": "INVALID"}}}, ukey, uid, 400)
	req("POST", checkupPath, M{"reportId": uuid.NewString(), "results": []M{{"test": "TOUCH", "status": "PASSED"}, {"test": "TOUCH", "status": "FAILED"}}}, ukey, uid, 400)
	req("POST", checkupPath, report, ukey, uid, 204)
	req("POST", checkupPath, report, ukey, uid, 204)
	var checkup hardwareCheckupReport
	if err := json.Unmarshal(req("GET", unitPath, nil, viewer, "", 200)["hardwareCheckup"], &checkup); err != nil || len(checkup.Results) != 3 || checkup.Results[1].Status != "FAILED" {
		t.Fatalf("hasil checkup: %+v, %v", checkup, err)
	}
	if err := db.QueryRow(ctx, "SELECT count(*) FROM audit_logs WHERE action='DEVICE_CHECKUP_REPORTED' AND target_id=$1", uid).Scan(&count); err != nil || count != 1 {
		t.Fatalf("audit checkup: %d, %v", count, err)
	}
	metricInput := meta["telemetry"].(M)
	metricInput["batteryPresent"] = false
	metricInput["cpuTemperatureC"] = 56.5
	metricInput["cpuTemperatureSource"] = "SYSFS_CPU"
	req("POST", "/api/v1/device/heartbeat", meta, ukey, uid, 200)
	var metricResult telemetry
	if err := json.Unmarshal(req("GET", unitPath, nil, viewer, "", 200)["telemetry"], &metricResult); err != nil || metricResult.BatteryPresent == nil || *metricResult.BatteryPresent || metricResult.BatteryLevelPercent != nil || metricResult.BatteryTemperatureC != nil || metricResult.Charging != nil || metricResult.CPUTemperatureC == nil || *metricResult.CPUTemperatureC != 56.5 || metricResult.CPUTemperatureSource != "SYSFS_CPU" {
		t.Fatalf("telemetri CPU/perangkat tanpa baterai: %+v, %v", metricResult, err)
	}
	presencePath := "/api/v1/device/presence"
	legacyPresence := req("GET", unitPath, nil, viewer, "", 200)
	if string(legacyPresence["connectionOnline"]) != "true" || string(legacyPresence["connectionRealtime"]) != "false" {
		t.Fatal("fallback heartbeat perangkat lama tidak tersedia")
	}
	if _, err := db.Exec(ctx, "UPDATE devices SET enrolled_at=now()-interval '1 hour' WHERE id=$1", uid); err != nil {
		t.Fatal(err)
	}
	req("POST", presencePath, M{}, "wrong-token", uid, 401)
	req("POST", presencePath, M{}, ukey, uid, 204)
	livePresence := req("GET", unitPath, nil, viewer, "", 200)
	if string(livePresence["connectionOnline"]) != "true" || string(livePresence["connectionRealtime"]) != "true" {
		t.Fatal("presence aktif tidak tampil di detail")
	}
	req("GET", "/api/v1/devices/presence", nil, "", "", 401)
	presenceServer := httptest.NewServer(api)
	presenceCtx, stopPresence := context.WithTimeout(ctx, 6*time.Second)
	presenceRequest, err := http.NewRequestWithContext(presenceCtx, "GET", presenceServer.URL+"/api/v1/devices/presence", nil)
	if err != nil {
		t.Fatal(err)
	}
	presenceRequest.Header.Set("Authorization", "Bearer "+viewer)
	presenceResponse, err := presenceServer.Client().Do(presenceRequest)
	if err != nil {
		stopPresence()
		presenceServer.Close()
		t.Fatal(err)
	}
	defer presenceServer.Close()
	defer stopPresence()
	defer presenceResponse.Body.Close()
	presenceScanner := bufio.NewScanner(presenceResponse.Body)
	readPresence := func() presenceStatus {
		t.Helper()
		for presenceScanner.Scan() {
			line := presenceScanner.Text()
			if !strings.HasPrefix(line, "data: [") {
				continue
			}
			var statuses []presenceStatus
			if err := json.Unmarshal([]byte(strings.TrimPrefix(line, "data: ")), &statuses); err != nil {
				t.Fatal(err)
			}
			for _, entry := range statuses {
				if entry.ID == uid {
					return entry
				}
			}
		}
		t.Fatalf("status SSE tidak ditemukan: %v", presenceScanner.Err())
		return presenceStatus{}
	}
	if presenceResponse.StatusCode != 200 || !readPresence().Online {
		t.Fatal("snapshot SSE awal salah")
	}
	if _, err := db.Exec(ctx, "UPDATE device_presence SET last_seen=now()-interval '7 seconds' WHERE device_id=$1", uid); err != nil {
		t.Fatal(err)
	}
	if state := readPresence(); state.Online || !state.Realtime {
		t.Fatal("perangkat yang berhenti mengirim presence tidak menjadi offline")
	}
	offlinePresence := req("GET", unitPath, nil, viewer, "", 200)
	if string(offlinePresence["connectionOnline"]) != "false" || string(offlinePresence["online"]) != "true" {
		t.Fatal("status tampilan dan heartbeat aksi tidak terjaga")
	}
	req("POST", presencePath, M{}, ukey, uid, 204)
	if !readPresence().Online {
		t.Fatal("perangkat yang terhubung kembali tidak menjadi online")
	}
	stopPresence()
	presenceResponse.Body.Close()
	presenceServer.Close()
	req("DELETE", unitPath, nil, other, "", 403)
	req("DELETE", unitPath, nil, token, "", 409)
	if _, err := db.Exec(ctx, "UPDATE devices SET last_seen=now()-interval '2 hours' WHERE id=$1", uid); err != nil {
		t.Fatal(err)
	}
	req("DELETE", unitPath, nil, token, "", 204)
	req("GET", unitPath, nil, viewer, "", 404)
	if err := db.QueryRow(ctx, "SELECT count(*) FROM device_hardware_checkups WHERE device_id=$1", uid).Scan(&count); err != nil || count != 0 {
		t.Fatalf("checkup setelah penghapusan: %d, %v", count, err)
	}
	if err := db.QueryRow(ctx, "SELECT count(*) FROM device_presence WHERE device_id=$1", uid).Scan(&count); err != nil || count != 0 {
		t.Fatalf("presence setelah penghapusan: %d, %v", count, err)
	}
	req("POST", "/api/v1/device/heartbeat", meta, ukey, uid, 410)
	req("POST", "/api/v1/device/heartbeat", meta, "wrong-token", uid, 401)
	if err := db.QueryRow(ctx, `SELECT count(*) FROM audit_logs WHERE action='DEVICE_DELETED' AND target_id=$1`, uid).Scan(&count); err != nil || count != 1 {
		t.Fatalf("audit penghapusan: %d, %v", count, err)
	}
}
