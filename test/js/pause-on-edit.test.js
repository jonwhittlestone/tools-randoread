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
