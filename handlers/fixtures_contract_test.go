package handlers

import (
	"bytes"
	"encoding/json"
	"errors"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"reflect"
	"sort"
	"testing"
	"time"

	"github.com/jonwhittlestone/tools-randoread/internal/dropbox"
	"github.com/jonwhittlestone/tools-randoread/internal/journaldraft"
	"github.com/jonwhittlestone/tools-randoread/internal/remarkable"
	"github.com/jonwhittlestone/tools-randoread/internal/watchitlater"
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

// --- S2 (main-randoread.md 05.09.06): clippings, Send to RM2, oh-two ---

func TestFixtureContract_Clippings(t *testing.T) {
	now := time.Date(2026, 12, 23, 9, 0, 0, 0, time.UTC)
	lister := &fakeLister{entries: []dropbox.Entry{{Path: "/v/Clippings/a.md", Name: "a.md", Size: 10, ModifiedAt: now.Add(-time.Hour)}}}
	rec := httptest.NewRecorder()
	NewClippingsListHandler(lister, "/v", func() time.Time { return now }).
		ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/clippings", nil))
	assertSameKeys(t, "clippings.json", rec)

	var got, want struct{ Clippings []map[string]any }
	json.Unmarshal(rec.Body.Bytes(), &got)                                                  //nolint:errcheck
	raw, _ := os.ReadFile(filepath.Join("..", "test", "fixtures", "api", "clippings.json")) //nolint:errcheck
	json.Unmarshal(raw, &want)                                                              //nolint:errcheck
	if len(got.Clippings) != 1 || !reflect.DeepEqual(sortedKeys(got.Clippings[0]), sortedKeys(want.Clippings[0])) {
		t.Errorf("clipping entry keys: handler %v, fixture %v", got.Clippings, want.Clippings[0])
	}
}

func TestFixtureContract_SendToRemarkable(t *testing.T) {
	downloader := &fakeDownloader{files: map[string][]byte{"/v/Clippings/a.md": []byte("# A\n\ntext")}}
	send := func(epubPath, title string) (*remarkable.UploadResult, error) { return &remarkable.UploadResult{}, nil }
	rec := httptest.NewRecorder()
	NewClippingsSendHandler(downloader, &fakeLister{}, "/v", send).ServeHTTP(rec,
		httptest.NewRequest(http.MethodPost, "/api/clippings/send-to-remarkable", bytes.NewBufferString(`{"path":"/v/Clippings/a.md","title":"a"}`)))
	assertSameKeys(t, "rm2-sent.json", rec)
}

func TestFixtureContract_JournalStatusDraftBusy(t *testing.T) {
	client := &fakeJournalDraftClient{available: true, result: &journaldraft.Result{Heading: "## H", InsertionMarkdown: "x", Reply: "ok"}}
	downloader := &fakeDownloader{files: map[string][]byte{"/v/periodic/daily/2026-08-14-W33-Fri.md": []byte("## H")}}
	h := NewJournalDraftHandler(downloader, client, "/v", fixedNow)

	rec := httptest.NewRecorder()
	h.HandleStatus(rec, httptest.NewRequest(http.MethodGet, "/api/journal/status", nil))
	assertSameKeys(t, "journal-status.json", rec)

	rec = httptest.NewRecorder()
	h.HandleDraft(rec, httptest.NewRequest(http.MethodPost, "/api/journal/draft", bytes.NewBufferString(`{"userText":"hi"}`)))
	assertSameKeys(t, "journal-draft.json", rec)

	client.err = journaldraft.ErrBusy
	rec = httptest.NewRecorder()
	h.HandleDraft(rec, httptest.NewRequest(http.MethodPost, "/api/journal/draft", bytes.NewBufferString(`{"userText":"hi"}`)))
	assertSameKeys(t, "journal-busy.json", rec)
}

type memoryJournalDropbox struct{ files map[string][]byte }

func (m *memoryJournalDropbox) Download(path string) ([]byte, error) {
	if b, ok := m.files[path]; ok {
		return b, nil
	}
	return nil, errors.New("not found")
}

func (m *memoryJournalDropbox) Upload(path string, data []byte) error {
	m.files[path] = data
	return nil
}

func TestFixtureContract_JournalApply(t *testing.T) {
	dbx := &memoryJournalDropbox{files: map[string][]byte{"/v/periodic/daily/2026-08-14-W33-Fri.md": []byte("## H\n")}}
	h := NewJournalApplyHandler(dbx, &fakeLister{}, "/v", fixedNow)
	var body bytes.Buffer
	form := multipart.NewWriter(&body)
	form.WriteField("heading", "## H")          //nolint:errcheck
	form.WriteField("insertionMarkdown", "- x") //nolint:errcheck
	form.Close()                                //nolint:errcheck
	req := httptest.NewRequest(http.MethodPost, "/api/journal/apply", &body)
	req.Header.Set("Content-Type", form.FormDataContentType())
	rec := httptest.NewRecorder()
	h.HandleApply(rec, req)
	assertSameKeys(t, "journal-apply.json", rec)
}

func sortedKeys(m map[string]any) []string {
	keys := make([]string, 0, len(m))
	for k := range m {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	return keys
}

// Watching It Later (main-randoread.md 05.09.06, S3, D14): the Android app
// reads `state` and `record`; the web keeps reading `html`.
func TestFixtureContract_Watching(t *testing.T) {
	staged := &watchitlater.Record{
		Staged: true, VideoID: "v", Title: "t", VideoURL: "api/watching/video",
		ThumbnailURL: "api/watching/thumbnail", HLSURL: "api/watching/hls/index.m3u8",
	}
	cases := map[string]*fakeWatchitlaterClient{
		"watching-staged.json":    {current: staged},
		"watching-fetching.json":  {current: &watchitlater.Record{}, status: &watchitlater.NextStatus{Running: true}},
		"watching-caught-up.json": {current: &watchitlater.Record{}, status: &watchitlater.NextStatus{NoneLeft: true}},
	}
	for fixture, client := range cases {
		rec := httptest.NewRecorder()
		NewWatchingHandler(client).ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/watching", nil))
		assertSameKeys(t, fixture, rec)
	}

	// The record's own keys too, so a renamed field breaks both sides.
	rec := httptest.NewRecorder()
	NewWatchingHandler(cases["watching-staged.json"]).ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/watching", nil))
	var got, want struct {
		Record json.RawMessage `json:"record"`
	}
	json.Unmarshal(rec.Body.Bytes(), &got) //nolint:errcheck
	raw, _ := os.ReadFile(filepath.Join("..", "test", "fixtures", "api", "watching-staged.json"))
	json.Unmarshal(raw, &want) //nolint:errcheck
	if g, w := jsonKeys(t, got.Record), jsonKeys(t, want.Record); !reflect.DeepEqual(g, w) {
		t.Errorf("record: handler sends keys %v, fixture has %v", g, w)
	}
}

func TestFixtureContract_WatchingNextStatus(t *testing.T) {
	rec := httptest.NewRecorder()
	NewWatchingHandler(&fakeWatchitlaterClient{status: &watchitlater.NextStatus{Running: true}}).
		HandleNextStatus(rec, httptest.NewRequest(http.MethodGet, "/api/watching/next/status", nil))
	assertSameKeys(t, "watching-next-status.json", rec)
}

func TestFixtureContract_WatchingHistory(t *testing.T) {
	rec := httptest.NewRecorder()
	NewWatchingHandler(&fakeWatchitlaterClient{history: []watchitlater.HistoryRecord{{VideoID: "v"}}}).
		HandleHistory(rec, httptest.NewRequest(http.MethodGet, "/api/watching/history", nil))
	assertSameKeys(t, "watching-history.json", rec)

	var got, want struct {
		Videos []json.RawMessage `json:"videos"`
	}
	json.Unmarshal(rec.Body.Bytes(), &got) //nolint:errcheck
	raw, _ := os.ReadFile(filepath.Join("..", "test", "fixtures", "api", "watching-history.json"))
	json.Unmarshal(raw, &want) //nolint:errcheck
	if g, w := jsonKeys(t, got.Videos[0]), jsonKeys(t, want.Videos[0]); !reflect.DeepEqual(g, w) {
		t.Errorf("history video: handler sends keys %v, fixture has %v", g, w)
	}
}

// The Watching notes pane (05.09.06, S3 commit 5).
func TestFixtureContract_WatchingNotes(t *testing.T) {
	related := testVaultRoot + "/synthetic/related-note.md"
	dbx := newFakeNotesDropbox(testVaultRoot)
	dbx.files[related] = []byte("# Related")
	h := newTestNotesHandler(&fakeWatchitlaterClient{current: stagedRecord()}, dbx)

	rec := httptest.NewRecorder()
	h.HandleGet(rec, httptest.NewRequest(http.MethodGet, "/api/watching/note", nil))
	assertSameKeys(t, "watching-note.json", rec)

	rec = httptest.NewRecorder()
	h.HandleRelatedPreview(rec, httptest.NewRequest(http.MethodGet, "/api/watching/note/related-preview?path="+related, nil))
	assertSameKeys(t, "watching-note-related.json", rec)

	rec = httptest.NewRecorder()
	h.HandleSearch(rec, httptest.NewRequest(http.MethodGet, "/api/watching/note/search?q=rel", nil))
	assertSameKeys(t, "watching-note-search.json", rec)
}
