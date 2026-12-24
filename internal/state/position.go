package state

import (
	"encoding/json"
	"os"
	"sort"
	"sync"
	"time"
)

// Position is where a Watching It Later video got to, and when that was saved.
type Position struct {
	Seconds int       `json:"seconds"`
	SavedAt time.Time `json:"saved_at"`
}

// PositionStore keeps the last play position per Watching It Later video in
// a JSON file (design doc 05.16.02, D50), so the phone and the web resume
// from the same point across restarts. Only the most recent Keep videos stay.
type PositionStore struct {
	Path string
	Keep int
	mu   sync.Mutex
}

// NewPositionStore builds a PositionStore backed by path, keeping the most recent keep videos.
func NewPositionStore(path string, keep int) *PositionStore {
	return &PositionStore{Path: path, Keep: keep}
}

// Get returns the saved position in seconds, or 0 if there is none (or the file can't be read).
func (s *PositionStore) Get(videoID string) int {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.load()[videoID].Seconds
}

// Set saves the position for videoID, dropping the oldest videos beyond Keep.
func (s *PositionStore) Set(videoID string, seconds int, at time.Time) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	all := s.load()
	all[videoID] = Position{Seconds: seconds, SavedAt: at}
	if len(all) > s.Keep {
		ids := make([]string, 0, len(all))
		for id := range all {
			ids = append(ids, id)
		}
		sort.Slice(ids, func(i, j int) bool { return all[ids[i]].SavedAt.After(all[ids[j]].SavedAt) })
		for _, id := range ids[s.Keep:] {
			delete(all, id)
		}
	}
	data, err := json.MarshalIndent(all, "", "  ")
	if err != nil {
		return err
	}
	return os.WriteFile(s.Path, data, 0o600)
}

func (s *PositionStore) load() map[string]Position {
	all := map[string]Position{}
	if data, err := os.ReadFile(s.Path); err == nil {
		json.Unmarshal(data, &all) //nolint:errcheck // a damaged file starts afresh
	}
	return all
}
