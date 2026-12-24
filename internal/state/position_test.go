package state

import (
	"path/filepath"
	"testing"
	"time"
)

// Watching It Later play positions (design doc 05.16.02, D50).
func TestPositionStoreRoundTrip(t *testing.T) {
	path := filepath.Join(t.TempDir(), "positions.json")
	at := time.Date(2026, 12, 24, 9, 0, 0, 0, time.UTC)

	if got := NewPositionStore(path, 50).Get("vid1"); got != 0 {
		t.Fatalf("missing file: got %d, want 0", got)
	}
	if err := NewPositionStore(path, 50).Set("vid1", 757, at); err != nil {
		t.Fatal(err)
	}
	// A fresh store reads what the last one wrote, as after a redeploy.
	if got := NewPositionStore(path, 50).Get("vid1"); got != 757 {
		t.Fatalf("got %d, want 757", got)
	}
	if got := NewPositionStore(path, 50).Get("other"); got != 0 {
		t.Fatalf("unknown video: got %d, want 0", got)
	}
}

func TestPositionStoreKeepsOnlyTheMostRecent(t *testing.T) {
	s := NewPositionStore(filepath.Join(t.TempDir(), "positions.json"), 2)
	at := time.Date(2026, 12, 24, 9, 0, 0, 0, time.UTC)
	s.Set("oldest", 10, at)                  //nolint:errcheck
	s.Set("middle", 20, at.Add(time.Minute)) //nolint:errcheck
	s.Set("newest", 30, at.Add(time.Hour))   //nolint:errcheck

	if got := s.Get("oldest"); got != 0 {
		t.Errorf("oldest should be dropped, got %d", got)
	}
	if s.Get("middle") != 20 || s.Get("newest") != 30 {
		t.Errorf("the two most recent should stay: middle=%d newest=%d", s.Get("middle"), s.Get("newest"))
	}
}
