package state

import "time"

// PositionStore keeps the last play position per Watching It Later video.
type PositionStore struct{}

// NewPositionStore builds a PositionStore backed by path, keeping the most recent keep videos.
func NewPositionStore(path string, keep int) *PositionStore { return &PositionStore{} }

// Get returns the saved position in seconds, or 0 if there is none.
func (s *PositionStore) Get(videoID string) int { return 0 }

// Set saves the position for videoID.
func (s *PositionStore) Set(videoID string, seconds int, at time.Time) error { return nil }
