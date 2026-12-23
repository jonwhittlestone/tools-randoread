// main-randoread.md 05.13: one applyID per oh-two draft, sent with every
// apply attempt, so the server writes the entry once however often the
// request is retried (journal_apply.go HandleApply).
(function () {
  function newApplyID() {
    var c = window.crypto || (typeof crypto !== "undefined" ? crypto : null);
    if (c && typeof c.randomUUID === "function") return c.randomUUID();
    var id = "";
    while (id.length < 24) id += Math.random().toString(36).slice(2);
    return Date.now().toString(36) + "-" + id.slice(0, 24);
  }

  window.newApplyID = newApplyID;
})();
