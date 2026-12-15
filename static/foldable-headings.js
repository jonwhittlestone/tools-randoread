// Foldable headings for rendered note content — see main-randoread.md
// 05.02.03. Shared across every place rendered markdown appears (Daily/
// Rando/Clipped, Watching It Later's Notes panel) since goldmark renders
// headings identically everywhere (see internal/markdown): flat sibling
// elements, not nested under their heading — same shape as
// emoji-picker.js/vim-mode.js (a standalone widget the other frontend files
// call into), not a per-page thing.
//
// Folding a heading hides every element after it up to (not including) the
// next heading of equal-or-higher level — the same "outline fold" semantics
// Obsidian/Notion use, so a folded H2 takes its H3s with it but an H3
// doesn't swallow a sibling H3's own content.
(function () {
  "use strict";

  var HEADING_SELECTOR = "h1, h2, h3, h4, h5, h6";

  function headingLevel(el) {
    return Number(el.tagName.charAt(1));
  }

  function sectionElements(heading) {
    var level = headingLevel(heading);
    var out = [];
    var el = heading.nextElementSibling;
    while (el && !(el.matches(HEADING_SELECTOR) && headingLevel(el) <= level)) {
      out.push(el);
      el = el.nextElementSibling;
    }
    return out;
  }

  function setFolded(heading, folded) {
    heading.classList.toggle("heading-folded", folded);
    var toggle = heading.querySelector(".heading-fold-toggle");
    if (toggle) {
      toggle.textContent = folded ? "▸" : "▾";
      toggle.setAttribute("aria-expanded", String(!folded));
    }
    sectionElements(heading).forEach(function (el) {
      el.classList.toggle("heading-section-collapsed", folded);
    });
  }

  // Idempotent — skips headings that already have a toggle, so calling this
  // more than once on the same content (shouldn't normally happen, but
  // costs nothing to guard) doesn't double up toggles.
  function enhanceFoldableHeadings(container) {
    if (!container) return;
    container.querySelectorAll(HEADING_SELECTOR).forEach(function (heading) {
      if (heading.querySelector(".heading-fold-toggle")) return;

      var toggle = document.createElement("span");
      toggle.className = "heading-fold-toggle";
      toggle.textContent = "▾";
      toggle.setAttribute("role", "button");
      toggle.setAttribute("aria-expanded", "true");
      toggle.setAttribute("aria-label", "Toggle section");
      heading.insertBefore(toggle, heading.firstChild);
      heading.classList.add("heading-foldable");
    });
  }

  // One delegated listener for the whole page rather than per-container —
  // every container this applies to (#note-content, .watching-notes-body,
  // .watching-notes-preview) gets its innerHTML replaced wholesale on every
  // render anyway, so per-element listeners would just leak.
  //
  // The whole heading is the click target, not just its ▾/▸ arrow
  // (main-randoread.md 05.07: "click the heading or the arrow") — except a
  // link inside the heading, which keeps doing its own thing.
  document.body.addEventListener("click", function (event) {
    var heading = event.target.closest(".heading-foldable");
    if (!heading) return;
    if (event.target.closest("a, button, input, textarea, select")) return;
    setFolded(heading, !heading.classList.contains("heading-folded"));
  });

  // Fold or unfold every heading of one level at once — main-randoread.md
  // 05.04 (tapping the Daily title). If any is expanded, all fold; if all
  // are already folded, all unfold — so the first tap always gives a tidy
  // outline. Goes through setFolded, same as the per-heading toggle, so the
  // ▾/▸ arrows and aria-expanded stay in sync. Returns the new folded state
  // (null if there were no headings of that level to toggle).
  function toggleAllHeadings(container, level) {
    if (!container) return null;
    var headings = Array.prototype.slice.call(container.querySelectorAll("h" + level));
    if (headings.length === 0) return null;
    var fold = headings.some(function (h) {
      return !h.classList.contains("heading-folded");
    });
    headings.forEach(function (h) {
      setFolded(h, fold);
    });
    return fold;
  }

  // Fold every heading of one level — main-randoread.md 05.07 (the Daily
  // note opens with all ## collapsed). Unlike toggleAllHeadings this is
  // deterministic: the result never depends on the state before it, which
  // is what a load-time default needs. Returns how many headings it folded.
  function foldAllHeadings(container, level) {
    if (!container) return 0;
    var headings = container.querySelectorAll("h" + level);
    headings.forEach(function (h) {
      setFolded(h, true);
    });
    return headings.length;
  }

  // True if any heading of this level is currently expanded.
  function anyHeadingExpanded(container, level) {
    if (!container) return false;
    return Array.prototype.some.call(container.querySelectorAll("h" + level), function (h) {
      return !h.classList.contains("heading-folded");
    });
  }

  window.enhanceFoldableHeadings = enhanceFoldableHeadings;
  // Exposed so other standalone widgets can fold/unfold programmatically —
  // e.g. journal.js collapsing every section but the one it just wrote to,
  // right after a note reload, without duplicating this module's fold
  // semantics (see sectionElements' equal-or-higher-level rule).
  window.setHeadingFolded = setFolded;
  window.toggleAllHeadings = toggleAllHeadings;
  window.foldAllHeadings = foldAllHeadings;
  window.anyHeadingExpanded = anyHeadingExpanded;
})();
