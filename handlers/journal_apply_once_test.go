package handlers

import (
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
)

// Design doc 05.13: apply isn't idempotent (each call uploads the photo
// under a new name and appends the entry), and both clients retry it when
// the connection fails. A repeat of an applyID already written replays the
// first answer and writes nothing.

func applyOnce(t *testing.T, h *JournalApplyHandler, applyID string, image []byte) *httptest.ResponseRecorder {
	t.Helper()
	fields := map[string]string{"heading": "## 📌 etc.", "insertionMarkdown": "- `11:12`: once"}
	if applyID != "" {
		fields["applyID"] = applyID
	}
	w := httptest.NewRecorder()
	h.HandleApply(w, newApplyRequest(t, fields, image))
	return w
}

func newOnceFixture() (*fakeNotesDropbox, string) {
	vaultRoot := "/vault"
	notePath := vaultRoot + "/periodic/daily/2026-08-14-W33-Fri.md"
	dbx := newFakeNotesDropbox(vaultRoot)
	dbx.files[notePath] = []byte("## 📌 etc.\n\n- \n")
	return dbx, notePath
}

func TestJournalApplyHandler_RepeatedApplyIDWritesOnce(t *testing.T) {
	dbx, notePath := newOnceFixture()
	h := NewJournalApplyHandler(dbx, &fakeLister{}, "/vault", fixedNow)

	first := applyOnce(t, h, "draft-1", fakePNGSignature)
	second := applyOnce(t, h, "draft-1", fakePNGSignature)

	if first.Code != http.StatusOK || second.Code != http.StatusOK {
		t.Fatalf("status = %d, %d; want 200, 200", first.Code, second.Code)
	}
	if second.Body.String() != first.Body.String() {
		t.Errorf("the repeat should replay the first answer")
	}
	if len(dbx.uploadCalls) != 2 {
		t.Errorf("uploadCalls = %d, want 2 (one photo, one note)", len(dbx.uploadCalls))
	}
	if n := strings.Count(string(dbx.files[notePath]), "once"); n != 1 {
		t.Errorf("entry written %d times, want 1", n)
	}
}

func TestJournalApplyHandler_DifferentApplyIDsBothWrite(t *testing.T) {
	dbx, notePath := newOnceFixture()
	h := NewJournalApplyHandler(dbx, &fakeLister{}, "/vault", fixedNow)

	applyOnce(t, h, "draft-1", nil)
	applyOnce(t, h, "draft-2", nil)

	if n := strings.Count(string(dbx.files[notePath]), "once"); n != 2 {
		t.Errorf("entry written %d times, want 2", n)
	}
}

func TestJournalApplyHandler_NoApplyIDKeepsOldBehaviour(t *testing.T) {
	dbx, notePath := newOnceFixture()
	h := NewJournalApplyHandler(dbx, &fakeLister{}, "/vault", fixedNow)

	applyOnce(t, h, "", nil)
	applyOnce(t, h, "", nil)

	if n := strings.Count(string(dbx.files[notePath]), "once"); n != 2 {
		t.Errorf("entry written %d times, want 2", n)
	}
}

func TestJournalApplyHandler_FailedApplyCanBeRetriedWithSameID(t *testing.T) {
	dbx, notePath := newOnceFixture()
	h := NewJournalApplyHandler(dbx, &fakeLister{}, "/vault", fixedNow)

	dbx.uploadErr = errUploadFailedSentinel
	if w := applyOnce(t, h, "draft-1", nil); w.Code != http.StatusBadGateway {
		t.Fatalf("status = %d, want 502", w.Code)
	}
	dbx.uploadErr = nil
	if w := applyOnce(t, h, "draft-1", nil); w.Code != http.StatusOK {
		t.Fatalf("retry status = %d, want 200", w.Code)
	}
	if n := strings.Count(string(dbx.files[notePath]), "once"); n != 1 {
		t.Errorf("entry written %d times, want 1", n)
	}
}

// gatedDropbox holds the note's upload until released, like a slow Dropbox
// while the client has already timed out and retried.
type gatedDropbox struct {
	*fakeNotesDropbox
	mu       sync.Mutex
	reached  chan struct{}
	release  chan struct{}
	gateOnce sync.Once
}

func (g *gatedDropbox) Upload(path string, data []byte) error {
	g.gateOnce.Do(func() { close(g.reached); <-g.release })
	g.mu.Lock()
	defer g.mu.Unlock()
	return g.fakeNotesDropbox.Upload(path, data)
}

func TestJournalApplyHandler_RetryDuringASlowApplyWaitsForIt(t *testing.T) {
	inner, notePath := newOnceFixture()
	dbx := &gatedDropbox{fakeNotesDropbox: inner, reached: make(chan struct{}), release: make(chan struct{})}
	h := NewJournalApplyHandler(dbx, &fakeLister{}, "/vault", fixedNow)

	var first *httptest.ResponseRecorder
	done := make(chan struct{})
	go func() { first = applyOnce(t, h, "draft-1", nil); close(done) }()
	<-dbx.reached // the first apply is now stuck in its upload

	secondDone := make(chan *httptest.ResponseRecorder)
	go func() { secondDone <- applyOnce(t, h, "draft-1", nil) }()
	close(dbx.release)
	second := <-secondDone
	<-done

	if first.Code != http.StatusOK || second.Code != http.StatusOK {
		t.Fatalf("status = %d, %d; want 200, 200", first.Code, second.Code)
	}
	if n := strings.Count(string(inner.files[notePath]), "once"); n != 1 {
		t.Errorf("entry written %d times, want 1", n)
	}
}
