// main-randoread.md 05.11 (D21) — pause Watching it Later's video when the
// notes editor gets focus. Voice typing is the keyboard's own recognizer
// listening to the mic, which also hears the video from the speaker; no page
// can filter that, so the video stops making sound instead. It isn't resumed:
// press play to carry on. One delegated listener on body (focusin bubbles,
// focus doesn't) covers every video and its freshly built textarea.
(function () {
  "use strict";

  function isEditor(target) {
    return Boolean(target && target.matches && target.matches(".watching-notes-textarea"));
  }

  function pauseVideoFor(target) {
    var watching = target.closest(".watching");
    var video = watching && watching.querySelector("video");
    if (video && !video.paused) video.pause();
  }

  // 05.11 (D22): with the keyboard up there's little room, so while the
  // editor has focus the header hides (notes-editing) and the paused video
  // shrinks (video-shrunk). Play restores the video; leaving the editor
  // restores both.
  var body = document.body;
  body.addEventListener("focusin", function (event) {
    if (!isEditor(event.target)) return;
    pauseVideoFor(event.target);
    body.classList.add("notes-editing");
    body.classList.add("video-shrunk");
  });
  // After play the editor can keep focus, so focusin won't fire again:
  // typing or dictating into it while the video plays pauses and shrinks it again.
  body.addEventListener("input", function (event) {
    if (!isEditor(event.target)) return;
    var watching = event.target.closest(".watching");
    var video = watching && watching.querySelector("video");
    if (!video || video.paused) return;
    video.pause();
    body.classList.add("video-shrunk");
  });
  body.addEventListener("focusout", function (event) {
    if (!isEditor(event.target)) return;
    body.classList.remove("notes-editing");
    body.classList.remove("video-shrunk");
  });
  // play doesn't bubble, so listen in the capture phase.
  body.addEventListener("play", function (event) {
    if (event.target && event.target.tagName === "VIDEO") body.classList.remove("video-shrunk");
  }, true);
})();
