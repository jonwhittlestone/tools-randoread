package markdown

import (
	"flag"
	"net/url"
	"os"
	"path/filepath"
	"testing"
)

var updateGolden = flag.Bool("update", false, "rewrite test/fixtures/api/kitchen-sink.html from the renderer")

// The Android app parses the server's rendered HTML into native blocks
// (main-randoread.md 05.09.04, D2). Its JVM tests read kitchen-sink.html, so
// this golden test keeps that fixture identical to what Render really
// produces: change the renderer, then `go test ./internal/markdown -update`
// and the Android tests show whether the app still understands it.
func TestRender_KitchenSinkGolden(t *testing.T) {
	dir := filepath.Join("..", "..", "test", "fixtures", "api")
	src, err := os.ReadFile(filepath.Join(dir, "kitchen-sink.md"))
	if err != nil {
		t.Fatal(err)
	}
	resolve := func(name string) (string, bool) {
		return "api/asset?" + url.Values{"path": {"/v/assets/" + name}, "token": {"tok"}}.Encode(), true
	}
	got := Render(src, resolve)

	golden := filepath.Join(dir, "kitchen-sink.html")
	if *updateGolden {
		if err := os.WriteFile(golden, []byte(got), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	want, err := os.ReadFile(golden)
	if err != nil {
		t.Fatalf("%v (run with -update to create it)", err)
	}
	if got != string(want) {
		t.Errorf("Render output differs from %s; rerun with -update if the change is intended", golden)
	}
}
