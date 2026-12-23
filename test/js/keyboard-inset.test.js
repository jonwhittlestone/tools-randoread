// main-randoread.md 05.10 — keep the oh-two bar above the on-screen keyboard
// where the browser ignores interactive-widget=resizes-content (Safari,
// Firefox). keyboardInset works out how much of the layout viewport the
// keyboard covers, from the visualViewport API; watchKeyboardInset keeps the
// --keyboard-inset CSS variable that .journal-bar's bottom adds up to date.
// Run with `make test-js` (or `node --test "test/js/*.test.js"`).
"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const { loadStaticScript } = require("./fake-dom");

const api = loadStaticScript("keyboard-inset.js");

test("no visualViewport (old browser): no inset", () => {
  assert.equal(api.keyboardInset(800, undefined), 0);
});

test("keyboard closed: the visual viewport is the whole window", () => {
  assert.equal(api.keyboardInset(800, { height: 800, offsetTop: 0 }), 0);
});

test("keyboard open over the page: inset is the covered height", () => {
  assert.equal(api.keyboardInset(800, { height: 450, offsetTop: 0 }), 350);
});

test("visual viewport scrolled down inside the page: that part isn't covered", () => {
  assert.equal(api.keyboardInset(800, { height: 450, offsetTop: 100 }), 250);
});

test("Chrome with resizes-content shrinks the window too: no double lift", () => {
  assert.equal(api.keyboardInset(450, { height: 450, offsetTop: 0 }), 0);
});

test("never negative, and whole pixels", () => {
  assert.equal(api.keyboardInset(800, { height: 820, offsetTop: 0 }), 0);
  assert.equal(api.keyboardInset(800, { height: 449.6, offsetTop: 0 }), 350);
});

function fakeWindow(innerHeight, vv) {
  const listeners = {};
  const props = {};
  return {
    innerHeight,
    visualViewport: Object.assign(vv, {
      addEventListener: (type, fn) => (listeners[type] = listeners[type] || []).push(fn),
    }),
    root: { style: { setProperty: (k, v) => (props[k] = v) } },
    fire: (type) => (listeners[type] || []).forEach((fn) => fn()),
    props,
  };
}

test("watch sets --keyboard-inset at once and on every resize and scroll", () => {
  const w = fakeWindow(800, { height: 800, offsetTop: 0 });
  api.watchKeyboardInset(w, w.root);
  assert.equal(w.props["--keyboard-inset"], "0px");

  w.visualViewport.height = 500;
  w.fire("resize");
  assert.equal(w.props["--keyboard-inset"], "300px");

  w.visualViewport.offsetTop = 50;
  w.fire("scroll");
  assert.equal(w.props["--keyboard-inset"], "250px");
});

test("watch without visualViewport does nothing", () => {
  const props = {};
  api.watchKeyboardInset({ innerHeight: 800 }, { style: { setProperty: (k, v) => (props[k] = v) } });
  assert.deepEqual(props, {});
});
