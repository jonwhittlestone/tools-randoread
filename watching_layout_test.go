package main

import (
	"strings"
	"testing"
)

// main-randoread.md 05.11 (D21): the video pauses when the notes editor gets focus.
func TestIndex_LoadsPauseOnEdit(t *testing.T) {
	body := getPath(t, newMux(testConfig(t)), "/").Body.String()
	if !strings.Contains(body, `<script src="pause-on-edit.js"></script>`) {
		t.Error("index.html should load pause-on-edit.js")
	}
}
