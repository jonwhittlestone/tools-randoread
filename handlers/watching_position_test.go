package handlers

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/jonwhittlestone/tools-randoread/internal/watchitlater"
)

// fakePositions implements PositionKeeper for tests.
type fakePositions struct{ saved map[string]int }

func (f *fakePositions) Get(videoID string) int { return f.saved[videoID] }
func (f *fakePositions) Set(videoID string, seconds int, _ time.Time) error {
	f.saved[videoID] = seconds
	return nil
}

func stagedVid1() *fakeWatchitlaterClient {
	return &fakeWatchitlaterClient{current: &watchitlater.Record{
		Staged: true, VideoID: "vid1", Title: "T", VideoURL: "api/watching/video", ThumbnailURL: "api/watching/thumbnail",
	}}
}

// 05.16.02 (D50): POST /api/watching/position saves where a video got to.
func TestWatchingHandlePositionSaves(t *testing.T) {
	positions := &fakePositions{saved: map[string]int{}}
	h := NewWatchingHandler(stagedVid1())
	h.Positions = positions

	rec := httptest.NewRecorder()
	h.HandlePosition(rec, httptest.NewRequest(http.MethodPost, "/api/watching/position", strings.NewReader(`{"videoID":"vid1","seconds":757.6}`)))

	if rec.Code != http.StatusOK {
		t.Fatalf("status %d: %s", rec.Code, rec.Body.String())
	}
	if positions.saved["vid1"] != 757 {
		t.Errorf("saved %d, want 757 (whole seconds)", positions.saved["vid1"])
	}
}

func TestWatchingHandlePositionRejectsBadInput(t *testing.T) {
	for _, body := range []string{`{"seconds":5}`, `{"videoID":"vid1","seconds":-1}`, `not json`} {
		h := NewWatchingHandler(stagedVid1())
		h.Positions = &fakePositions{saved: map[string]int{}}
		rec := httptest.NewRecorder()
		h.HandlePosition(rec, httptest.NewRequest(http.MethodPost, "/api/watching/position", strings.NewReader(body)))
		if rec.Code != http.StatusBadRequest {
			t.Errorf("%s: status %d, want 400", body, rec.Code)
		}
	}
}

// D52: the staged video carries its saved position, as JSON for the app and in the HTML for the web.
func TestWatchingServeHTTP_StagedRecordCarriesResumeAt(t *testing.T) {
	h := NewWatchingHandler(stagedVid1())
	h.Positions = &fakePositions{saved: map[string]int{"vid1": 757}}

	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/watching", nil))

	var body struct {
		HTML   string `json:"html"`
		Record struct {
			ResumeAt int `json:"resumeAt"`
		} `json:"record"`
	}
	if err := json.NewDecoder(rec.Body).Decode(&body); err != nil {
		t.Fatal(err)
	}
	if body.Record.ResumeAt != 757 {
		t.Errorf("record.resumeAt = %d, want 757", body.Record.ResumeAt)
	}
	if !strings.Contains(body.HTML, `data-video-id="vid1" data-resume-at="757"`) {
		t.Errorf("the <video> should carry its id and resume time: %s", body.HTML)
	}
}
