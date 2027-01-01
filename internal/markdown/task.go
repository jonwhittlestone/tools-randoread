package markdown

import "errors"

// ErrTaskMismatch: stub for the red commit.
var ErrTaskMismatch = errors.New("task mismatch")

// Task: stub for the red commit.
type Task struct {
	Key     string
	Checked bool
}

// Tasks: stub for the red commit.
func Tasks(source string) []Task { return nil }

// SetTaskCheckbox: stub for the red commit.
func SetTaskCheckbox(source string, index int, checked bool, key string) (string, error) {
	return source, nil
}
