// main-randoread.md 05.11 (D21) — pause Watching it Later's video when the
// notes editor gets focus. Voice typing is the keyboard's own recognizer
// listening to the mic, which also hears the video from the speaker; no page
// can filter that, so the video stops making sound instead. It isn't resumed:
// press play to carry on. One delegated listener on body (focusin bubbles,
// focus doesn't) covers every video and its freshly built textarea.
(function () {
  "use strict";

  function pauseVideoFor(target) {
    if (!target || !target.matches || !target.matches(".watching-notes-textarea")) return;
    var watching = target.closest(".watching");
    var video = watching && watching.querySelector("video");
    if (video && !video.paused) video.pause();
  }

  document.body.addEventListener("focusin", function (event) {
    pauseVideoFor(event.target);
  });
})();
