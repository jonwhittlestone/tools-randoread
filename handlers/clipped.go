package handlers

import (
	"encoding/json"
	"net/http"
	"time"

	"github.com/jonwhittlestone/tools-randoread/internal/markdown"
	"github.com/jonwhittlestone/tools-randoread/internal/note"
)

// dateClippedFormat matches Jon's requested heading format (interpreted as
// hour:minute — "hh:ss" as literally written would omit minutes entirely).
const dateClippedFormat = "2006-01-02 15:04"

// dateClippedHeading renders the "Date Clipped:" heading shared by
// ClippedHandler and RandoHandler-scoped-to-Clippings ("Rando Clipped").
func dateClippedHeading(modifiedAt time.Time) string {
	return "<h3>Date Clipped: " + modifiedAt.In(randoLocation).Format(dateClippedFormat) + "</h3>\n"
}

// ClippingsSubpath is where web clippings live within the vault — see the
// vault's CLAUDE.md ("Clippings/ - Web clippings and saved articles").
const ClippingsSubpath = "/Clippings"

// ClippedHandler serves the most recently modified note in the vault's
// Clippings/ folder. Clickable at any time — no cooldown (removed per
// Jon: "I shouldn't have specified 'Disabled'").
type ClippedHandler struct {
	Downloader NoteDownloader
	Lister     NoteLister
	VaultRoot  string

	// ClippingsLister lists Clippings/ to pick the newest clipping. main.go
	// gives it the uncached Dropbox client, so a clipping saved a minute ago
	// shows up; Lister (the 24 h cached vault listing) still resolves images.
	// Nil means use Lister.
	ClippingsLister NoteLister
	Now             func() time.Time

	// AuthToken is embedded in resolved image URLs — see assetImageResolver.
	AuthToken string
}

// NewClippedHandler builds a ClippedHandler. now defaults to time.Now if nil.
func NewClippedHandler(downloader NoteDownloader, lister NoteLister, vaultRoot string, now func() time.Time) *ClippedHandler {
	if now == nil {
		now = time.Now
	}
	return &ClippedHandler{Downloader: downloader, Lister: lister, VaultRoot: vaultRoot, Now: now}
}

func (h *ClippedHandler) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	lister := h.ClippingsLister
	if lister == nil {
		lister = h.Lister
	}
	entries, err := lister.ListFolder(h.VaultRoot+ClippingsSubpath, true)
	if err != nil {
		writeJSONError(w, http.StatusBadGateway, "failed to list clippings")
		return
	}

	candidates := candidateNotes(entries, h.VaultRoot)

	// "Most Recently Clipped" is meant to surface reading material — video
	// links saved for later watching (see the randoread-watching-it-later
	// bookmarklet folder) shouldn't compete for that slot. Rando Clipped
	// (which samples the whole Clippings/ folder, watch-later included) is
	// intentionally left as-is — this exclusion is specific to this handler.
	filtered := candidates[:0]
	for _, c := range candidates {
		if !isWatchLaterClip(c.Path) {
			filtered = append(filtered, c)
		}
	}
	candidates = filtered

	if len(candidates) == 0 {
		writeJSONError(w, http.StatusBadGateway, "no clippings found")
		return
	}

	mostRecent := candidates[0]
	for _, c := range candidates[1:] {
		if c.ModifiedAt.After(mostRecent.ModifiedAt) {
			mostRecent = c
		}
	}

	raw, err := h.Downloader.Download(mostRecent.Path)
	if err != nil {
		writeJSONError(w, http.StatusBadGateway, "failed to fetch the chosen clipping")
		return
	}

	html := markdown.Render(raw, vaultFileResolver(h.Lister, h.VaultRoot, h.AuthToken))
	html = dateClippedHeading(mostRecent.ModifiedAt) + html

	w.Header().Set("Content-Type", "application/json")
	json.NewEncoder(w).Encode(map[string]string{ //nolint:errcheck
		"title": note.FormatVaultTitle(mostRecent.Path, h.VaultRoot),
		"html":  html,
		"path":  mostRecent.Path,
	})
}
