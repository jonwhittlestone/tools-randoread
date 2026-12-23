package main

// Each oh-two draft's apply carries one applyID, so the server writes it
// once however often the browser retries (main-randoread.md §05.13).

import (
	"os"
	"strings"
	"testing"
)

func TestIndex_LoadsApplyIDBeforeJournal(t *testing.T) {
	body := getPath(t, newMux(testConfig(t)), "/").Body.String()
	id := strings.Index(body, `<script src="apply-id.js"></script>`)
	journal := strings.Index(body, `<script src="journal.js"></script>`)
	if id < 0 || id > journal {
		t.Error("index.html should load apply-id.js before journal.js")
	}
}

func TestJournalJS_SendsTheDraftsApplyID(t *testing.T) {
	src, err := os.ReadFile("static/journal.js")
	if err != nil {
		t.Fatal(err)
	}
	for _, want := range []string{`applyID: window.newApplyID()`, `formData.append("applyID", draft.applyID)`} {
		if !strings.Contains(string(src), want) {
			t.Errorf("journal.js should contain %s", want)
		}
	}
}
