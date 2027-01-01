package markdown

import (
	"errors"
	"regexp"
	"strconv"
	"strings"
	"testing"
)

// A synthetic daily note with a checklist (design doc 05.18, D59–D60).
const shoppingNote = `---
tags: [daily]
---
## Shop

**Fruit & veg**
- [ ] Potatoes, 2 medium
- [x] Red onion, 1
  - [ ] nested: small ones
* [X] Leek
+ [ ] Tomatoes
1. [ ] Lemon
> - [ ] quoted task

` + "```\n- [ ] in a fence\n```\n" + `
- not a task [ ]
- [ ] **bold** [[Link|alias]]
`

var taskInput = regexp.MustCompile(`<input[^>]*type="checkbox"[^>]*data-task-index="(\d+)" data-task-key="([0-9a-f]{8})">`)

func TestRenderNumbersEveryTaskBox(t *testing.T) {
	html := Render([]byte(shoppingNote), resolveNone)
	got := taskInput.FindAllStringSubmatch(html, -1)
	if len(got) != 8 {
		t.Fatalf("expected 8 numbered task boxes, got %d in:\n%s", len(got), html)
	}
	for i, m := range got {
		if m[1] != itoa(i) {
			t.Errorf("box %d has index %s", i, m[1])
		}
	}
	if strings.Count(html, `type="checkbox"`) != 8 {
		t.Errorf("a box without an index slipped through:\n%s", html)
	}
}

func TestTaskKeysMatchTheirSourceLines(t *testing.T) {
	html := Render([]byte(shoppingNote), resolveNone)
	got := taskInput.FindAllStringSubmatch(html, -1)
	tasks := Tasks(shoppingNote)
	if len(tasks) != len(got) {
		t.Fatalf("source walk found %d tasks, renderer %d", len(tasks), len(got))
	}
	for i, m := range got {
		if tasks[i].Key != m[2] {
			t.Errorf("task %d: source key %s, rendered key %s", i, tasks[i].Key, m[2])
		}
	}
	if tasks[0].Checked || !tasks[1].Checked || !tasks[3].Checked {
		t.Errorf("checked states wrong: %+v", tasks)
	}
}

func TestSetTaskCheckboxTicksOnlyThatBox(t *testing.T) {
	key := Tasks(shoppingNote)[0].Key
	out, err := SetTaskCheckbox(shoppingNote, 0, true, key)
	if err != nil {
		t.Fatal(err)
	}
	want := strings.Replace(shoppingNote, "- [ ] Potatoes", "- [x] Potatoes", 1)
	if out != want {
		t.Errorf("unexpected change:\n%s", out)
	}
}

func TestSetTaskCheckboxUnticksNestedQuotedAndUppercase(t *testing.T) {
	tasks := Tasks(shoppingNote)
	out, err := SetTaskCheckbox(shoppingNote, 3, false, tasks[3].Key) // "* [X] Leek"
	if err != nil || !strings.Contains(out, "* [ ] Leek") {
		t.Fatalf("err=%v\n%s", err, out)
	}
	out, err = SetTaskCheckbox(shoppingNote, 2, true, tasks[2].Key) // nested
	if err != nil || !strings.Contains(out, "  - [x] nested: small ones") {
		t.Fatalf("err=%v\n%s", err, out)
	}
	out, err = SetTaskCheckbox(shoppingNote, 6, true, tasks[6].Key) // quoted
	if err != nil || !strings.Contains(out, "> - [x] quoted task") {
		t.Fatalf("err=%v\n%s", err, out)
	}
}

func TestSetTaskCheckboxSkipsFencesAndLooseBrackets(t *testing.T) {
	tasks := Tasks(shoppingNote)
	out, err := SetTaskCheckbox(shoppingNote, 7, true, tasks[7].Key)
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(out, "- [x] **bold** [[Link|alias]]") || !strings.Contains(out, "- [ ] in a fence") || !strings.Contains(out, "- not a task [ ]") {
		t.Errorf("wrong line changed:\n%s", out)
	}
}

func TestSetTaskCheckboxRefusesAStaleKey(t *testing.T) {
	_, err := SetTaskCheckbox(shoppingNote, 0, true, "deadbeef")
	if !errors.Is(err, ErrTaskMismatch) {
		t.Errorf("want ErrTaskMismatch, got %v", err)
	}
}

func TestSetTaskCheckboxRefusesOutOfRange(t *testing.T) {
	for _, i := range []int{-1, 8} {
		if _, err := SetTaskCheckbox(shoppingNote, i, true, "00000000"); !errors.Is(err, ErrTaskMismatch) {
			t.Errorf("index %d: want ErrTaskMismatch, got %v", i, err)
		}
	}
}

// Ticking an already-ticked box is harmless: the same note comes back.
func TestSetTaskCheckboxIsIdempotent(t *testing.T) {
	key := Tasks(shoppingNote)[1].Key
	out, err := SetTaskCheckbox(shoppingNote, 1, true, key)
	if err != nil || out != shoppingNote {
		t.Errorf("err=%v, changed=%v", err, out != shoppingNote)
	}
}

// The key ignores the box itself, so it survives a tick from another device.
func TestTaskKeyIgnoresTheTick(t *testing.T) {
	before := Tasks(shoppingNote)[0].Key
	ticked, _ := SetTaskCheckbox(shoppingNote, 0, true, before)
	if after := Tasks(ticked)[0].Key; after != before {
		t.Errorf("key changed on tick: %s → %s", before, after)
	}
}

func itoa(i int) string { return strconv.Itoa(i) }
