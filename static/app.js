(function () {
  "use strict";

  const STORAGE_TOKEN_KEY = "randoread.token";
  const STORAGE_EXPIRES_KEY = "randoread.expiresAt";

  const loginScreen = document.getElementById("login-screen");
  const app = document.getElementById("app");
  const dailyButton = document.getElementById("daily-button");
  const randoButton = document.getElementById("rando-button");
  const randoClippedButton = document.getElementById("rando-clipped-button");
  const clippedButton = document.getElementById("clipped-button");
  const watchingButton = document.getElementById("watching-button");
  const toolbar = document.querySelector(".toolbar");
  const toolbarToggle = document.getElementById("toolbar-toggle");
  const noteTitle = document.getElementById("note-title");
  const noteTitleRight = document.getElementById("note-title-right");
  const noteTitleInfo = document.getElementById("note-title-info");
  const noteTitleTip = document.getElementById("note-title-tip");
  const noteContent = document.getElementById("note-content");
  const menuButton = document.getElementById("menu-button");
  const menuPanel = document.getElementById("menu-panel");
  const dropboxStatus = document.getElementById("dropbox-status");
  const dropboxConnectBtn = document.getElementById("dropbox-connect-btn");
  const dropboxDisconnectBtn = document.getElementById("dropbox-disconnect-btn");
  const emailButton = document.getElementById("email-button");
  const emailStatus = document.getElementById("email-status");

  // The currently displayed note — needed so "Email this note" can send
  // exactly what's on screen without re-fetching (and possibly picking a
  // different) Rando/Clipped note.
  let currentNote = null;

  const modeButtons = {
    daily: dailyButton,
    rando: randoButton,
    "rando-clipped": randoClippedButton,
    clipped: clippedButton,
    watching: watchingButton,
  };

  // Marks which section is active (border highlight) and reflects it in the
  // URL hash so the current view is deep-linkable/bookmarkable/shareable.
  // replaceState (not pushState) — switching sections shouldn't pile up
  // browser-history entries.
  function setActiveMode(mode) {
    for (const [key, button] of Object.entries(modeButtons)) {
      button.classList.toggle("active", key === mode);
    }
    // Mobile dropdown (see the @media block in style.css) — picking a
    // section is the natural "done" signal, so collapse back down to just
    // the toggle + newly-active pill. A no-op on desktop, where .expanded
    // is never set in the first place.
    toolbar.classList.remove("expanded");
    toolbarToggle.setAttribute("aria-expanded", "false");
    window.history.replaceState(null, "", "#" + mode);
    // Cleared on every section switch (rather than only in renderNote) so a
    // stale "next fresh video" countdown from Watching It Later can't
    // linger through another section's "Loading…"/error states, which set
    // #note-title directly and never touch this sibling element.
    noteTitleRight.textContent = "";
  }

  // Clipped/Rando Clipped titles read "Clippings / {article}" (see
  // internal/note.FormatVaultTitle). The "Clippings" segment becomes a link
  // to the full clippings list+Send-to-RM2 table; everything after it stays
  // plain text, unchanged, so it still reads as a breadcrumb back to the
  // article you came from.
  const CLIPPINGS_BREADCRUMB_PREFIX = "Clippings / ";

  // Same breadcrumb idea as Clippings, but Watching It Later's title never
  // has a "/ {video}" suffix — it's always exactly this literal string (see
  // handlers/watching.go's ServeHTTP) — so an exact match is enough, no
  // prefix-stripping needed (main-randoread.md 05.02.03).
  const WATCHING_TITLE = "Watching it Later 👀";

  function renderTitle(title) {
    noteTitle.innerHTML = "";
    if (title === WATCHING_TITLE) {
      noteTitle.appendChild(watchingBreadcrumbLink());
      return;
    }
    if (!title.startsWith(CLIPPINGS_BREADCRUMB_PREFIX)) {
      noteTitle.textContent = title;
      return;
    }

    noteTitle.appendChild(clippingsBreadcrumbLink());
    noteTitle.appendChild(document.createTextNode(" / " + title.slice(CLIPPINGS_BREADCRUMB_PREFIX.length)));
  }

  function renderNote(data) {
    renderTitle(data.title);
    noteTitleRight.textContent = data.titleRight || "";
    noteContent.innerHTML = data.html;
    window.enhanceFoldableHeadings(noteContent);
    // main-randoread.md 05.07 — Daily opens with every ## collapsed; tap a
    // heading's ▸ (or the title, 05.04) to expand.
    if (titleFoldActive()) window.foldAllHeadings(noteContent, TITLE_FOLD_LEVEL);
    // main-randoread.md 06.02 — Watching It Later's <video data-hls-src>
    // streams HLS where possible (no-op for every other render).
    window.attachHlsPlayers(noteContent);
    // main-randoread.md 05.16.02 — resume from, and save, the play position.
    window.attachWatchPosition(noteContent);
    currentNote = { path: data.path, title: data.title };
    updateTitleFoldToggle();
  }

  // main-randoread.md 05.04 — in Daily, the note title doubles as a
  // "collapse/expand every ## section" button. Daily only: Watching and
  // Clippings put breadcrumb links in this element, and Rando/Clipped were
  // out of scope. The fold logic itself lives in foldable-headings.js.
  const TITLE_FOLD_LEVEL = 2;

  function titleFoldActive() {
    return dailyButton.classList.contains("active");
  }

  function updateTitleFoldToggle() {
    const on = titleFoldActive();
    noteTitle.classList.toggle("note-title-fold-toggle", on);
    noteTitleInfo.hidden = !on;
    if (!on) setTitleTipOpen(false);
    if (!on) {
      ["role", "tabindex", "title", "aria-expanded"].forEach((a) => noteTitle.removeAttribute(a));
      return;
    }
    noteTitle.setAttribute("role", "button");
    noteTitle.setAttribute("tabindex", "0");
    noteTitle.setAttribute("title", "Collapse/expand all sections");
    noteTitle.setAttribute(
      "aria-expanded",
      String(window.anyHeadingExpanded(noteContent, TITLE_FOLD_LEVEL)),
    );
  }

  function toggleAllSectionsFromTitle() {
    if (!titleFoldActive()) return;
    window.toggleAllHeadings(noteContent, TITLE_FOLD_LEVEL);
    updateTitleFoldToggle();
  }

  // main-randoread.md 05.06 — the ℹ️ next to the Daily title opens a small
  // tooltip explaining the tap. Tap again, tap elsewhere, or Escape closes.
  // It's a sibling of #note-title, so tapping it never folds anything.
  function setTitleTipOpen(open) {
    noteTitleTip.hidden = !open;
    noteTitleInfo.setAttribute("aria-expanded", String(open));
  }

  noteTitleInfo.addEventListener("click", (event) => {
    event.stopPropagation();
    setTitleTipOpen(noteTitleTip.hidden);
  });

  document.addEventListener("click", (event) => {
    if (!noteTitleTip.hidden && !event.target.closest("#note-title-tip")) setTitleTipOpen(false);
  });

  document.addEventListener("keydown", (event) => {
    if (event.key === "Escape" && !noteTitleTip.hidden) {
      setTitleTipOpen(false);
      noteTitleInfo.focus();
    }
  });

  noteTitle.addEventListener("click", toggleAllSectionsFromTitle);
  noteTitle.addEventListener("keydown", (event) => {
    if (event.key !== "Enter" && event.key !== " ") return;
    if (!titleFoldActive()) return;
    event.preventDefault(); // Space would otherwise scroll the page
    toggleAllSectionsFromTitle();
  });

  // Keep the title's aria-expanded honest when sections are folded one at a
  // time via their own ▾/▸ toggles. On document.body, not noteContent: a
  // noteContent listener would fire *before* foldable-headings.js's body
  // listener (bubbling order) and read the pre-fold state. Same-element
  // listeners run in registration order, and that script loads first.
  document.body.addEventListener("click", (event) => {
    if (event.target.closest(".heading-foldable")) updateTitleFoldToggle();
  });

  // Delegated once (rather than re-bound per video) since noteContent's
  // innerHTML — and every .video-embed inside it — is replaced wholesale on
  // every Daily/Rando/Clipped load.
  noteContent.addEventListener("click", (event) => {
    const button = event.target.closest(".video-toggle");
    if (!button) return;

    const wrapper = button.closest(".video-embed");
    const collapsed = wrapper.classList.toggle("collapsed");
    button.textContent = collapsed ? "+" : "−";
    button.setAttribute("aria-expanded", String(!collapsed));
    button.setAttribute("aria-label", collapsed ? "Expand video" : "Collapse video");
  });

  // YouTube embeds (internal/markdown's renderYouTubeEmbed) render as a
  // thumbnail + play button, not a live iframe, so a note with several
  // YouTube links doesn't load several YouTube iframes (and their
  // tracking/cookies) up front — the real iframe is only created here, on
  // click. Delegated for the same reason as .video-toggle above.
  noteContent.addEventListener("click", (event) => {
    const play = event.target.closest(".youtube-embed-play");
    if (!play) return;

    const wrapper = play.closest(".youtube-embed");
    const videoId = wrapper.dataset.videoId;
    wrapper.innerHTML =
      `<iframe src="https://www.youtube-nocookie.com/embed/${videoId}?autoplay=1" ` +
      `title="YouTube video" frameborder="0" allow="accelerate-compute; autoplay; encrypted-media; picture-in-picture" allowfullscreen></iframe>`;
  });

  function storedToken() {
    return localStorage.getItem(STORAGE_TOKEN_KEY);
  }

  function authedFetch(path, options) {
    options = options || {};
    options.headers = Object.assign({}, options.headers, {
      "X-Auth-Token": storedToken(),
    });
    return fetch(path, options);
  }

  async function refreshDropboxStatus() {
    try {
      const res = await authedFetch("api/dropbox/status");
      const data = await res.json();
      dropboxStatus.textContent = "Dropbox: " + (data.connected ? "connected" : "not connected");
      dropboxConnectBtn.classList.toggle("hidden", data.connected);
      dropboxDisconnectBtn.classList.toggle("hidden", !data.connected);
    } catch (e) {
      dropboxStatus.textContent = "Dropbox: status unavailable";
    }
  }

  menuButton.addEventListener("click", () => {
    menuPanel.classList.toggle("hidden");
    if (!menuPanel.classList.contains("hidden")) {
      refreshDropboxStatus();
    }
  });

  // Mobile-only dropdown toggle for the section pills — see the @media
  // block in style.css. Has no visible effect on desktop (.toolbar-toggle
  // stays display:none there), so this listener is harmless to always wire.
  toolbarToggle.addEventListener("click", () => {
    const expanded = toolbar.classList.toggle("expanded");
    toolbarToggle.setAttribute("aria-expanded", String(expanded));
  });

  dropboxConnectBtn.addEventListener("click", () => {
    // Full-page navigation (OAuth redirect flow) — can't set a custom
    // header, so the token travels as a query param here (RequireToken
    // accepts either). See handlers/auth.go for the server-side fallback.
    window.location.href = "api/dropbox/auth?token=" + encodeURIComponent(storedToken());
  });

  dropboxDisconnectBtn.addEventListener("click", async () => {
    await authedFetch("api/dropbox/disconnect", { method: "POST" });
    refreshDropboxStatus();
  });

  emailButton.addEventListener("click", async () => {
    if (!currentNote) {
      emailStatus.textContent = "Load a note first.";
      return;
    }
    emailStatus.textContent = "Sending…";
    try {
      const res = await authedFetch("api/email", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(currentNote),
      });
      const data = await res.json();
      emailStatus.textContent = res.ok ? "Sent!" : data.error || "Failed to send.";
    } catch (e) {
      emailStatus.textContent = "Failed to send.";
    }
  });

  async function loadDaily() {
    setActiveMode("daily");
    noteTitle.textContent = "Loading…";
    noteContent.innerHTML = "";
    try {
      const res = await authedFetch("api/daily");
      const data = await res.json();
      if (!res.ok) {
        noteTitle.textContent = "";
        noteContent.textContent = data.error || "Failed to load today's daily note.";
        return;
      }
      renderNote(data);
      // main-randoread.md 05.18 — tick checklist items; saved into the note.
      window.attachDailyTasks(noteContent, data.path, loadDaily);
    } catch (e) {
      noteTitle.textContent = "";
      noteContent.textContent = "Failed to load today's daily note.";
    }
  }

  dailyButton.addEventListener("click", loadDaily);

  // Rando and Clipped share the same fetch/render pattern, just against
  // different endpoints and buttons. Clickable at any time — no cooldown.
  // onLoaded (optional) runs after a successful render — Watching It Later
  // uses it to kick off progress polling when the response comes back in
  // the "fetching a video" state (see loadWatching below).
  function makeFeature(button, apiPath, label, mode, onLoaded) {
    // querySuffix (e.g. "?skipStaleCheck=1") lets a specific caller vary
    // the request without every other caller (button clicks, hash
    // navigation) needing to know or care — see watchingLoadQuery below.
    async function load(querySuffix) {
      setActiveMode(mode);
      noteTitle.textContent = "Loading…";
      noteContent.innerHTML = "";
      try {
        const res = await authedFetch(apiPath + (querySuffix || ""));
        const data = await res.json();
        if (!res.ok) {
          noteTitle.textContent = "";
          noteContent.textContent = data.error || ("Failed to load " + label.toLowerCase() + ".");
          return;
        }
        renderNote(data);
        if (onLoaded) onLoaded();
      } catch (e) {
        noteTitle.textContent = "";
        noteContent.textContent = "Failed to load " + label.toLowerCase() + ".";
      }
    }

    button.addEventListener("click", () => load());
    return { load };
  }

  const rando = makeFeature(randoButton, "api/rando", "Rando", "rando");
  const randoClipped = makeFeature(randoClippedButton, "api/rando-clipped", "Rando Clipped", "rando-clipped");
  const clipped = makeFeature(clippedButton, "api/clipped", "Most Recently Clipped", "clipped");

  // --- Watching It Later --------------------------------------------------

  let watchingPollTimer = null;

  // Passed through to watching.load() once the in-flight job's poll
  // reports done — "?skipStaleCheck=1" only for the one follow-up load
  // right after stageHistoryVideo's own job finishes (see there for why:
  // every history video is already tagged, so the normal staleness check
  // would otherwise immediately replace it with something else). Reset to
  // "" by startWatchingPoll itself so every other flow (Get Next Video,
  // the plain Watching It Later button) keeps the normal check.
  let watchingLoadQuery = "";

  function stopWatchingPoll() {
    if (!watchingPollTimer) return;
    clearInterval(watchingPollTimer);
    watchingPollTimer = null;
  }

  function showWatchingProgress(percent, label) {
    const bar = noteContent.querySelector(".watching-progress");
    if (!bar) return;
    bar.classList.remove("hidden");
    bar.querySelector(".watching-progress-bar").style.width = percent + "%";
    bar.querySelector(".watching-progress-label").textContent = label;
  }

  // Shared by the interval below and the visibilitychange listener further
  // down — Chrome/Safari throttle setInterval heavily in backgrounded tabs
  // (sometimes to once a minute or less), so a user who tabs away during a
  // real ~30-90s download and comes back could otherwise be looking at a
  // stale view until the next (delayed) tick happens to fire.
  async function checkWatchingStatus() {
    let data;
    try {
      const res = await authedFetch("api/watching/next/status");
      data = await res.json();
    } catch (e) {
      return; // transient network error while polling — keep trying
    }

    if (data.error) {
      stopWatchingPoll();
      showWatchingProgress(0, "Error: " + data.error);
      return;
    }
    if (data.noneLeft) {
      stopWatchingPoll();
      noteTitle.textContent = "";
      noteContent.innerHTML = '<div class="watching"><p>You’re all caught up 🎉</p></div>';
      return;
    }
    if (data.totalBytes) {
      const pct = Math.round(data.percent);
      showWatchingProgress(pct, pct + "%");
    }
    if (data.done) {
      stopWatchingPoll();
      const query = watchingLoadQuery;
      watchingLoadQuery = "";
      watching.load(query);
    }
  }

  function startWatchingPoll() {
    stopWatchingPoll();
    watchingLoadQuery = "";
    watchingPollTimer = setInterval(checkWatchingStatus, 1000);
  }

  document.addEventListener("visibilitychange", () => {
    if (!document.hidden && watchingPollTimer) checkWatchingStatus();
  });

  const watching = makeFeature(watchingButton, "api/watching", "Watching It Later", "watching", function () {
    if (noteContent.querySelector(".watching-next-btn")) {
      stopWatchingPoll();
    } else {
      showWatchingProgress(0, "Starting…");
      startWatchingPoll();
    }
  });

  noteContent.addEventListener("click", async (event) => {
    const nextBtn = event.target.closest(".watching-next-btn");
    if (nextBtn) {
      if (nextBtn.disabled) return;
      nextBtn.disabled = true;
      try {
        const res = await authedFetch("api/watching/next", { method: "POST" });
        if (!res.ok) {
          const data = await res.json().catch(() => ({}));
          window.alert("Failed to fetch the next video: " + (data.error || res.status));
          nextBtn.disabled = false;
          return;
        }
        showWatchingProgress(0, "Starting…");
        startWatchingPoll();
      } catch (e) {
        window.alert("Failed to fetch the next video: " + e.message);
        nextBtn.disabled = false;
      }
      return;
    }

    const historyVideoLink = event.target.closest(".watching-history-video-link");
    if (historyVideoLink) {
      event.preventDefault();
      stageHistoryVideo(historyVideoLink.dataset.videoId);
      return;
    }

    const emojiBtn = event.target.closest(".watching-emoji-btn");
    if (!emojiBtn) return;

    const videoID = emojiBtn.getAttribute("data-video-id");
    const currentEmoji = emojiBtn.getAttribute("data-emoji") || "";
    const result = await window.WatchItLaterEmojiPicker.show(currentEmoji);
    if (result === null) return;

    try {
      const res = await authedFetch("api/watching/emoji", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ videoID: videoID, emoji: result }),
      });
      if (!res.ok) {
        const data = await res.json().catch(() => ({}));
        window.alert("Failed to set emoji: " + (data.error || res.status));
        return;
      }
      watching.load();
    } catch (e) {
      window.alert("Failed to set emoji: " + e.message);
    }
  });

  // Animates el's text through a growing/repeating "." ".." "..." "...."
  // "....." sequence — used on the Clippings breadcrumb link while its
  // table refetches, per Jon. Returns a stop() that restores the label.
  function animateEllipsis(el, restoreLabel) {
    const frames = [".", "..", "...", "....", "....."];
    let i = 0;
    el.textContent = frames[0];
    const interval = setInterval(() => {
      i = (i + 1) % frames.length;
      el.textContent = frames[i];
    }, 300);
    return () => {
      clearInterval(interval);
      el.textContent = restoreLabel;
    };
  }

  function renderClippingsTable(clippings) {
    noteContent.innerHTML = "";

    if (!clippings || clippings.length === 0) {
      noteContent.textContent = "No clippings in the last 3 months.";
      return;
    }

    const table = document.createElement("table");
    const thead = document.createElement("thead");
    thead.innerHTML = "<tr><th>Clipped At</th><th>Title</th><th>Action</th></tr>";
    table.appendChild(thead);

    const tbody = document.createElement("tbody");
    for (const c of clippings) {
      const tr = document.createElement("tr");

      const tdDate = document.createElement("td");
      tdDate.textContent = c.clippedAt;

      const tdTitle = document.createElement("td");
      tdTitle.textContent = c.title;

      const tdAction = document.createElement("td");
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "send-to-rm2-button";
      btn.textContent = "Send to RM2";
      btn.dataset.path = c.path;
      btn.dataset.title = c.title;
      tdAction.appendChild(btn);

      tr.append(tdDate, tdTitle, tdAction);
      tbody.appendChild(tr);
    }
    table.appendChild(tbody);

    noteContent.appendChild(table);
  }

  // Progress-feedback on the button itself (not a separate status line) —
  // per Jon, the "Send to RM2" label should reflect activity/progress.
  // Delegated (rather than bound per row) since the table is rebuilt
  // wholesale on every Clippings refetch.
  noteContent.addEventListener("click", async (event) => {
    const btn = event.target.closest(".send-to-rm2-button");
    if (!btn) return;

    const originalLabel = btn.textContent;
    btn.disabled = true;
    btn.textContent = "Sending…";

    let resultLabel;
    try {
      const res = await authedFetch("api/clippings/send-to-remarkable", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ path: btn.dataset.path, title: btn.dataset.title }),
      });
      const data = await res.json();
      resultLabel = res.ok ? "Sent ✓" : data.error || "Failed";
    } catch (e) {
      resultLabel = "Failed";
    }

    btn.textContent = resultLabel;
    // Revert to the original label after a few seconds so the row is
    // reusable again (e.g. resending after a transient failure), whether
    // it succeeded or not.
    setTimeout(() => {
      if (!btn.isConnected) return; // table was rebuilt/replaced meanwhile
      btn.textContent = originalLabel;
      btn.disabled = false;
    }, 3000);
  });

  function clippingsBreadcrumbLink() {
    const link = document.createElement("a");
    link.href = "#clippings-list";
    link.id = "clippings-breadcrumb-link";
    link.className = "breadcrumb-link";
    link.textContent = "Clippings";
    link.addEventListener("click", (event) => {
      event.preventDefault();
      clippingsList.load();
    });
    return link;
  }

  // Every click refetches fresh from Dropbox (no cache), per Jon — the
  // breadcrumb link animates a loading ellipsis meanwhile, then reverts to
  // just "Clippings" (table loaded below it) or an error message. No
  // trailing "/ {article}" here — we're viewing the index, not a specific
  // clipping, so that context is dropped rather than left stale.
  const clippingsList = {
    async load() {
      window.history.replaceState(null, "", "#clippings-list");

      noteTitle.innerHTML = "";
      const link = clippingsBreadcrumbLink();
      noteTitle.appendChild(link);
      const stopAnimation = animateEllipsis(link, "Clippings");

      try {
        const res = await authedFetch("api/clippings");
        const data = await res.json();
        stopAnimation();

        if (!res.ok) {
          noteContent.textContent = data.error || "Failed to load clippings.";
          return;
        }
        renderClippingsTable(data.clippings);
      } catch (e) {
        stopAnimation();
        noteContent.textContent = "Failed to load clippings.";
      }
    },
  };

  // main-randoread.md 05.02.03 — mirrors clippingsBreadcrumbLink/
  // clippingsList's shape exactly: the section title becomes a breadcrumb
  // link to an index table, clicking a row loads that specific item back
  // into the single-item view.
  function watchingBreadcrumbLink() {
    const link = document.createElement("a");
    link.href = "#watching-history";
    link.id = "watching-breadcrumb-link";
    link.className = "breadcrumb-link";
    link.textContent = WATCHING_TITLE;
    link.addEventListener("click", (event) => {
      event.preventDefault();
      watchingHistory.load();
    });
    return link;
  }

  const watchingHistory = {
    async load() {
      window.history.replaceState(null, "", "#watching-history");
      // Leaving the single-video view — any "Get Next Video"/stage progress
      // poll for that view is no longer relevant to what's on screen.
      stopWatchingPoll();

      noteTitle.innerHTML = "";
      const link = watchingBreadcrumbLink();
      noteTitle.appendChild(link);
      const stopAnimation = animateEllipsis(link, WATCHING_TITLE);

      try {
        const res = await authedFetch("api/watching/history");
        const data = await res.json();
        stopAnimation();

        if (!res.ok) {
          noteContent.textContent = data.error || "Failed to load watching history.";
          return;
        }
        renderWatchingHistoryTable(data.videos);
      } catch (e) {
        stopAnimation();
        noteContent.textContent = "Failed to load watching history.";
      }
    },
  };

  // Only the date portion of an RFC3339 timestamp — matches the single-video
  // view's own restraint around dates (Downloaded/Uploaded are shown raw,
  // no time-of-day formatting library pulled in for either).
  function dateOnly(rfc3339) {
    return rfc3339 ? rfc3339.slice(0, 10) : "";
  }

  function renderWatchingHistoryTable(videos) {
    noteContent.innerHTML = "";

    if (!videos || videos.length === 0) {
      noteContent.textContent = "No categorized videos yet.";
      return;
    }

    const table = document.createElement("table");
    const thead = document.createElement("thead");
    thead.innerHTML = "<tr><th>Categorized</th><th>Title</th></tr>";
    table.appendChild(thead);

    const tbody = document.createElement("tbody");
    for (const v of videos) {
      const tr = document.createElement("tr");

      const tdDate = document.createElement("td");
      tdDate.textContent = dateOnly(v.categorizedAt);

      const tdTitle = document.createElement("td");
      const link = document.createElement("a");
      link.href = "#";
      link.className = "watching-history-video-link";
      link.dataset.videoId = v.videoID;
      link.textContent = v.emoji ? v.emoji + " " + v.title : v.title;
      link.title = "Downloaded: " + (v.downloadedAt || "unknown") + "\nUploaded: " + (v.uploadedAt || "unknown");
      tdTitle.appendChild(link);

      tr.append(tdDate, tdTitle);
      tbody.appendChild(tr);
    }
    table.appendChild(tbody);

    noteContent.appendChild(table);
  }

  // Re-downloads/stages videoID (from the history table) as the current
  // video, then reuses the exact same progress-polling UI "Get Next Video"
  // already uses. Renders the fetching shell directly (matching Go's
  // fetchingHTML in handlers/watching.go byte-for-byte) rather than calling
  // watching.load(), since whatever's currently staged (if anything) isn't
  // this video yet and would otherwise flash on screen first.
  async function stageHistoryVideo(videoID) {
    setActiveMode("watching");
    renderTitle(WATCHING_TITLE);
    noteContent.innerHTML =
      '<div class="watching"><p>Fetching a video…</p>' +
      '<div class="watching-progress"><div class="watching-progress-bar"></div><span class="watching-progress-label"></span></div>' +
      "</div>";

    try {
      const res = await authedFetch("api/watching/stage/" + encodeURIComponent(videoID), { method: "POST" });
      if (!res.ok) {
        const data = await res.json().catch(() => ({}));
        noteContent.textContent = data.error || "Failed to load video.";
        return;
      }
      showWatchingProgress(0, "Starting…");
      startWatchingPoll();
      // Must come after startWatchingPoll(), which resets this to "" —
      // see watchingLoadQuery's own comment for why this one follow-up
      // load needs to skip the staleness check.
      watchingLoadQuery = "?skipStaleCheck=1";
    } catch (e) {
      noteContent.textContent = "Failed to load video: " + e.message;
    }
  }

  function storedTokenIsValid() {
    const token = localStorage.getItem(STORAGE_TOKEN_KEY);
    const expiresAt = localStorage.getItem(STORAGE_EXPIRES_KEY);
    if (!token || !expiresAt) return false;
    return new Date(expiresAt).getTime() > Date.now();
  }

  function showApp() {
    loginScreen.classList.add("hidden");
    app.classList.remove("hidden");
  }

  function showLogin() {
    app.classList.add("hidden");
    loginScreen.classList.remove("hidden");
  }

  async function tryLoginFromURL() {
    const params = new URLSearchParams(window.location.search);
    const token = params.get("token");
    if (!token) return false;

    // Relative to <base href="/randoread/"> in index.html — see the comment
    // there for why this can't be an absolute "/api/auth" path.
    const res = await fetch("api/auth?token=" + encodeURIComponent(token));
    const data = await res.json();
    if (!res.ok || !data.valid) return false;

    localStorage.setItem(STORAGE_TOKEN_KEY, token);
    localStorage.setItem(STORAGE_EXPIRES_KEY, data.expiresAt);

    // Strip the token from the URL so it doesn't linger in history/referrers.
    const url = new URL(window.location.href);
    url.searchParams.delete("token");
    window.history.replaceState({}, "", url.toString());

    return true;
  }

  function loadFromHash() {
    const hash = window.location.hash.replace("#", "");
    if (hash === "rando") {
      rando.load();
    } else if (hash === "rando-clipped") {
      randoClipped.load();
    } else if (hash === "clipped") {
      clipped.load();
    } else if (hash === "clippings-list") {
      clippingsList.load();
    } else if (hash === "watching") {
      watching.load();
    } else if (hash === "watching-history") {
      watchingHistory.load();
    } else {
      loadDaily();
    }
  }

  async function init() {
    const loggedInFromURL = await tryLoginFromURL();
    if (loggedInFromURL || storedTokenIsValid()) {
      showApp();
      loadFromHash();
      // Covers a manually edited/pasted hash on an already-open tab, not
      // just a fresh page load.
      window.addEventListener("hashchange", loadFromHash);
    } else {
      showLogin();
    }
  }

  init();
})();
