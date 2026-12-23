// main-randoread.md 05.13 — each oh-two draft gets one applyID, sent with
// every apply attempt, so the server writes the entry once however often
// the browser retries. newApplyID makes one.
// Run with `make test-js` (or `node --test "test/js/*.test.js"`).
"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const { loadStaticScript } = require("./fake-dom");

test("newApplyID gives a non-empty string, different each time", () => {
  const { newApplyID } = loadStaticScript("apply-id.js");
  const ids = new Set(Array.from({ length: 200 }, () => newApplyID()));
  assert.equal(ids.size, 200);
  for (const id of ids) assert.match(id, /^[0-9a-z-]{16,}$/);
});
