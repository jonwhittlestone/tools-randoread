package main

import (
	"regexp"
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

// main-randoread.md 05.11 (D20): while the notes panel is open, the video stays
// pinned at the top of #note-scroll and the notes scroll beneath it.
func TestStyle_VideoPinnedWhileNotesOpen(t *testing.T) {
	css := getPath(t, newMux(testConfig(t)), "/style.css").Body.String()
	block := regexp.MustCompile(`(?s)\n\.watching:has\(\.watching-notes-panel:not\(\.hidden\)\) video \{(.*?)\}`).FindStringSubmatch(css)
	if block == nil {
		t.Fatal("style.css has no rule pinning .watching video while the notes panel is open")
	}
	for _, want := range []string{"position: sticky", "top: 0"} {
		if !strings.Contains(block[1], want) {
			t.Errorf("the pinned video rule should have %q; rule is:%s", want, block[1])
		}
	}
}

// main-randoread.md 05.11 (D22): while the notes editor has focus the header
// hides, and while the video is paused there it shrinks, leaving the keyboard
// room to show what's typed.
func TestStyle_EditorFocusMakesRoom(t *testing.T) {
	css := getPath(t, newMux(testConfig(t)), "/style.css").Body.String()
	for _, rule := range []struct{ selector, want string }{
		{`body.notes-editing .app-header`, "display: none"},
		{`body.video-shrunk .watching:has(.watching-notes-panel:not(.hidden)) video`, "max-height"},
	} {
		block := regexp.MustCompile(`(?s)\n` + regexp.QuoteMeta(rule.selector) + ` \{(.*?)\}`).FindStringSubmatch(css)
		if block == nil {
			t.Errorf("style.css has no %s rule", rule.selector)
			continue
		}
		if !strings.Contains(block[1], rule.want) {
			t.Errorf("%s should have %q; rule is:%s", rule.selector, rule.want, block[1])
		}
	}
}
