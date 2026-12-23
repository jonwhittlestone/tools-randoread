package handlers

import (
	"bytes"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"reflect"
	"sort"
	"testing"
	"time"
)

// The JSON fixtures in test/fixtures/api are shared with the Android app's
// JVM tests (main-randoread.md 05.09.04, D6). These tests fail if a handler's
// response keys drift from its fixture, so the app's tests can't silently go
// stale against a shape the server no longer sends.

func fixtureKeys(t *testing.T, name string) []string {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("..", "test", "fixtures", "api", name))
	if err != nil {
		t.Fatalf("read fixture: %v", err)
	}
	return jsonKeys(t, raw)
}

func jsonKeys(t *testing.T, raw []byte) []string {
	t.Helper()
	var m map[string]any
	if err := json.Unmarshal(raw, &m); err != nil {
		t.Fatalf("decode %s: %v", raw, err)
	}
	keys := make([]string, 0, len(m))
	for k := range m {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	return keys
}

func assertSameKeys(t *testing.T, fixture string, rec *httptest.ResponseRecorder) {
	t.Helper()
	if got, want := jsonKeys(t, rec.Body.Bytes()), fixtureKeys(t, fixture); !reflect.DeepEqual(got, want) {
		t.Errorf("%s: handler sends keys %v, fixture has %v", fixture, got, want)
	}
}

func TestFixtureContract_Note(t *testing.T) {
	now := time.Date(2026, 12, 23, 9, 0, 0, 0, time.UTC)
	downloader := &fakeDownloader{files: map[string][]byte{"/v/periodic/daily/2026-12-23-W52-Wed.md": []byte("## Hi")}}
	rec := httptest.NewRecorder()
	NewDailyHandler(downloader, &fakeLister{}, "/v", func() time.Time { return now }).
		ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/daily", nil))
	assertSameKeys(t, "note.json", rec)
}

func TestFixtureContract_Error(t *testing.T) {
	rec := httptest.NewRecorder()
	NewDailyHandler(&fakeDownloader{err: errors.New("down")}, &fakeLister{}, "/v", nil).
		ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/daily", nil))
	assertSameKeys(t, "error.json", rec)
}

func TestFixtureContract_Auth(t *testing.T) {
	issuedAt := time.Date(2026, 10, 14, 0, 0, 0, 0, time.UTC)
	a := NewAuth("secret", issuedAt, fixedClock(issuedAt.Add(time.Hour)))
	for token, fixture := range map[string]string{"secret": "auth-valid.json", "wrong": "auth-invalid.json"} {
		rec := httptest.NewRecorder()
		a.HandleValidate(rec, httptest.NewRequest(http.MethodGet, "/api/auth?token="+token, nil))
		assertSameKeys(t, fixture, rec)
	}
}

func TestFixtureContract_Email(t *testing.T) {
	downloader := &fakeDownloader{files: map[string][]byte{"/v/a.md": []byte("# A")}}
	h := NewEmailHandler(downloader, "/v", "https://example.test/randoread/", "tok", func(subject, html string) error { return nil })
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodPost, "/api/email", bytes.NewBufferString(`{"path":"/v/a.md","title":"a.md"}`)))
	assertSameKeys(t, "email-sent.json", rec)
}
