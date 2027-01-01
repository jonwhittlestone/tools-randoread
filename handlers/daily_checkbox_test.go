package handlers

import (
	"bytes"
	"encoding/json"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/jonwhittlestone/tools-randoread/internal/markdown"
)

// Ticking a Daily checklist item (design doc 05.18, D59–D60). Synthetic notes only.

const tickDay = "/v/periodic/daily/2026-08-14-W33-Fri.md"

const tickNote = "## Shop\n- [ ] Potatoes\n- [x] Onion\n"

func tickHandler(dbx *memoryJournalDropbox) *DailyHandler {
	h := NewDailyHandler(dbx, &fakeLister{}, "/v", fixedNow)
	h.Uploader = dbx
	return h
}

func tickBody(t *testing.T, path string, index int, checked bool, key string) *bytes.Buffer {
	t.Helper()
	b, _ := json.Marshal(map[string]any{"path": path, "index": index, "checked": checked, "key": key})
	return bytes.NewBuffer(b)
}

func postTick(h *DailyHandler, body *bytes.Buffer) *httptest.ResponseRecorder {
	rec := httptest.NewRecorder()
	h.HandleCheckbox(rec, httptest.NewRequest(http.MethodPost, "/api/daily/checkbox", body))
	return rec
}

func TestDailyCheckboxTicksAndReturnsTheNote(t *testing.T) {
	dbx := &memoryJournalDropbox{files: map[string][]byte{tickDay: []byte(tickNote)}}
	key := markdown.Tasks(tickNote)[0].Key
	rec := postTick(tickHandler(dbx), tickBody(t, tickDay, 0, true, key))

	if rec.Code != http.StatusOK {
		t.Fatalf("status %d: %s", rec.Code, rec.Body)
	}
	if got := string(dbx.files[tickDay]); got != "## Shop\n- [x] Potatoes\n- [x] Onion\n" {
		t.Errorf("note now:\n%s", got)
	}
	var resp map[string]string
	json.Unmarshal(rec.Body.Bytes(), &resp) //nolint:errcheck
	if resp["path"] != tickDay || !strings.Contains(resp["html"], `checked="" disabled="" type="checkbox" data-task-index="0"`) {
		t.Errorf("response should be the re-rendered note with the box ticked: %v", resp)
	}
}

func TestDailyCheckboxUnticks(t *testing.T) {
	dbx := &memoryJournalDropbox{files: map[string][]byte{tickDay: []byte(tickNote)}}
	key := markdown.Tasks(tickNote)[1].Key
	if rec := postTick(tickHandler(dbx), tickBody(t, tickDay, 1, false, key)); rec.Code != http.StatusOK {
		t.Fatalf("status %d", rec.Code)
	}
	if got := string(dbx.files[tickDay]); got != "## Shop\n- [ ] Potatoes\n- [ ] Onion\n" {
		t.Errorf("note now:\n%s", got)
	}
}

func TestDailyCheckboxRefusesAChangedNote(t *testing.T) {
	dbx := &memoryJournalDropbox{files: map[string][]byte{tickDay: []byte(tickNote)}}
	rec := postTick(tickHandler(dbx), tickBody(t, tickDay, 0, true, "deadbeef"))
	if rec.Code != http.StatusConflict {
		t.Errorf("status %d, want 409", rec.Code)
	}
	if string(dbx.files[tickDay]) != tickNote {
		t.Error("the note must not change")
	}
}

func TestDailyCheckboxRefusesYesterdaysNote(t *testing.T) {
	old := "/v/periodic/daily/2026-08-13-W33-Thu.md"
	dbx := &memoryJournalDropbox{files: map[string][]byte{tickDay: []byte(tickNote), old: []byte(tickNote)}}
	key := markdown.Tasks(tickNote)[0].Key
	rec := postTick(tickHandler(dbx), tickBody(t, old, 0, true, key))
	if rec.Code != http.StatusConflict {
		t.Errorf("status %d, want 409", rec.Code)
	}
	if string(dbx.files[old]) != tickNote || string(dbx.files[tickDay]) != tickNote {
		t.Error("no note may change")
	}
}

func TestDailyCheckboxRejectsBadJSON(t *testing.T) {
	dbx := &memoryJournalDropbox{files: map[string][]byte{tickDay: []byte(tickNote)}}
	if rec := postTick(tickHandler(dbx), bytes.NewBufferString("{")); rec.Code != http.StatusBadRequest {
		t.Errorf("status %d, want 400", rec.Code)
	}
}

func TestDailyCheckboxReportsDropboxFailure(t *testing.T) {
	dbx := &memoryJournalDropbox{files: map[string][]byte{}}
	if rec := postTick(tickHandler(dbx), tickBody(t, tickDay, 0, true, "x")); rec.Code != http.StatusBadGateway {
		t.Errorf("status %d, want 502", rec.Code)
	}
}

func TestFixtureContract_DailyCheckbox(t *testing.T) {
	dbx := &memoryJournalDropbox{files: map[string][]byte{tickDay: []byte(tickNote)}}
	rec := postTick(tickHandler(dbx), tickBody(t, tickDay, 0, true, markdown.Tasks(tickNote)[0].Key))
	assertSameKeys(t, "note.json", rec)
}

// slowDropbox widens the read–change–write window so an unguarded race shows.
type slowDropbox struct {
	mu    sync.Mutex
	files map[string][]byte
}

func (s *slowDropbox) Download(path string) ([]byte, error) {
	s.mu.Lock()
	b := append([]byte(nil), s.files[path]...)
	s.mu.Unlock()
	time.Sleep(60 * time.Millisecond)
	return b, nil
}

func (s *slowDropbox) Upload(path string, data []byte) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.files[path] = data
	return nil
}

// A tick and an oh-two journal entry at the same moment must both survive.
func TestDailyCheckboxAndJournalApplyDontOverwriteEachOther(t *testing.T) {
	dbx := &slowDropbox{files: map[string][]byte{tickDay: []byte(tickNote)}}
	tick := NewDailyHandler(dbx, &fakeLister{}, "/v", fixedNow)
	tick.Uploader = dbx
	apply := NewJournalApplyHandler(dbx, &fakeLister{}, "/v", fixedNow)

	var wg sync.WaitGroup
	wg.Add(2)
	go func() {
		defer wg.Done()
		postTick(tick, tickBody(t, tickDay, 0, true, markdown.Tasks(tickNote)[0].Key))
	}()
	go func() {
		defer wg.Done()
		var body bytes.Buffer
		form := multipart.NewWriter(&body)
		form.WriteField("heading", "## Shop")             //nolint:errcheck
		form.WriteField("insertionMarkdown", "- journal") //nolint:errcheck
		form.Close()                                      //nolint:errcheck
		req := httptest.NewRequest(http.MethodPost, "/api/journal/apply", &body)
		req.Header.Set("Content-Type", form.FormDataContentType())
		apply.HandleApply(httptest.NewRecorder(), req)
	}()
	wg.Wait()

	got := string(dbx.files[tickDay])
	if !strings.Contains(got, "- [x] Potatoes") || !strings.Contains(got, "- journal") {
		t.Errorf("one write overwrote the other:\n%s", got)
	}
}
