// main-randoread.md 05.11 (D21) — voice typing hears the video through the
// phone's mic, and no app can filter what the keyboard's recognizer hears. So
// the video pauses when the notes editor gets focus. One delegated focusin
// listener on body covers each new video and its freshly built textarea.
"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const { FakeElement, loadStaticScript, dispatch } = require("./fake-dom");

function page(playing) {
  const window = loadStaticScript("pause-on-edit.js");
  const watching = new FakeElement("div");
  watching.className = "watching";
  const video = new FakeElement("video");
  video.paused = !playing;
  video.pauses = 0;
  video.pause = () => { video.paused = true; video.pauses++; };
  const notes = new FakeElement("div");
  notes.className = "watching-notes";
  const textarea = new FakeElement("textarea");
  textarea.className = "watching-notes-textarea";
  const search = new FakeElement("input");
  search.className = "watching-notes-picker-input";
  notes.appendChild(textarea);
  notes.appendChild(search);
  watching.appendChild(video);
  watching.appendChild(notes);
  window.document.body.appendChild(watching);
  return { window, video, textarea, search };
}

test("focusing the notes editor pauses a playing video", () => {
  const { window, video, textarea } = page(true);
  dispatch(window.document.body, "focusin", { target: textarea });
  assert.equal(video.paused, true);
});

test("an already paused video isn't paused again", () => {
  const { window, video, textarea } = page(false);
  dispatch(window.document.body, "focusin", { target: textarea });
  assert.equal(video.pauses, 0);
});

test("focusing anything else (the link search) leaves it playing", () => {
  const { window, video, search } = page(true);
  dispatch(window.document.body, "focusin", { target: search });
  assert.equal(video.paused, false);
});

// 05.11 (D22): while the editor has focus, the header hides and the paused
// video shrinks, so the keyboard leaves room to see what you type. Play
// brings the video back to full size; leaving the editor brings the header back.
test("focusing the editor hides the header and shrinks the video", () => {
  const { window, textarea } = page(true);
  dispatch(window.document.body, "focusin", { target: textarea });
  assert.equal(window.document.body.classList.contains("notes-editing"), true);
  assert.equal(window.document.body.classList.contains("video-shrunk"), true);
});

test("pressing play while editing brings the video back to full size, header still hidden", () => {
  const { window, textarea, video } = page(true);
  dispatch(window.document.body, "focusin", { target: textarea });
  dispatch(window.document.body, "play", { target: video });
  assert.equal(window.document.body.classList.contains("video-shrunk"), false);
  assert.equal(window.document.body.classList.contains("notes-editing"), true);
});

test("leaving the editor brings everything back", () => {
  const { window, textarea } = page(true);
  dispatch(window.document.body, "focusin", { target: textarea });
  dispatch(window.document.body, "focusout", { target: textarea });
  assert.equal(window.document.body.classList.contains("notes-editing"), false);
  assert.equal(window.document.body.classList.contains("video-shrunk"), false);
});

test("focusing the link search changes nothing", () => {
  const { window, search } = page(true);
  dispatch(window.document.body, "focusin", { target: search });
  assert.equal(window.document.body.classList.contains("notes-editing"), false);
});

// Jon's smoke test: after play, the editor can keep focus, so focusin never
// fires again. Typing (or dictating) into it while the video plays pauses it
// and shrinks it again.
test("typing in the editor while the video plays pauses and shrinks it again", () => {
  const { window, video, textarea } = page(true);
  dispatch(window.document.body, "focusin", { target: textarea });
  video.paused = false; // pressed play; the editor kept focus
  dispatch(window.document.body, "play", { target: video });
  dispatch(window.document.body, "input", { target: textarea });
  assert.equal(video.paused, true);
  assert.equal(window.document.body.classList.contains("video-shrunk"), true);
});
