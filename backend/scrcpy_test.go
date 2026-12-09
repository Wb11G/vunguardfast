package main

import (
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"sync/atomic"
	"testing"

	"github.com/google/uuid"
)

func exerciseScrcpy(t *testing.T, s *server, deviceID, ownerToken, otherToken, viewerToken string) {
	t.Helper()
	var running atomic.Bool
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/start":
			if r.Method == http.MethodPost && running.CompareAndSwap(false, true) {
				w.WriteHeader(204)
				return
			}
		case "/stop":
			if r.Method == http.MethodPost {
				running.Store(false)
				w.WriteHeader(204)
				return
			}
		case "/status":
			if running.Load() {
				w.WriteHeader(200)
				return
			}
			w.WriteHeader(410)
			return
		case "/vnc.html":
			if running.Load() && r.Header.Get("Cookie") == "" && r.Header.Get("Authorization") == "" {
				io.WriteString(w, "browser canvas")
				return
			}
		}
		w.WriteHeader(400)
	}))
	defer upstream.Close()
	relay := newScrcpyRelay(s, uuid.MustParse(deviceID))
	relay.manager = upstream.URL
	relay.upstream, _ = url.Parse(upstream.URL)
	router := http.NewServeMux()
	router.HandleFunc("GET /remote-display/{session}/{asset...}", endpoint(relay.display))
	router.HandleFunc("POST /devices/{id}", endpoint(func(w http.ResponseWriter, r *http.Request) error {
		actor, err := s.authenticateUser(r)
		if err != nil {
			return err
		}
		return relay.start(w, r, actor)
	}))
	router.HandleFunc("POST /devices/{id}/{session}/stop", endpoint(func(w http.ResponseWriter, r *http.Request) error {
		actor, err := s.authenticateUser(r)
		if err != nil {
			return err
		}
		return relay.stop(w, r, actor)
	}))

	request := func(method, path, token string, want int, display bool) *httptest.ResponseRecorder {
		t.Helper()
		req := httptest.NewRequest(method, path, nil)
		if display && token != "" {
			req.AddCookie(&http.Cookie{Name: "vendguard_session", Value: token})
		}
		if !display {
			req.Header.Set("Authorization", "Bearer "+token)
		}
		res := httptest.NewRecorder()
		router.ServeHTTP(res, req)
		if res.Code != want {
			t.Fatalf("%s %s status=%d want=%d body=%s", method, path, res.Code, want, res.Body.String())
		}
		return res
	}

	request("POST", "/devices/"+uuid.NewString(), ownerToken, 404, false)
	request("POST", "/devices/"+deviceID, ownerToken, 201, false)
	relay.mu.Lock()
	session := relay.active
	relay.mu.Unlock()
	defer relay.end(session)
	request("POST", "/devices/"+deviceID, otherToken, 409, false)
	base := "/remote-display/" + session.id
	request("GET", base+"/vnc.html", "", 401, true)
	request("GET", base+"/vnc.html", viewerToken, 403, true)
	request("GET", base+"/vnc.html", otherToken, 410, true)
	valid := request("GET", base+"/vnc.html", ownerToken, 200, true)
	if valid.Body.String() != "browser canvas" || valid.Header().Get("Cache-Control") != "no-store" {
		t.Fatal("browser asset or cache restriction missing")
	}
	request("GET", base+"/websockify", ownerToken, 403, true)
	request("GET", base+"/unauthorized.json", ownerToken, 404, true)
	request("POST", "/devices/"+deviceID+"/"+session.id+"/stop", otherToken, 204, false)
	if !running.Load() {
		t.Fatal("session stopped by another user")
	}
	request("POST", "/devices/"+deviceID+"/"+session.id+"/stop", ownerToken, 204, false)
	if running.Load() {
		t.Fatal("session was not stopped")
	}
	request("GET", base+"/vnc.html", ownerToken, 410, true)
	if strings.Contains(valid.Body.String(), ownerToken) {
		t.Fatal("browser token leaked")
	}
}
