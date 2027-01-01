package markdown

import (
	"crypto/sha1"
	"encoding/hex"
	"errors"
	"fmt"
	"regexp"
	"strings"
)

// Task-list checkboxes ("- [ ] milk") in a note, made tickable from the apps
// (main-randoread.md 05.18, D59–D60). The state lives in the markdown itself,
// so a tick shows in Obsidian and on every device.
//
// Boxes are numbered 0, 1, 2… in document order by walking the source lines
// (skipping frontmatter and fenced code, as the table boxes in checkbox.go
// do). Render stamps each goldmark task <input> with that number and a key: a
// short hash of the item's line without its box. SetTaskCheckbox only writes
// when the line at that number still has that key, so if the note changed
// since the app loaded it (or the walk and goldmark ever disagree), nothing is
// written and the app reloads instead of ticking the wrong line.

// ErrTaskMismatch means the numbered task isn't there, or its line changed.
var ErrTaskMismatch = errors.New("task not found or changed; reload the note")

// taskLine matches a GFM task item: optional quote markers, a bullet or
// number, whitespace, then the box. Groups: 1 everything before the box, 2 the
// box's mark.
var taskLine = regexp.MustCompile(`^(\s*(?:>\s*)*(?:[-*+]|\d{1,9}[.)])[ \t]+)\[([ xX])\](?:[ \t]|$)`)

// Task is one checklist item in the source.
type Task struct {
	Line    int    // 0-based line number in the source
	Key     string // see keyFor
	Checked bool
}

// Tasks lists the note's task items in document order.
func Tasks(source string) []Task {
	lines := strings.Split(source, "\n")
	var tasks []Task
	inFence := false
	for i := frontmatterEnd(lines); i < len(lines); i++ {
		line := lines[i]
		if strings.HasPrefix(strings.TrimSpace(line), "```") {
			inFence = !inFence
			continue
		}
		if inFence {
			continue
		}
		if m := taskLine.FindStringSubmatchIndex(line); m != nil {
			mark := line[m[4]:m[5]]
			tasks = append(tasks, Task{Line: i, Key: keyFor(line, m[3]), Checked: mark != " "})
		}
	}
	return tasks
}

// keyFor hashes the line minus its three-character box, which starts at
// boxStart, so the key doesn't change when the item is ticked.
func keyFor(line string, boxStart int) string {
	sum := sha1.Sum([]byte(line[:boxStart] + line[boxStart+3:]))
	return hex.EncodeToString(sum[:4])
}

// SetTaskCheckbox returns source with its index-th task ticked or unticked,
// changing only that box's mark. It returns ErrTaskMismatch if there's no
// such task or its key differs (the note changed since it was rendered).
func SetTaskCheckbox(source string, index int, checked bool, key string) (string, error) {
	tasks := Tasks(source)
	if index < 0 || index >= len(tasks) {
		return "", fmt.Errorf("%w (task %d of %d)", ErrTaskMismatch, index, len(tasks))
	}
	t := tasks[index]
	if t.Key != key {
		return "", fmt.Errorf("%w (task %d)", ErrTaskMismatch, index)
	}
	if t.Checked == checked {
		return source, nil
	}
	lines := strings.Split(source, "\n")
	line := lines[t.Line]
	m := taskLine.FindStringSubmatchIndex(line)
	mark := " "
	if checked {
		mark = "x"
	}
	lines[t.Line] = line[:m[4]] + mark + line[m[5]:]
	return strings.Join(lines, "\n"), nil
}

// goldmarkTaskBox is the <input> goldmark's GFM extension writes for a task item.
var goldmarkTaskBox = regexp.MustCompile(`<input (checked="" )?disabled="" type="checkbox">`)

// numberTasks stamps each goldmark task box in html with its index and key.
// If the count differs from the source walk, it stamps none: the boxes stay
// read-only rather than risk ticking the wrong line.
func numberTasks(html, source string) string {
	tasks := Tasks(source)
	if len(goldmarkTaskBox.FindAllStringIndex(html, -1)) != len(tasks) {
		return html
	}
	n := 0
	return goldmarkTaskBox.ReplaceAllStringFunc(html, func(box string) string {
		t := tasks[n]
		n++
		return fmt.Sprintf(`%s data-task-index="%d" data-task-key="%s">`, strings.TrimSuffix(box, ">"), n-1, t.Key)
	})
}
