package handlers

import (
	"encoding/json"
	"net/http"
	"sync"
	"time"

	"github.com/jonwhittlestone/tools-randoread/internal/markdown"
	"github.com/jonwhittlestone/tools-randoread/internal/note"
)

// NoteDownloader is the subset of *dropbox.Client that note handlers need —
// declared here so tests can fake it without a real Dropbox connection.
type NoteDownloader interface {
	Download(path string) ([]byte, error)
}

// DailyHandler serves the vault's daily note.
type DailyHandler struct {
	Downloader NoteDownloader
	Lister     NoteLister   // resolves embeds vault-wide — see vaultFileResolver
	Uploader   NoteUploader // saves a ticked checklist item — see HandleCheckbox
	VaultRoot  string
	Now        func() time.Time

	// AuthToken is embedded in resolved image URLs — see vaultFileResolver.
	AuthToken string
}

// NewDailyHandler builds a DailyHandler. now defaults to time.Now if nil.
func NewDailyHandler(downloader NoteDownloader, lister NoteLister, vaultRoot string, now func() time.Time) *DailyHandler {
	if now == nil {
		now = time.Now
	}
	return &DailyHandler{Downloader: downloader, Lister: lister, VaultRoot: vaultRoot, Now: now}
}

func (h *DailyHandler) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	filename := note.DailyFilename(h.Now())
	path := h.VaultRoot + "/periodic/daily/" + filename

	raw, err := h.Downloader.Download(path)
	if err != nil {
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(http.StatusBadGateway)
		json.NewEncoder(w).Encode(map[string]string{"error": "failed to fetch today's daily note"}) //nolint:errcheck
		return
	}

	h.writeNote(w, filename, path, raw)
}

// writeNote answers with the rendered note: {title, html, path}.
func (h *DailyHandler) writeNote(w http.ResponseWriter, filename, path string, raw []byte) {
	html := markdown.Render(raw, vaultFileResolver(h.Lister, h.VaultRoot, h.AuthToken))

	w.Header().Set("Content-Type", "application/json")
	json.NewEncoder(w).Encode(map[string]string{ //nolint:errcheck
		"title": filename,
		"html":  html,
		"path":  path,
	})
}

// NoteUploader is the subset of *dropbox.Client that writes a note back.
type NoteUploader interface {
	Upload(path string, data []byte) error
}

// dailyNoteWrites serialises every read–change–write of a daily note in this
// server (a checklist tick, an oh-two journal entry), so one can't save over
// the other's change (design doc 05.18).
var dailyNoteWrites sync.Mutex

// HandleCheckbox serves POST /api/daily/checkbox: tick or untick one
// checklist item in today's note (design doc 05.18, D59–D60). The client
// sends the note path it loaded and the item's index and key from the
// rendered <input>. The note is re-read first; a different day or a changed
// item gets 409 and nothing is written. Answers with the re-rendered note, the
// same shape as GET /api/daily.
func (h *DailyHandler) HandleCheckbox(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Path    string `json:"path"`
		Index   int    `json:"index"`
		Checked bool   `json:"checked"`
		Key     string `json:"key"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		writeJSONError(w, http.StatusBadRequest, "invalid JSON body")
		return
	}
	filename := note.DailyFilename(h.Now())
	path := h.VaultRoot + "/periodic/daily/" + filename
	if body.Path != path {
		writeJSONError(w, http.StatusConflict, "it's a new day; reload the note")
		return
	}

	dailyNoteWrites.Lock()
	defer dailyNoteWrites.Unlock()
	raw, err := h.Downloader.Download(path)
	if err != nil {
		writeJSONError(w, http.StatusBadGateway, "failed to fetch today's daily note")
		return
	}
	updated, err := markdown.SetTaskCheckbox(string(raw), body.Index, body.Checked, body.Key)
	if err != nil { // markdown.ErrTaskMismatch: nothing is written
		writeJSONError(w, http.StatusConflict, "the note changed; reload it")
		return
	}
	if updated != string(raw) {
		if err := h.Uploader.Upload(path, []byte(updated)); err != nil {
			writeJSONError(w, http.StatusBadGateway, "failed to save today's daily note")
			return
		}
	}
	h.writeNote(w, filename, path, []byte(updated))
}
