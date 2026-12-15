// HLS playback for Watching It Later — see main-randoread.md 06.02.
//
// handlers/watching.go renders <video data-hls-src="…index.m3u8"> when
// tools-watchitlater has split the staged video into short segments, with
// the MP4 as the <video>'s <source>. A single MP4 can't play until its
// whole index has downloaded, and that index grows with the video's length
// (3 MB for a 34-minute 1080p video). HLS needs only a tiny playlist, a
// ~4 KB init segment and the first ~4 s segment, however long the video.
//
// Per video, in order:
//   1. hls.js wherever Media Source Extensions exist (Android, desktop,
//      iOS 17.1+), lazy-loaded from a pinned, integrity-checked CDN URL only
//      when a video is actually on screen — not native HLS, even if offered:
//      Android Chromium claims it but can't play fMP4 segments (06.02.03);
//   2. otherwise native HLS (older iPhones) — just set video.src;
//   3. otherwise, or on any fatal error, the MP4 <source> as before.
(function () {
  "use strict";

  var HLS_JS_URL = "https://cdn.jsdelivr.net/npm/hls.js@1.5.20/dist/hls.min.js";
  var HLS_JS_INTEGRITY = "sha384-V5ruNBgmYcC3SJRUQeNykAAAgde5gOFq/Hu0CZj7bygDP0yRIhkvX8+w0u/7mRvr";
  var HLS_MIME = "application/vnd.apple.mpegurl";

  var hlsJsPromise = null;
  // hls.js instances still attached to a <video> — app.js replaces the
  // Watching markup wholesale on every render, so a stale instance would
  // otherwise keep buffering a video nobody can see.
  var live = [];

  // Resolves to the Hls class, or null if it couldn't be loaded (offline
  // CDN, blocked script, integrity mismatch) — never rejects.
  function loadHlsJs() {
    if (!hlsJsPromise) {
      hlsJsPromise = new Promise(function (resolve) {
        if (window.Hls) return resolve(window.Hls);
        var script = document.createElement("script");
        script.src = HLS_JS_URL;
        script.integrity = HLS_JS_INTEGRITY;
        script.crossOrigin = "anonymous";
        script.onload = function () {
          resolve(window.Hls || null);
        };
        script.onerror = function () {
          hlsJsPromise = null; // let a later render retry
          resolve(null);
        };
        document.head.appendChild(script);
      });
    }
    return hlsJsPromise;
  }

  // The MP4 fallback URL, read once before hls.js attaches: under
  // ManagedMediaSource (WebKit) hls.js removes the <video>'s <source>
  // children, so it can't be looked up again at error time.
  function mp4Src(video) {
    if (video.__mp4Src === undefined) {
      var source = video.querySelector("source");
      video.__mp4Src = source ? source.getAttribute("src") : null;
    }
    return video.__mp4Src;
  }

  // Changing src aborts a pending play(), so if the user had pressed play,
  // carry on playing on the MP4 rather than leaving it paused.
  function fallBackToMp4(video, wasPlaying) {
    var src = mp4Src(video);
    if (wasPlaying === undefined) wasPlaying = video.paused === false;
    video.preload = "metadata";
    if (!src) return;
    video.src = src;
    if (wasPlaying && video.play) {
      var p = video.play();
      if (p && p.catch) p.catch(function () {});
    }
  }

  function destroyDetached() {
    live = live.filter(function (entry) {
      if (entry.video.isConnected === false) {
        entry.hls.destroy();
        return false;
      }
      return true;
    });
  }

  function playNative(video, hlsSrc) {
    video.preload = "metadata";
    video.src = hlsSrc;
    // once: if the MP4 then errors too, don't loop.
    video.addEventListener(
      "error",
      function () {
        fallBackToMp4(video);
      },
      { once: true },
    );
  }

  function attachOne(video, loadHls) {
    var hlsSrc = video.getAttribute("data-hls-src");
    mp4Src(video); // remember it now, while the <source> is still there

    var nativeHls = !!(video.canPlayType && video.canPlayType(HLS_MIME));
    var hasMSE = !!(window.MediaSource || window.ManagedMediaSource);

    // hls.js's recommended order (06.02.03): hls.js wherever Media Source
    // Extensions exist, native HLS only where they don't. Android
    // Chromium/Vivaldi *claim* native HLS but can't play our fMP4 segments.
    if (nativeHls && !hasMSE) {
      playNative(video, hlsSrc);
      return Promise.resolve();
    }

    return loadHls().then(function (Hls) {
      // Play was tapped while hls.js was still loading, so the MP4 <source>
      // is already playing — switching now would swap the source under it,
      // jumping back to 0:00 and pausing. Let the MP4 carry on.
      if (!video.paused || video.currentTime > 0) return;
      if (!Hls || !Hls.isSupported()) {
        if (nativeHls) playNative(video, hlsSrc);
        else video.preload = "metadata"; // the MP4 <source> plays as before
        return;
      }
      var hls = new Hls({
        maxBufferLength: 30,
        // hls.js's defaults retry a failing segment for ~30s before giving
        // up; three quick retries (~3.5s) is plenty for a blip, and then
        // the MP4 fallback below takes over.
        fragLoadPolicy: {
          default: {
            maxTimeToFirstByteMs: 10000,
            maxLoadTimeMs: 120000,
            timeoutRetry: { maxNumRetry: 2, retryDelayMs: 0, maxRetryDelayMs: 0 },
            errorRetry: { maxNumRetry: 3, retryDelayMs: 500, maxRetryDelayMs: 2000 },
          },
        },
      });
      hls.on(Hls.Events.ERROR, function (event, data) {
        if (!data || !data.fatal) return; // hls.js retries non-fatal ones itself
        // Read before destroy(): its detach calls video.load(), which
        // resets paused to true.
        var wasPlaying = video.paused === false;
        hls.destroy();
        live = live.filter(function (entry) {
          return entry.hls !== hls;
        });
        fallBackToMp4(video, wasPlaying);
      });
      hls.loadSource(hlsSrc);
      hls.attachMedia(video);
      live.push({ video: video, hls: hls });
    });
  }

  // Called by app.js after every render of #note-content. options.loadHls
  // is for tests; it defaults to lazy-loading hls.js from the CDN.
  function attachHlsPlayers(container, options) {
    destroyDetached();
    if (!container) return Promise.resolve();
    var loadHls = (options && options.loadHls) || loadHlsJs;
    var videos = Array.prototype.filter.call(container.querySelectorAll("video"), function (v) {
      return v.getAttribute("data-hls-src");
    });
    return Promise.all(
      videos.map(function (video) {
        return attachOne(video, loadHls);
      }),
    );
  }

  window.attachHlsPlayers = attachHlsPlayers;
})();
