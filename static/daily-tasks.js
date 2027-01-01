// main-randoread.md 05.18 (D59–D61) — tick a checklist item ("- [ ] milk") in
// the Daily note. The server stamps each task box with data-task-index and
// data-task-key; a tick posts them with the note's path, and the server writes
// "[x]"/"[ ]" into the markdown in Dropbox, so it survives reloads and shows
// in Obsidian. Ticks are sent one at a time. If a save fails the box flips
// back; a 409 (the note changed, or it's a new day) also asks for a reload.
(function () {
  "use strict";

  var STORAGE_TOKEN_KEY = "randoread.token";
  var FAILED = "Couldn't save that tick. Try again.";

  function post(body) {
    return window.fetch("api/daily/checkbox", {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-Auth-Token": window.localStorage ? window.localStorage.getItem(STORAGE_TOKEN_KEY) : "",
      },
      body: JSON.stringify(body),
    });
  }

  // Called after each Daily render (app.js). onStale reloads the note.
  window.attachDailyTasks = function (container, path, onStale) {
    var queue = Promise.resolve();

    container.querySelectorAll("input").forEach(function (box) {
      if (box.getAttribute("data-task-index") === null || box.getAttribute("data-task-index") === undefined) return;
      box.disabled = false;
      box.addEventListener("change", function () {
        var wanted = box.checked;
        box.disabled = true;
        queue = queue.then(function () {
          return post({
            path: path,
            index: Number(box.getAttribute("data-task-index")),
            checked: wanted,
            key: box.getAttribute("data-task-key"),
          })
            .then(function (res) {
              if (res.ok) {
                box.title = "";
                return;
              }
              box.checked = !wanted;
              box.title = FAILED;
              if (res.status === 409 && onStale) onStale();
            })
            .catch(function () {
              box.checked = !wanted;
              box.title = FAILED;
            })
            .then(function () {
              box.disabled = false;
            });
        });
      });
    });
  };
})();
