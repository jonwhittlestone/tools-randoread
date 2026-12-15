// main-randoread.md 05.07 — the Daily note opens with every ## collapsed.
// Run with `make test-js` (or `node --test "test/js/*.test.js"`).
"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const { FakeElement, buildContainer, loadStaticScript, click } = require("./fake-dom");

function dailyLike() {
  return buildContainer([
    ["h1", "2026-12-15-W51-Tue"],
    ["p", "intro"],
    ["h2", "Gratitudes"],
    ["ul", "one"],
    ["h2", "Log"],
    ["p", "entry"],
    ["h3", "Vent"],
    ["p", "vent text"],
    ["h2", "Todo"],
    ["ul", "task"],
  ]);
}

function setup() {
  const window = loadStaticScript("foldable-headings.js");
  const container = dailyLike();
  window.enhanceFoldableHeadings(container);
  return { window, container };
}

const isCollapsed = (el) => el.classList.contains("heading-section-collapsed");
const isFolded = (el) => el.classList.contains("heading-folded");

test("foldAllHeadings is exposed on window", () => {
  const { window } = setup();
  assert.equal(typeof window.foldAllHeadings, "function");
});

test("folds every heading of the given level, with ▸ arrows and aria-expanded=false", () => {
  const { window, container } = setup();
  window.foldAllHeadings(container, 2);

  const h2s = container.querySelectorAll("h2");
  assert.equal(h2s.length, 3);
  h2s.forEach((h) => {
    assert.ok(isFolded(h), `${h.textContent} should be folded`);
    const toggle = h.querySelector(".heading-fold-toggle");
    assert.equal(toggle.textContent, "▸");
    assert.equal(toggle.getAttribute("aria-expanded"), "false");
  });
});

test("hides each ## section's content, including nested ### and their text", () => {
  const { window, container } = setup();
  window.foldAllHeadings(container, 2);

  const byText = (t) => container.children.find((c) => c.textContent.endsWith(t));
  ["one", "entry", "Vent", "vent text", "task"].forEach((t) =>
    assert.ok(isCollapsed(byText(t)), `"${t}" should be hidden`),
  );
});

test("leaves the H1 and content above the first ## visible, and doesn't fold ###", () => {
  const { window, container } = setup();
  window.foldAllHeadings(container, 2);

  const [h1, intro] = container.children;
  assert.ok(!isFolded(h1));
  assert.ok(!isCollapsed(h1));
  assert.ok(!isCollapsed(intro));
  assert.ok(!isFolded(container.querySelector("h3")));
});

test("is idempotent: already-folded sections stay folded (not a toggle)", () => {
  const { window, container } = setup();
  window.setHeadingFolded(container.querySelector("h2"), true);
  window.foldAllHeadings(container, 2);
  window.foldAllHeadings(container, 2);

  container.querySelectorAll("h2").forEach((h) => assert.ok(isFolded(h)));
});

test("after folding all, the title toggle (05.04) expands everything", () => {
  const { window, container } = setup();
  window.foldAllHeadings(container, 2);

  assert.equal(window.anyHeadingExpanded(container, 2), false);
  assert.equal(window.toggleAllHeadings(container, 2), false); // false = now expanded
  container.querySelectorAll("h2").forEach((h) => assert.ok(!isFolded(h)));
});

test("returns how many headings it folded; copes with none or a missing container", () => {
  const { window, container } = setup();
  assert.equal(window.foldAllHeadings(container, 2), 3);
  assert.equal(window.foldAllHeadings(buildContainer([["p", "no headings"]]), 2), 0);
  assert.equal(window.foldAllHeadings(null, 2), 0);
});

// "the user must click the heading or the arrow to expand"
test("clicking the heading itself (not just the arrow) toggles its section", () => {
  const { window, container } = setup();
  window.foldAllHeadings(container, 2);
  const log = container.querySelectorAll("h2")[1];

  click(window, log);
  assert.ok(!isFolded(log), "first click expands");
  assert.equal(log.querySelector(".heading-fold-toggle").textContent, "▾");

  click(window, log);
  assert.ok(isFolded(log), "second click folds again");
});

test("clicking the arrow still toggles exactly once", () => {
  const { window, container } = setup();
  window.foldAllHeadings(container, 2);
  const log = container.querySelectorAll("h2")[1];

  click(window, log.querySelector(".heading-fold-toggle"));
  assert.ok(!isFolded(log));
});

test("clicking a link inside a heading follows the link, not the fold", () => {
  const { window, container } = setup();
  window.foldAllHeadings(container, 2);
  const log = container.querySelectorAll("h2")[1];
  const link = log.appendChild(new FakeElement("a"));

  click(window, link);
  assert.ok(isFolded(log));
});

test("foldable headings are marked so CSS can show a pointer cursor", () => {
  const { container } = setup();
  container.querySelectorAll("h1, h2, h3").forEach((h) =>
    assert.ok(h.classList.contains("heading-foldable")),
  );
});
