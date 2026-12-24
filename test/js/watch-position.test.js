// main-randoread.md 05.16.02 (D50–D52) — the web player resumes from the
// position the server saved (data-resume-at) and saves where it got to.
// Run with `make test-js`.
"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const { FakeElement, loadStaticScript, dispatch } = require("./fake-dom");

function page({ resumeAt = "757" } = {}) {
  const window = loadStaticScript("watch-position.js");
  const posts = [];
  window.fetch = (url, opts) => { posts.push({ url, opts, body: JSON.parse(opts.body) }); return Promise.resolve({ ok: true }); };
  window.localStorage = { getItem: () => "tok" };
  const container = new FakeElement("div");
  const video = container.appendChild(new FakeElement("video"));
  video.setAttribute("data-video-id", "vid1");
  video.setAttribute("data-resume-at", resumeAt);
  video.currentTime = 0;
  video.paused = true;
  let clock = 0;
  const tick = (ms) => { clock += ms; };
  window.attachWatchPosition(container, () => clock);
  return { window, video, posts, tick };
}

test("once the video's metadata loads it jumps to the saved position", () => {
  const { video } = page();
  dispatch(video, "loadedmetadata");
  assert.equal(video.currentTime, 757);
});

test("only the first load resumes: a later reload of the source doesn't jump back", () => {
  const { video } = page();
  dispatch(video, "loadedmetadata");
  video.currentTime = 800;
  dispatch(video, "loadedmetadata");
  assert.equal(video.currentTime, 800);
});

test("no saved position starts from the beginning", () => {
  const { video } = page({ resumeAt: "0" });
  dispatch(video, "loadedmetadata");
  assert.equal(video.currentTime, 0);
});

test("pausing saves the position with the auth token", () => {
  const { video, posts } = page();
  video.currentTime = 812.4;
  dispatch(video, "pause");
  assert.equal(posts.length, 1);
  assert.equal(posts[0].url, "api/watching/position");
  assert.equal(posts[0].opts.method, "POST");
  assert.equal(posts[0].opts.headers["X-Auth-Token"], "tok");
  assert.equal(posts[0].opts.keepalive, true);
  assert.deepEqual(posts[0].body, { videoID: "vid1", seconds: 812.4 });
});

test("while playing it saves every 10 seconds, not on every timeupdate", () => {
  const { video, posts, tick } = page();
  video.paused = false;
  dispatch(video, "timeupdate");
  tick(4000);
  dispatch(video, "timeupdate");
  assert.equal(posts.length, 1, "the first update saves");
  tick(10000);
  dispatch(video, "timeupdate");
  assert.equal(posts.length, 2);
});

test("a video played to the end is saved as 0, so next time starts from the beginning", () => {
  const { video, posts } = page();
  video.currentTime = 789;
  dispatch(video, "ended");
  assert.equal(posts[posts.length - 1].body.seconds, 0);
});

test("leaving the page saves a playing video", () => {
  const { window, video, posts } = page();
  video.paused = false;
  video.currentTime = 30;
  window.saveWatchPositions();
  assert.equal(posts.length, 1);
  assert.equal(posts[0].body.seconds, 30);
});
