package handlers

import (
	"encoding/json"
	"errors"
	"fmt"
	"html"
	"log"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"time"

	"github.com/jonwhittlestone/tools-randoread/internal/watchitlater"
)

// WatchitlaterClient is the subset of *watchitlater.Client WatchingHandler
// needs — an interface so tests can fake it without an httptest.Server.
type WatchitlaterClient interface {
	Current() (*watchitlater.Record, error)
	StartNext() error
	Reconcile() error
	NextStatus() (*watchitlater.NextStatus, error)
	SetEmoji(videoID, emoji string) error
	ProxyVideo(w http.ResponseWriter, r *http.Request) error
	ProxyThumbnail(w http.ResponseWriter, r *http.Request) error
	ProxyHLS(w http.ResponseWriter, r *http.Request, file string) error
	HLSPlaylist() ([]byte, error)
	History() ([]watchitlater.HistoryRecord, error)
	StageVideo(videoID string) error
}

// WatchingHandler serves the "Watching It Later 👀" section — see
// main-26-fetch-watch-later.md section 03.03. Everything (metadata,
// staging, emoji tagging, video bytes) is proxied to tools-watchitlater;
// this app never touches its SQLite database or mycloud credentials
// directly, mirroring how Dropbox/reMarkable/SMTP secrets are already
// brokered server-side and never handed to the browser.
type WatchingHandler struct {
	Client WatchitlaterClient

	// AuthToken is embedded as a query param in the video/poster URLs — see
	// recordHTML. Set externally after construction, mirroring
	// ClippedHandler/RandoHandler's AuthToken field.
	AuthToken string

	// Now is overridable for tests; defaults to time.Now. Drives the
	// stale-tagged-video auto-advance check (videoIsStaleAndTagged).
	Now func() time.Time

	// Positions keeps where each video got to (05.16.02, D50). Nil: none kept.
	Positions PositionKeeper
}

// PositionKeeper saves and returns play positions, in whole seconds.
type PositionKeeper interface {
	Get(videoID string) int
	Set(videoID string, seconds int, at time.Time) error
}

// HandlePosition serves POST /api/watching/position.
func (h *WatchingHandler) HandlePosition(w http.ResponseWriter, r *http.Request) {
	var body struct {
		VideoID string  `json:"videoID"`
		Seconds float64 `json:"seconds"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		writeJSONError(w, http.StatusBadRequest, "invalid JSON body")
		return
	}
	if body.VideoID == "" || body.Seconds < 0 {
		writeJSONError(w, http.StatusBadRequest, "missing videoID or negative seconds")
		return
	}
	if h.Positions != nil {
		if err := h.Positions.Set(body.VideoID, int(body.Seconds), h.Now()); err != nil {
			writeJSONError(w, http.StatusInternalServerError, "failed to save the position")
			return
		}
	}
	w.Header().Set("Content-Type", "application/json")
	json.NewEncoder(w).Encode(map[string]string{"status": "ok"}) //nolint:errcheck
}

func (h *WatchingHandler) resumeAt(videoID string) int {
	if h.Positions == nil {
		return 0
	}
	return h.Positions.Get(videoID)
}

// NewWatchingHandler builds a WatchingHandler.
func NewWatchingHandler(client WatchitlaterClient) *WatchingHandler {
	return &WatchingHandler{Client: client, Now: time.Now}
}

// videoIsStaleAndTagged reports whether r was tagged in a daily-limit
// period before the current one (see handlers/period.go — the same
// Europe/London, 4pm-reset boundary Rando already uses). Both "has an
// emoji" and "tagged before this period" matter: an untagged video must
// stay put however old it is (the user still has to categorise it — see
// 03.05), and a video tagged earlier today (e.g. the very first video
// ever, where the daily limit happens to still be available) must not be
// whisked away on the next reload just because DailyLimitReached happens
// to read false.
//
// Deliberately keyed on CategorizedAt rather than StagedAt: re-staging an
// old, already-tagged video from history ("Load watch later videos")
// updates StagedAt to right now, which would otherwise make a video
// someone tagged months ago look "fresh" and get shown instead of
// auto-advancing back to the actual next uncategorized video.
func (h *WatchingHandler) videoIsStaleAndTagged(r *watchitlater.Record) bool {
	if r.Emoji == "" || r.CategorizedAt == "" {
		return false
	}
	categorizedAt, err := time.Parse(time.RFC3339, r.CategorizedAt)
	if err != nil {
		return false
	}
	return !currentPeriodStart(categorizedAt).Equal(currentPeriodStart(h.Now()))
}

// ServeHTTP serves GET /api/watching — mirrors ClippedHandler/RandoHandler's
// {title, html, path} response shape so the existing frontend makeFeature
// helper works unchanged.
//
// "Nothing currently staged" is ambiguous on its own — tools-watchitlater
// clears the previous local files before it starts fetching a replacement,
// so Current() reports staged:false for the whole duration of an in-flight
// next-video job too, not just on first-ever use. Reloading the view during
// that window must not call StartNext again (tools-watchitlater would 409 a
// concurrent start, which would otherwise surface here as a spurious 502),
// so NextStatus is checked first to tell "already fetching" and "nothing
// left to categorize" apart from "truly never started."
//
// A "skipStaleCheck=1" query param bypasses videoIsStaleAndTagged entirely
// — set by app.js only for the one follow-up load right after
// stageHistoryVideo's own staging job finishes. Every history video is, by
// definition, already tagged, so without this, the moment that load
// finished it would immediately look "stale and tagged" by the exact same
// check that (correctly) auto-advances a genuinely stale default view —
// silently replacing the video the user just deliberately picked.
func (h *WatchingHandler) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	record, err := h.Client.Current()
	if err != nil {
		writeJSONError(w, http.StatusBadGateway, "failed to reach watchitlater")
		return
	}
	skipStaleCheck := r.URL.Query().Get("skipStaleCheck") == "1"

	var body, titleRight string
	state := "fetching"
	var staged *watchingRecord
	switch {
	case record.Staged && (skipStaleCheck || !h.videoIsStaleAndTagged(record)):
		body = recordHTML(record, h.AuthToken, h.resumeAt(record.VideoID))
		titleRight = nextFreshVideoLabel(record)
		state = "staged"
		staged = newWatchingRecord(record, h.AuthToken)
		staged.ResumeAt = h.resumeAt(record.VideoID)
	default:
		// Either nothing is staged (first-ever use, or mid-fetch — see the
		// comment above), or what's staged is a stale, already-tagged
		// video (from a previous daily-limit period, or an old video just
		// replayed from history): advance automatically instead of making
		// the user click "Get Next Video" for a video they've already
		// dealt with.
		status, err := h.Client.NextStatus()
		if err != nil {
			writeJSONError(w, http.StatusBadGateway, "failed to check watchitlater status")
			return
		}
		switch {
		case status.NoneLeft:
			body = caughtUpHTML()
			state = "caughtUp"
		case status.Running:
			body = fetchingHTML()
		default:
			// record.Staged means we're here because of staleness, not a
			// genuinely empty slot — that's a correction back to the video
			// that was already legitimately current, not "give me a new
			// video," so it must go through Reconcile (no daily-quota
			// gate) rather than StartNext, which would otherwise 409 if
			// today's allowance was already spent staging that same video
			// in the first place.
			var startErr error
			if record.Staged {
				startErr = h.Client.Reconcile()
			} else {
				startErr = h.Client.StartNext()
			}
			if startErr != nil {
				writeJSONError(w, http.StatusBadGateway, "failed to start fetching a video")
				return
			}
			body = fetchingHTML()
		}
	}

	w.Header().Set("Content-Type", "application/json")
	json.NewEncoder(w).Encode(map[string]any{ //nolint:errcheck
		"title":      "Watching it Later 👀",
		"html":       body,
		"path":       "watching",
		"titleRight": titleRight,
		// For the Android app (main-randoread.md 05.09.06, D14), which reads
		// the video from JSON rather than the HTML the web app renders.
		"state":  state,
		"record": staged,
	})
}

// watchingRecord is the staged video as the Android app reads it: the
// metadata recordHTML shows, with the same token'd media URLs (the player
// can't send X-Auth-Token for segments either). hlsURL is "" without a
// stream, meaning "play videoURL".
type watchingRecord struct {
	VideoID           string `json:"videoID"`
	Title             string `json:"title"`
	YoutubeURL        string `json:"youtubeURL"`
	DownloadedAt      string `json:"downloadedAt"`
	UploadedAt        string `json:"uploadedAt"`
	PlaylistRank      int    `json:"playlistRank"`
	Emoji             string `json:"emoji"`
	DailyLimitReached bool   `json:"dailyLimitReached"`
	VideoURL          string `json:"videoURL"`
	ThumbnailURL      string `json:"thumbnailURL"`
	HLSURL            string `json:"hlsURL"`
	// ResumeAt is the saved play position in seconds, 0 for none (05.16.02, D52).
	ResumeAt int `json:"resumeAt"`
}

func newWatchingRecord(r *watchitlater.Record, authToken string) *watchingRecord {
	hls := ""
	if r.HLSURL != "" {
		hls = withToken(r.HLSURL, authToken)
	}
	return &watchingRecord{
		VideoID: r.VideoID, Title: r.Title, YoutubeURL: r.YoutubeURL,
		DownloadedAt: r.DownloadedAt, UploadedAt: r.UploadedAt, PlaylistRank: r.PlaylistRank,
		Emoji: r.Emoji, DailyLimitReached: r.DailyLimitReached,
		VideoURL:     withToken(r.VideoURL, authToken),
		ThumbnailURL: withToken(r.ThumbnailURL, authToken),
		HLSURL:       hls,
	}
}

// nextFreshVideoLabel returns the right-justified "next fresh video"
// countdown text — only when the daily limit is actually what's blocking
// Get Next Video right now (tagged + reached, mirroring exactly when the
// button shows its ⏰ label); "" otherwise, since there's no meaningful
// wait to report if nothing's blocking progress or the block is just
// "not tagged yet" (no scheduled time attached to that).
func nextFreshVideoLabel(r *watchitlater.Record) string {
	if r.Emoji == "" || !r.DailyLimitReached {
		return ""
	}
	at, err := time.Parse(time.RFC3339, r.NextFreshVideoAt)
	if err != nil {
		return ""
	}
	return "Next fresh video ☕: " + at.Format("Mon 15:04 02.01.06")
}

// HandleEmoji serves POST /api/watching/emoji — proxies to
// tools-watchitlater's existing per-download emoji endpoint (feature
// 03.01), keyed by videoID since "Watching It Later" only ever tags the
// currently staged video, but the ID travels with the request rather than
// being assumed server-side.
func (h *WatchingHandler) HandleEmoji(w http.ResponseWriter, r *http.Request) {
	var body struct {
		VideoID string `json:"videoID"`
		Emoji   string `json:"emoji"`
	}
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		writeJSONError(w, http.StatusBadRequest, "invalid JSON body")
		return
	}
	if body.VideoID == "" {
		writeJSONError(w, http.StatusBadRequest, "missing videoID")
		return
	}

	if err := h.Client.SetEmoji(body.VideoID, body.Emoji); err != nil {
		writeJSONError(w, http.StatusBadGateway, "failed to set emoji")
		return
	}

	w.Header().Set("Content-Type", "application/json")
	json.NewEncoder(w).Encode(map[string]string{"status": "ok"}) //nolint:errcheck
}

// HandleNext serves POST /api/watching/next — proxies to
// tools-watchitlater's async next-video job (fire-and-forget; poll
// HandleNextStatus for progress).
func (h *WatchingHandler) HandleNext(w http.ResponseWriter, r *http.Request) {
	if err := h.Client.StartNext(); err != nil {
		writeJSONError(w, http.StatusBadGateway, "failed to start fetching the next video")
		return
	}
	w.Header().Set("Content-Type", "application/json")
	json.NewEncoder(w).Encode(map[string]string{"status": "started"}) //nolint:errcheck
}

// HandleNextStatus serves GET /api/watching/next/status, polled by the
// frontend while a next-video job runs.
func (h *WatchingHandler) HandleNextStatus(w http.ResponseWriter, r *http.Request) {
	status, err := h.Client.NextStatus()
	if err != nil {
		writeJSONError(w, http.StatusBadGateway, "failed to check progress")
		return
	}
	w.Header().Set("Content-Type", "application/json")
	json.NewEncoder(w).Encode(status) //nolint:errcheck
}

// HandleHistory serves GET /api/watching/history — every previously
// categorized video, most recently categorized first, for "Load watch
// later videos" (main-randoread.md 05.02.03): clicking the "Watching it
// Later 👀" header (mirrors the Clippings breadcrumb link) shows this as a
// table, and clicking a row's title re-stages that video via HandleStage.
func (h *WatchingHandler) HandleHistory(w http.ResponseWriter, r *http.Request) {
	videos, err := h.Client.History()
	if err != nil {
		writeJSONError(w, http.StatusBadGateway, "failed to reach watchitlater")
		return
	}
	w.Header().Set("Content-Type", "application/json")
	json.NewEncoder(w).Encode(map[string]any{"videos": videos}) //nolint:errcheck
}

// HandleStage serves POST /api/watching/stage/{videoID} — proxies to
// tools-watchitlater's re-stage endpoint (fire-and-forget; poll
// HandleNextStatus for progress, same as HandleNext).
func (h *WatchingHandler) HandleStage(w http.ResponseWriter, r *http.Request) {
	videoID := r.PathValue("videoID")
	if videoID == "" {
		writeJSONError(w, http.StatusBadRequest, "missing video ID")
		return
	}
	if err := h.Client.StageVideo(videoID); err != nil {
		writeJSONError(w, http.StatusBadGateway, "failed to stage video")
		return
	}
	w.Header().Set("Content-Type", "application/json")
	json.NewEncoder(w).Encode(map[string]string{"status": "started"}) //nolint:errcheck
}

// HandleVideo serves GET /api/watching/video — streams the staged video's
// bytes straight through from tools-watchitlater.
func (h *WatchingHandler) HandleVideo(w http.ResponseWriter, r *http.Request) {
	if err := h.Client.ProxyVideo(w, r); err != nil {
		log.Printf("randoread: watching: proxy video error: %v", err)
	}
}

// hlsFilePattern is every file name tools-watchitlater's HLS segmenter
// writes — and the only names HandleHLS will proxy.
var hlsFilePattern = regexp.MustCompile(`^(index\.m3u8|init\.mp4|seg[0-9]{5,}\.m4s)$`)

// HandleHLS serves GET /api/watching/hls/{file} — the staged video's HLS
// stream (main-randoread.md 06.02). Segments stream straight through like
// the MP4; the playlist is rewritten so its relative segment URIs carry
// the auth token (see rewriteHLSPlaylist).
func (h *WatchingHandler) HandleHLS(w http.ResponseWriter, r *http.Request) {
	file := r.PathValue("file")
	if !hlsFilePattern.MatchString(file) {
		writeJSONError(w, http.StatusNotFound, "no such HLS file")
		return
	}
	if file != "index.m3u8" {
		if err := h.Client.ProxyHLS(w, r, file); err != nil {
			log.Printf("randoread: watching: proxy hls %s error: %v", file, err)
		}
		return
	}

	playlist, err := h.Client.HLSPlaylist()
	if errors.Is(err, watchitlater.ErrNoHLS) {
		writeJSONError(w, http.StatusNotFound, "no HLS stream for the staged video")
		return
	}
	if err != nil {
		log.Printf("randoread: watching: hls playlist error: %v", err)
		writeJSONError(w, http.StatusBadGateway, "failed to fetch HLS playlist")
		return
	}
	w.Header().Set("Content-Type", "application/vnd.apple.mpegurl")
	w.Header().Set("Cache-Control", "no-store")
	w.Write([]byte(rewriteHLSPlaylist(string(playlist), h.AuthToken))) //nolint:errcheck
}

// hlsMapURI matches the init segment's URI in an #EXT-X-MAP tag.
var hlsMapURI = regexp.MustCompile(`URI="([^"]*)"`)

// rewriteHLSPlaylist appends ?token= to every URI in an HLS playlist — the
// media segment lines and the #EXT-X-MAP init segment. They're relative,
// so the token on the playlist's own URL doesn't carry over to them, and
// Safari's native HLS can't add an X-Auth-Token header. Same query-param
// approach the <video src> already uses (withToken).
func rewriteHLSPlaylist(playlist, authToken string) string {
	lines := strings.Split(playlist, "\n")
	for i, line := range lines {
		switch {
		case strings.HasPrefix(line, "#EXT-X-MAP:"):
			lines[i] = hlsMapURI.ReplaceAllStringFunc(line, func(m string) string {
				uri := hlsMapURI.FindStringSubmatch(m)[1]
				return `URI="` + withToken(uri, authToken) + `"`
			})
		case line != "" && !strings.HasPrefix(line, "#"):
			lines[i] = withToken(line, authToken)
		}
	}
	return strings.Join(lines, "\n")
}

// HandleThumbnail serves GET /api/watching/thumbnail.
func (h *WatchingHandler) HandleThumbnail(w http.ResponseWriter, r *http.Request) {
	if err := h.Client.ProxyThumbnail(w, r); err != nil {
		log.Printf("randoread: watching: proxy thumbnail error: %v", err)
	}
}

// fetchingHTML covers both first-ever use and reloading the view while a
// next-video job is already in flight — either way there's nothing staged
// to show yet, so the frontend just polls next/status until it's done.
func fetchingHTML() string {
	return `<div class="watching">` +
		`<p>Fetching a video…</p>` +
		`<div class="watching-progress"><div class="watching-progress-bar"></div><span class="watching-progress-label"></span></div>` +
		`</div>`
}

// caughtUpHTML is shown once NextUncategorized has nothing left to offer.
func caughtUpHTML() string {
	return `<div class="watching"><p>You’re all caught up 🎉</p></div>`
}

// recordHTML renders the staged video: an embedded player (poster'd with
// its thumbnail), the metadata the prompt asked for (title, YouTube link,
// downloaded/uploaded-at, playlist rank — there's no true "date added to
// Watch Later" in the data, only ordering, so it isn't shown), an
// emoji-tag trigger, a progress-bar container (populated by app.js while a
// next-video fetch runs), and the "Get Next Video →" button — disabled
// until the video has been tagged.
func recordHTML(r *watchitlater.Record, authToken string, resumeAt int) string {
	// Uncategorized takes precedence over the daily-limit label: the
	// instant a Next call succeeds, DailyLimitReached flips true, but the
	// freshly staged video is always uncategorized — the clock label is
	// specifically for "tagged, but out of quota today," not that.
	nextAttrs := ""
	nextLabel := "Get Next Video →"
	switch {
	case r.Emoji == "":
		nextAttrs = " disabled"
	case r.DailyLimitReached:
		nextAttrs = " disabled"
		nextLabel = "Get Next Video ⏰"
	}
	emojiLabel := "+ Tag as watched"
	if r.Emoji != "" {
		emojiLabel = html.EscapeString(r.Emoji)
	}

	// <video src>/poster can't send the X-Auth-Token header, so the token
	// travels as a query param instead — same pattern vaultFileResolver
	// already uses for /api/asset URLs (RequireToken accepts either).
	videoURL := withToken(r.VideoURL, authToken)
	thumbnailURL := withToken(r.ThumbnailURL, authToken)

	// With an HLS stream (06.02), static/hls-player.js plays that instead
	// and the MP4 <source> stays as the fallback — so don't preload the
	// MP4's index (several MB for a long video), which HLS makes moot.
	videoAttrs := ` preload="metadata"`
	if r.HLSURL != "" {
		videoAttrs = fmt.Sprintf(` preload="none" data-hls-src="%s"`, html.EscapeString(withToken(r.HLSURL, authToken)))
	}

	// 05.16.02 (D52): static/watch-position.js resumes from and saves to here.
	videoAttrs += fmt.Sprintf(` data-video-id="%s" data-resume-at="%d"`, html.EscapeString(r.VideoID), resumeAt)

	return fmt.Sprintf(
		`<div class="watching">`+
			`<video controls%s poster="%s"><source src="%s">🎬 <a href="%s">%s</a></video>`+
			`<dl class="watching-meta">`+
			`<dt>Title</dt><dd>%s</dd>`+
			`<dt>YouTube</dt><dd><a href="%s" target="_blank" rel="noopener">%s</a></dd>`+
			`<dt>Downloaded</dt><dd>%s</dd>`+
			`<dt>Uploaded</dt><dd>%s</dd>`+
			`<dt>Playlist rank</dt><dd>%d</dd>`+
			`</dl>`+
			`<button type="button" class="watching-emoji-btn" data-video-id="%s" data-emoji="%s">%s</button>`+
			`<div class="watching-progress hidden"><div class="watching-progress-bar"></div><span class="watching-progress-label"></span></div>`+
			`<button type="button" class="watching-next-btn"%s data-video-id="%s">%s</button>`+
			notesHTML+
			`</div>`,
		videoAttrs, html.EscapeString(thumbnailURL), html.EscapeString(videoURL), html.EscapeString(videoURL), html.EscapeString(r.Title),
		html.EscapeString(r.Title),
		html.EscapeString(r.YoutubeURL), html.EscapeString(r.YoutubeURL),
		html.EscapeString(r.DownloadedAt), html.EscapeString(r.UploadedAt), r.PlaylistRank,
		html.EscapeString(r.VideoID), html.EscapeString(r.Emoji), emojiLabel,
		nextAttrs, html.EscapeString(r.VideoID), nextLabel,
	)
}

// notesHTML is the collapsed "Notes" container — see main-randoread.md
// section 05.02. Deliberately empty/unpopulated until expanded: the panel
// only fetches GET /api/watching/note on first expand (watching-notes.js),
// so folding it away (the default) costs nothing extra.
const notesHTML = `<div class="watching-notes">` +
	`<button type="button" class="watching-notes-toggle" aria-expanded="false">▸ Notes</button>` +
	`<div class="watching-notes-panel hidden"></div>` +
	`</div>`

// withToken appends ?token=authToken to rawURL (which may already have its
// own query string, though the watching URLs currently don't).
func withToken(rawURL, authToken string) string {
	sep := "?"
	if strings.Contains(rawURL, "?") {
		sep = "&"
	}
	return rawURL + sep + "token=" + url.QueryEscape(authToken)
}
