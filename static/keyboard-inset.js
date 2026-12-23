// Keeps the oh-two bar above the on-screen keyboard — main-randoread.md 05.10.
//
// The real fix is the viewport meta's interactive-widget=resizes-content:
// Chrome (108+) then shrinks the layout viewport when the keyboard opens, so
// the position:fixed bar rises with it. Browsers that ignore that (Safari,
// Firefox) shrink only the *visual* viewport, leaving the bar under the
// keyboard. For them this sets --keyboard-inset to the covered height, which
// .journal-bar adds to its bottom offset. In Chrome the window shrinks too, so
// the inset works out to 0 and nothing is lifted twice.
(function () {
  "use strict";

  // How many px of the layout viewport's bottom the keyboard covers.
  function keyboardInset(innerHeight, visualViewport) {
    if (!visualViewport) return 0;
    var covered = innerHeight - visualViewport.height - visualViewport.offsetTop;
    return Math.max(0, Math.round(covered));
  }

  function watchKeyboardInset(win, root) {
    var vv = win.visualViewport;
    if (!vv) return;
    function update() {
      root.style.setProperty("--keyboard-inset", keyboardInset(win.innerHeight, vv) + "px");
    }
    vv.addEventListener("resize", update);
    vv.addEventListener("scroll", update);
    update();
  }

  window.keyboardInset = keyboardInset;
  window.watchKeyboardInset = watchKeyboardInset;
  if (window.visualViewport && document.documentElement) watchKeyboardInset(window, document.documentElement);
})();
