package handlers

import (
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/jonwhittlestone/tools-randoread/internal/watchitlater"
)

// HLS streaming (main-randoread.md 06.02).

func (f *fakeWatchitlaterClient) ProxyHLS(w http.ResponseWriter, r *http.Request, file string) error {
	f.hlsFiles = append(f.hlsFiles, file)
	w.Write([]byte("hls-bytes:" + file)) //nolint:errcheck
	return nil
}

func (f *fakeWatchitlaterClient) HLSPlaylist() ([]byte, error) {
	return f.hlsPlaylist, f.hlsPlaylistErr
}

const samplePlaylist = `#EXTM3U
#EXT-X-VERSION:7
#EXT-X-TARGETDURATION:8
#EXT-X-PLAYLIST-TYPE:VOD
#EXT-X-MAP:URI="init.mp4"
#EXTINF:5.280000,
seg00000.m4s
#EXTINF:3.040000,
seg00001.m4s
#EXT-X-ENDLIST
`

// The playlist's segment URIs are relative, so the ?token= on the playlist
// URL doesn't carry over to them — and Safari's native HLS can't add a
// header. Rewriting them in the proxy works for every player.
func TestRewriteHLSPlaylist_AddsTokenToEveryURI(t *testing.T) {
	got := rewriteHLSPlaylist(samplePlaylist, "a b&c")

	want := `#EXTM3U
#EXT-X-VERSION:7
#EXT-X-TARGETDURATION:8
#EXT-X-PLAYLIST-TYPE:VOD
#EXT-X-MAP:URI="init.mp4?token=a+b%26c"
#EXTINF:5.280000,
seg00000.m4s?token=a+b%26c
#EXTINF:3.040000,
seg00001.m4s?token=a+b%26c
#EXT-X-ENDLIST
`
	if got != want {
		t.Errorf("rewriteHLSPlaylist() =\n%s\nwant\n%s", got, want)
	}
}

func serveRandoreadHLS(h *WatchingHandler, file string) *httptest.ResponseRecorder {
	req := httptest.NewRequest(http.MethodGet, "/api/watching/hls/"+file, nil)
	req.SetPathValue("file", file)
	rec := httptest.NewRecorder()
	h.HandleHLS(rec, req)
	return rec
}

func TestHandleHLS_ServesRewrittenPlaylist(t *testing.T) {
	f := &fakeWatchitlaterClient{hlsPlaylist: []byte(samplePlaylist)}
	h := NewWatchingHandler(f)
	h.AuthToken = "tok"

	rec := serveRandoreadHLS(h, "index.m3u8")

	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d", rec.Code)
	}
	if got := rec.Header().Get("Content-Type"); got != "application/vnd.apple.mpegurl" {
		t.Errorf("Content-Type = %q", got)
	}
	if got := rec.Header().Get("Cache-Control"); got != "no-store" {
		t.Errorf("Cache-Control = %q", got)
	}
	if !strings.Contains(rec.Body.String(), "seg00001.m4s?token=tok\n") ||
		!strings.Contains(rec.Body.String(), `URI="init.mp4?token=tok"`) {
		t.Errorf("playlist not rewritten:\n%s", rec.Body.String())
	}
	if len(f.hlsFiles) != 0 {
		t.Errorf("playlist should be fetched + rewritten, not streamed through")
	}
}

func TestHandleHLS_SegmentsAndInitStreamThrough(t *testing.T) {
	f := &fakeWatchitlaterClient{}
	h := NewWatchingHandler(f)

	for _, file := range []string{"init.mp4", "seg00003.m4s"} {
		rec := serveRandoreadHLS(h, file)
		if rec.Body.String() != "hls-bytes:"+file {
			t.Errorf("%s: body = %q", file, rec.Body.String())
		}
	}
}

func TestHandleHLS_RejectsAnythingElse(t *testing.T) {
	f := &fakeWatchitlaterClient{hlsPlaylist: []byte(samplePlaylist)}
	h := NewWatchingHandler(f)

	for _, file := range []string{"../video", "watching-current.mp4", "seg1.m4s", "index.m3u8x", ""} {
		if rec := serveRandoreadHLS(h, file); rec.Code != http.StatusNotFound {
			t.Errorf("%q: status = %d, want 404", file, rec.Code)
		}
	}
	if len(f.hlsFiles) != 0 {
		t.Errorf("client called for rejected names: %v", f.hlsFiles)
	}
}

func TestHandleHLS_PlaylistErrors(t *testing.T) {
	for _, tc := range []struct {
		err  error
		want int
	}{
		{watchitlater.ErrNoHLS, http.StatusNotFound},
		{errors.New("connection refused"), http.StatusBadGateway},
	} {
		h := NewWatchingHandler(&fakeWatchitlaterClient{hlsPlaylistErr: tc.err})
		if rec := serveRandoreadHLS(h, "index.m3u8"); rec.Code != tc.want {
			t.Errorf("%v: status = %d, want %d", tc.err, rec.Code, tc.want)
		}
	}
}

func renderedWatchingHTML(t *testing.T, r *watchitlater.Record) string {
	t.Helper()
	h := NewWatchingHandler(&fakeWatchitlaterClient{current: r})
	h.AuthToken = "secret-token"
	req := httptest.NewRequest(http.MethodGet, "/api/watching", nil)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	var body map[string]string
	json.NewDecoder(rec.Body).Decode(&body) //nolint:errcheck
	return body["html"]
}

// With segments available the <video> carries the HLS playlist for
// hls-player.js, keeps the MP4 <source> as the fallback, and doesn't
// preload the MP4's (multi-MB) index that HLS makes unnecessary.
func TestWatchingServeHTTP_AddsHLSSourceWhenAvailable(t *testing.T) {
	html := renderedWatchingHTML(t, &watchitlater.Record{
		Staged: true, VideoID: "vid1", Title: "T",
		VideoURL: "api/watching/video?v=1", ThumbnailURL: "api/watching/thumbnail?v=1",
		HLSURL: "api/watching/hls/index.m3u8?v=1",
	})

	if !strings.Contains(html, `data-hls-src="api/watching/hls/index.m3u8?v=1&amp;token=secret-token"`) {
		t.Errorf("missing data-hls-src with token: %s", html)
	}
	if !strings.Contains(html, `<source src="api/watching/video?v=1&amp;token=secret-token">`) {
		t.Errorf("MP4 fallback <source> missing: %s", html)
	}
	if !strings.Contains(html, `preload="none"`) {
		t.Errorf("want preload=none when HLS is available: %s", html)
	}
}

func TestWatchingServeHTTP_NoHLSSourceWithoutHLSURL(t *testing.T) {
	html := renderedWatchingHTML(t, &watchitlater.Record{
		Staged: true, VideoID: "vid1", Title: "T",
		VideoURL: "api/watching/video", ThumbnailURL: "api/watching/thumbnail",
	})

	if strings.Contains(html, "data-hls-src") {
		t.Errorf("unexpected data-hls-src: %s", html)
	}
	if !strings.Contains(html, `preload="metadata"`) {
		t.Errorf("want preload=metadata for MP4-only: %s", html)
	}
}
