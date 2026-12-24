// main-randoread.md 05.16.02 (D50–D52) — Watching It Later resumes where
// you stopped, on the web or the phone, whichever saved last. The server
// renders the staged <video> with data-video-id and data-resume-at (seconds);
// this jumps there once the video's metadata has loaded, and saves the
// position back: every 10 s while playing, on pause, when the page is left,
// and 0 once the video ends (so next time starts from the beginning).
(function () {
  "use strict";

  var STORAGE_TOKEN_KEY = "randoread.token";
  var SAVE_EVERY_MS = 10000;
  // Videos currently attached, so leaving the page can save each one.
  var attached = [];

  function save(video, seconds) {
    if (!window.fetch) return;
    var p = window.fetch("api/watching/position", {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-Auth-Token": window.localStorage ? window.localStorage.getItem(STORAGE_TOKEN_KEY) : "",
      },
      body: JSON.stringify({ videoID: video.getAttribute("data-video-id"), seconds: seconds }),
      // Lets the save finish even as the page goes away.
      keepalive: true,
    });
    if (p && p.catch) p.catch(function () {});
  }

  function attachOne(video, now) {
    var resumeAt = Number(video.getAttribute("data-resume-at")) || 0;
    var resumed = false;
    var lastSave = null;

    // Only the first load: hls-player.js may swap to the MP4 later, and a
    // reload must not drag the viewer back to the saved point.
    video.addEventListener("loadedmetadata", function () {
      if (resumed) return;
      resumed = true;
      if (resumeAt > 0) video.currentTime = resumeAt;
    });
    video.addEventListener("timeupdate", function () {
      if (video.paused) return;
      if (lastSave !== null && now() - lastSave < SAVE_EVERY_MS) return;
      lastSave = now();
      save(video, video.currentTime);
    });
    video.addEventListener("pause", function () {
      lastSave = now();
      save(video, video.currentTime);
    });
    video.addEventListener("ended", function () {
      save(video, 0);
    });
  }

  // Called after each render (app.js), like attachHlsPlayers.
  window.attachWatchPosition = function (container, now) {
    now = now || Date.now;
    attached = [];
    container.querySelectorAll("video").forEach(function (video) {
      if (!video.getAttribute("data-video-id")) return;
      attachOne(video, now);
      attached.push(video);
    });
  };

  window.saveWatchPositions = function () {
    attached.forEach(function (video) {
      if (!video.paused && video.isConnected !== false) save(video, video.currentTime);
    });
  };

  // Switching tab or app, or closing the page, while a video plays.
  if (document.addEventListener) {
    document.addEventListener("visibilitychange", function () {
      if (document.visibilityState === "hidden") window.saveWatchPositions();
    });
  }
})();
