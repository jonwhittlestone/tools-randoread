package main

// The oh-two bar must stay above the on-screen keyboard — see
// main-randoread.md §05.10. Like pwa_test.go, these go through newMux().

import (
	"regexp"
	"strings"
	"testing"
)

func TestIndex_ViewportResizesContentForKeyboard(t *testing.T) {
	body := getPath(t, newMux(testConfig(t)), "/").Body.String()
	meta := regexp.MustCompile(`<meta name="viewport" content="([^"]*)"`).FindStringSubmatch(body)
	if meta == nil {
		t.Fatal("index.html has no viewport meta")
	}
	// Chrome on Android otherwise only shrinks the visual viewport when the
	// keyboard opens, leaving position:fixed elements underneath it.
	if !strings.Contains(meta[1], "interactive-widget=resizes-content") {
		t.Errorf("viewport %q should include interactive-widget=resizes-content", meta[1])
	}
}

func TestIndex_LoadsKeyboardInsetFallback(t *testing.T) {
	body := getPath(t, newMux(testConfig(t)), "/").Body.String()
	if !strings.Contains(body, `<script src="keyboard-inset.js"></script>`) {
		t.Error("index.html should load keyboard-inset.js")
	}
}

func TestStyle_JournalBarRidesAboveKeyboardInset(t *testing.T) {
	css := getPath(t, newMux(testConfig(t)), "/style.css").Body.String()
	block := regexp.MustCompile(`(?s)\n\.journal-bar \{(.*?)\}`).FindStringSubmatch(css)
	if block == nil {
		t.Fatal("style.css has no .journal-bar rule")
	}
	if !strings.Contains(block[1], "var(--keyboard-inset, 0px)") {
		t.Errorf(".journal-bar's bottom should add var(--keyboard-inset, 0px); rule is:%s", block[1])
	}
}
