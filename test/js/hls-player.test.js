// main-randoread.md 06.02 — Watching It Later plays the HLS stream when the
// server has one (data-hls-src), falling back to the MP4 <source>.
// Run with `make test-js`.
"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const { FakeElement, loadStaticScript, dispatch } = require("./fake-dom");

const HLS = "api/watching/hls/index.m3u8?v=1&token=t";
const MP4 = "api/watching/video?v=1&token=t";

function watchingVideo({ native = "", hls = HLS } = {}) {
  const container = new FakeElement("div");
  const video = container.appendChild(new FakeElement("video"));
  if (hls) video.setAttribute("data-hls-src", hls);
  video.preload = hls ? "none" : "metadata";
  video.paused = true; // like a real, not-yet-played <video>
  video.currentTime = 0;
  video.canPlayType = (type) => (type === "application/vnd.apple.mpegurl" ? native : "");
  const source = video.appendChild(new FakeElement("source"));
  source.setAttribute("src", MP4);
  return { container, video };
}

// A stand-in for the hls.js library's Hls class.
function fakeHlsClass({ supported = true } = {}) {
  const instances = [];
  class Hls {
    static isSupported() {
      return supported;
    }
    constructor(config) {
      this.config = config;
      this.handlers = {};
      this.destroyed = false;
      instances.push(this);
    }
    loadSource(src) {
      this.src = src;
    }
    attachMedia(video) {
      this.video = video;
    }
    on(event, fn) {
      this.handlers[event] = fn;
    }
    destroy() {
      this.destroyed = true;
    }
  }
  Hls.Events = { ERROR: "hlsError" };
  return { Hls, instances };
}

function setup() {
  return loadStaticScript("hls-player.js");
}

test("attachHlsPlayers is exposed on window", () => {
  assert.equal(typeof setup().attachHlsPlayers, "function");
});

test("native HLS (Safari/iOS): plays the playlist directly, never loads hls.js", async () => {
  const window = setup();
  const { container, video } = watchingVideo({ native: "maybe" });
  let loaded = false;

  await window.attachHlsPlayers(container, { loadHls: async () => ((loaded = true), null) });

  assert.equal(video.src, HLS);
  assert.equal(video.preload, "metadata");
  assert.equal(loaded, false);
});

test("native HLS error falls back to the MP4", async () => {
  const window = setup();
  const { container, video } = watchingVideo({ native: "probably" });
  await window.attachHlsPlayers(container, { loadHls: async () => null });

  dispatch(video, "error");

  assert.equal(video.src, MP4);
});

test("no native HLS: loads hls.js and attaches it to the video", async () => {
  const window = setup();
  const { container, video } = watchingVideo();
  const { Hls, instances } = fakeHlsClass();

  await window.attachHlsPlayers(container, { loadHls: async () => Hls });

  assert.equal(instances.length, 1);
  assert.equal(instances[0].src, HLS);
  assert.equal(instances[0].video, video);
  assert.equal(video.src, undefined, "hls.js owns the media source, not video.src");
});

test("a fatal hls.js error destroys it and falls back to the MP4", async () => {
  const window = setup();
  const { container, video } = watchingVideo();
  const { Hls, instances } = fakeHlsClass();
  await window.attachHlsPlayers(container, { loadHls: async () => Hls });

  instances[0].handlers[Hls.Events.ERROR]("hlsError", { fatal: true, type: "networkError" });

  assert.equal(instances[0].destroyed, true);
  assert.equal(video.src, MP4);
  assert.equal(video.preload, "metadata");
});

test("a non-fatal hls.js error is left for hls.js to recover from", async () => {
  const window = setup();
  const { container, video } = watchingVideo();
  const { Hls, instances } = fakeHlsClass();
  await window.attachHlsPlayers(container, { loadHls: async () => Hls });

  instances[0].handlers[Hls.Events.ERROR]("hlsError", { fatal: false });

  assert.equal(instances[0].destroyed, false);
  assert.equal(video.src, undefined);
});

test("neither native HLS nor hls.js support: keeps the MP4 and re-enables its preload", async () => {
  const window = setup();
  for (const loadHls of [async () => null, async () => fakeHlsClass({ supported: false }).Hls]) {
    const { container, video } = watchingVideo();
    await window.attachHlsPlayers(container, { loadHls });
    assert.equal(video.src, undefined);
    assert.equal(video.preload, "metadata");
  }
});

test("videos without data-hls-src are left alone", async () => {
  const window = setup();
  const { container, video } = watchingVideo({ hls: null, native: "maybe" });
  let loaded = false;

  await window.attachHlsPlayers(container, { loadHls: async () => ((loaded = true), null) });

  assert.equal(video.src, undefined);
  assert.equal(loaded, false);
});

// app.js replaces the Watching markup wholesale on every render; the old
// <video>'s hls.js instance would otherwise keep buffering in the background.
test("re-rendering destroys hls.js instances whose video is gone", async () => {
  const window = setup();
  const { Hls, instances } = fakeHlsClass();
  const first = watchingVideo();
  await window.attachHlsPlayers(first.container, { loadHls: async () => Hls });

  first.video.isConnected = false;
  const second = watchingVideo();
  second.video.isConnected = true;
  await window.attachHlsPlayers(second.container, { loadHls: async () => Hls });

  assert.equal(instances[0].destroyed, true);
  assert.equal(instances[1].destroyed, false);
});

// Found in the WebKit smoke test: tapping play before hls.js has loaded
// starts the MP4 <source>; attaching hls.js afterwards swapped the source
// under the playing video, resetting it to 0:00 and pausing it.
test("if the MP4 already started before hls.js loaded, keep playing the MP4", async () => {
  const window = setup();
  const { Hls, instances } = fakeHlsClass();
  for (const state of [{ paused: false, currentTime: 0 }, { paused: true, currentTime: 12 }]) {
    const { container, video } = watchingVideo();
    video.paused = true;
    video.currentTime = 0;
    await window.attachHlsPlayers(container, {
      loadHls: async () => {
        Object.assign(video, state); // the user hit play while hls.js was loading
        return Hls;
      },
    });
    assert.equal(instances.length, 0, `state ${JSON.stringify(state)}: hls.js must not take over`);
  }
});

test("a video that hasn't started yet still switches to hls.js", async () => {
  const window = setup();
  const { container, video } = watchingVideo();
  video.paused = true;
  video.currentTime = 0;
  const { Hls, instances } = fakeHlsClass();

  await window.attachHlsPlayers(container, { loadHls: async () => Hls });

  assert.equal(instances.length, 1);
});

// Found in the WebKit smoke test: with hls.js's default retry policy a
// stream whose segments keep failing takes ~30s to go fatal, so the MP4
// fallback came far too late. Fewer, quicker retries — a few seconds.
test("segment load errors give up after a few quick retries, so the MP4 fallback is prompt", async () => {
  const window = setup();
  const { container } = watchingVideo();
  const { Hls, instances } = fakeHlsClass();

  await window.attachHlsPlayers(container, { loadHls: async () => Hls });

  const retry = instances[0].config.fragLoadPolicy.default.errorRetry;
  assert.ok(retry.maxNumRetry <= 3, `maxNumRetry ${retry.maxNumRetry}`);
  let worstCase = 0;
  for (let i = 0; i < retry.maxNumRetry; i++) {
    worstCase += Math.min(retry.retryDelayMs * 2 ** i, retry.maxRetryDelayMs);
  }
  assert.ok(worstCase <= 5000, `worst-case retry wait ${worstCase}ms`);
});

// Found in the WebKit smoke test: switching src to the MP4 aborts the
// user's pending play(), leaving the fallback paused until tapped again.
test("falling back mid-play resumes playback on the MP4", async () => {
  const window = setup();
  const { Hls, instances } = fakeHlsClass();
  for (const [wasPaused, wantPlay] of [[false, 1], [true, 0]]) {
    const { container, video } = watchingVideo();
    let plays = 0;
    video.play = () => ((plays += 1), Promise.resolve());
    await window.attachHlsPlayers(container, { loadHls: async () => Hls });

    video.paused = wasPaused;
    instances[instances.length - 1].handlers[Hls.Events.ERROR]("hlsError", { fatal: true });

    assert.equal(video.src, MP4);
    assert.equal(plays, wantPlay, `paused=${wasPaused}`);
  }
});

// Found in the WebKit smoke test: with ManagedMediaSource, hls.js removes
// the <video>'s <source> children when it attaches, so a fallback that
// looked the MP4 up at error time found nothing and silently did nothing.
test("fallback still finds the MP4 after hls.js has removed the <source> elements", async () => {
  const window = setup();
  const { Hls, instances } = fakeHlsClass();
  const realAttach = Hls.prototype.attachMedia;
  Hls.prototype.attachMedia = function (video) {
    video.children = []; // what hls.js does under ManagedMediaSource
    return realAttach.call(this, video);
  };
  const { container, video } = watchingVideo();
  await window.attachHlsPlayers(container, { loadHls: async () => Hls });

  instances[0].handlers[Hls.Events.ERROR]("hlsError", { fatal: true });

  assert.equal(video.src, MP4);
});

// Found in the WebKit smoke test: hls.destroy() detaches by calling
// video.load(), which resets paused to true — so "was it playing?" must be
// read before destroying, or the MP4 fallback never resumes.
test("resumes on the MP4 even though hls.destroy() resets paused", async () => {
  const window = setup();
  const { Hls, instances } = fakeHlsClass();
  const { container, video } = watchingVideo();
  let plays = 0;
  video.play = () => ((plays += 1), Promise.resolve());
  await window.attachHlsPlayers(container, { loadHls: async () => Hls });
  instances[0].destroy = function () {
    this.destroyed = true;
    video.paused = true; // what the real detach's video.load() does
  };

  video.paused = false;
  instances[0].handlers[Hls.Events.ERROR]("hlsError", { fatal: true });

  assert.equal(video.src, MP4);
  assert.equal(plays, 1);
});

// Found live on Android (Vivaldi/Chromium, 2026-12-15): canPlayType says
// "maybe" for HLS, but Android's native HLS player can't play fMP4
// segments (#EXT-X-MAP) — it fetched the playlist, never a segment, and
// errored with a broken-video icon. hls.js's recommended order: use hls.js
// wherever Media Source Extensions exist; native only where they don't
// (older iPhones, whose Safari plays fMP4 HLS fine).
for (const mse of ["MediaSource", "ManagedMediaSource"]) {
  test(`with ${mse}, hls.js is used even when canPlayType claims native HLS`, async () => {
    const window = setup();
    window[mse] = function () {};
    const { container, video } = watchingVideo({ native: "maybe" });
    const { Hls, instances } = fakeHlsClass();

    await window.attachHlsPlayers(container, { loadHls: async () => Hls });

    assert.equal(instances.length, 1);
    assert.equal(video.src, undefined, "native src must not be set");
  });
}

test("with MSE but hls.js unavailable, falls back to native HLS if offered", async () => {
  const window = setup();
  window.MediaSource = function () {};
  const { container, video } = watchingVideo({ native: "maybe" });

  await window.attachHlsPlayers(container, { loadHls: async () => null });

  assert.equal(video.src, HLS);
});

test("without MSE, native HLS is used and hls.js is never loaded", async () => {
  const window = setup(); // no MediaSource on this window
  const { container, video } = watchingVideo({ native: "maybe" });
  let loaded = false;

  await window.attachHlsPlayers(container, { loadHls: async () => ((loaded = true), null) });

  assert.equal(video.src, HLS);
  assert.equal(loaded, false);
});
