// main-randoread.md 05.18 (D59–D61) — ticking a Daily checklist item saves it
// into the note. Run with `make test-js`.
"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const { FakeElement, loadStaticScript, dispatch } = require("./fake-dom");

const PATH = "/v/periodic/daily/2026-08-14-W33-Fri.md";

function box(container, index, key, checked) {
  const li = container.appendChild(new FakeElement("li"));
  const input = li.appendChild(new FakeElement("input"));
  input.setAttribute("type", "checkbox");
  input.setAttribute("data-task-index", String(index));
  input.setAttribute("data-task-key", key);
  input.checked = checked;
  input.disabled = true;
  return input;
}

function page(reply = { ok: true, status: 200 }) {
  const window = loadStaticScript("daily-tasks.js");
  const posts = [];
  let answer = () => Promise.resolve({ ok: reply.ok, status: reply.status, json: () => Promise.resolve({}) });
  window.fetch = (url, opts) => { posts.push({ url, opts, body: JSON.parse(opts.body) }); return answer(); };
  window.localStorage = { getItem: () => "tok" };
  const container = new FakeElement("div");
  const plain = container.appendChild(new FakeElement("input")); // a table box: not ours
  plain.setAttribute("type", "checkbox");
  plain.disabled = true;
  const a = box(container, 0, "aaaa1111", false);
  const b = box(container, 1, "bbbb2222", true);
  let stale = 0;
  window.attachDailyTasks(container, PATH, () => { stale++; });
  return { window, posts, a, b, plain, stale: () => stale, setAnswer: (f) => { answer = f; } };
}

const settle = () => new Promise((r) => setTimeout(r, 0));

test("task boxes become tickable; other checkboxes stay read-only", () => {
  const { a, b, plain } = page();
  assert.equal(a.disabled, false);
  assert.equal(b.disabled, false);
  assert.equal(plain.disabled, true);
});

test("ticking posts the path, index, key and new state with the auth token", async () => {
  const { a, posts } = page();
  a.checked = true;
  dispatch(a, "change");
  await settle();
  assert.equal(posts.length, 1);
  assert.equal(posts[0].url, "api/daily/checkbox");
  assert.equal(posts[0].opts.method, "POST");
  assert.equal(posts[0].opts.headers["X-Auth-Token"], "tok");
  assert.deepEqual(posts[0].body, { path: PATH, index: 0, checked: true, key: "aaaa1111" });
});

test("unticking posts checked: false", async () => {
  const { b, posts } = page();
  b.checked = false;
  dispatch(b, "change");
  await settle();
  assert.deepEqual(posts[0].body, { path: PATH, index: 1, checked: false, key: "bbbb2222" });
});

test("a failed save flips the box back and says so", async () => {
  const { a } = page({ ok: false, status: 502 });
  a.checked = true;
  dispatch(a, "change");
  await settle(); await settle();
  assert.equal(a.checked, false);
  assert.match(a.getAttribute("title") || a.title || "", /Couldn't save/);
  assert.equal(a.disabled, false);
});

test("a network error flips the box back too", async () => {
  const p = page();
  p.setAnswer(() => Promise.reject(new Error("offline")));
  p.a.checked = true;
  dispatch(p.a, "change");
  await settle(); await settle();
  assert.equal(p.a.checked, false);
});

test("409 (note changed, or a new day) flips back and asks for a reload", async () => {
  const p = page({ ok: false, status: 409 });
  p.a.checked = true;
  dispatch(p.a, "change");
  await settle(); await settle();
  assert.equal(p.a.checked, false);
  assert.equal(p.stale(), 1);
});

test("two quick ticks are sent one after the other, not at once", async () => {
  const p = page();
  let release;
  p.setAnswer(() => new Promise((r) => { release = () => r({ ok: true, status: 200, json: () => Promise.resolve({}) }); }));
  p.a.checked = true;
  dispatch(p.a, "change");
  p.b.checked = false;
  dispatch(p.b, "change");
  await settle();
  assert.equal(p.posts.length, 1);
  release();
  await settle(); await settle();
  assert.equal(p.posts.length, 2);
});
