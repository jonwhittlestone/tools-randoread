// A deliberately tiny fake DOM — just enough of the API that
// static/foldable-headings.js touches — so its real source can be run under
// `node --test` with no npm dependencies (no jsdom in a Dropbox-synced repo).
// Selectors supported: "tag", ".class", and comma-separated lists of those.
"use strict";

const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

class ClassList {
  constructor() {
    this.set = new Set();
  }
  add(name) {
    this.set.add(name);
  }
  remove(name) {
    this.set.delete(name);
  }
  contains(name) {
    return this.set.has(name);
  }
  toggle(name, force) {
    const on = force === undefined ? !this.set.has(name) : Boolean(force);
    if (on) this.set.add(name);
    else this.set.delete(name);
    return on;
  }
}

function matchesOne(el, sel) {
  sel = sel.trim();
  if (sel.startsWith(".")) return el.classList.contains(sel.slice(1));
  return el.tagName.toLowerCase() === sel.toLowerCase();
}

class FakeElement {
  constructor(tag) {
    this.tagName = tag.toUpperCase();
    this.children = [];
    this.parentNode = null;
    this.classList = new ClassList();
    this.attributes = {};
    this.listeners = {};
    this._text = "";
  }
  get className() {
    return [...this.classList.set].join(" ");
  }
  set className(value) {
    this.classList = new ClassList();
    value.split(/\s+/).filter(Boolean).forEach((c) => this.classList.add(c));
  }
  get textContent() {
    // Children first: the only child these tests ever insert is the fold
    // toggle, which foldable-headings.js prepends before the heading text.
    return this.children.map((c) => c.textContent).join("") + this._text;
  }
  set textContent(value) {
    this._text = String(value);
    this.children = [];
  }
  get firstChild() {
    return this.children[0] || null;
  }
  get nextElementSibling() {
    if (!this.parentNode) return null;
    const siblings = this.parentNode.children;
    return siblings[siblings.indexOf(this) + 1] || null;
  }
  appendChild(child) {
    child.parentNode = this;
    this.children.push(child);
    return child;
  }
  insertBefore(child, ref) {
    child.parentNode = this;
    const idx = ref ? this.children.indexOf(ref) : -1;
    if (idx === -1) this.children.push(child);
    else this.children.splice(idx, 0, child);
    return child;
  }
  setAttribute(name, value) {
    this.attributes[name] = String(value);
  }
  getAttribute(name) {
    return name in this.attributes ? this.attributes[name] : null;
  }
  removeAttribute(name) {
    delete this.attributes[name];
  }
  matches(selector) {
    return selector.split(",").some((s) => matchesOne(this, s));
  }
  closest(selector) {
    let el = this;
    while (el && el.matches) {
      if (el.matches(selector)) return el;
      el = el.parentNode;
    }
    return null;
  }
  querySelectorAll(selector) {
    const out = [];
    const walk = (el) => {
      el.children.forEach((c) => {
        if (c.matches(selector)) out.push(c);
        walk(c);
      });
    };
    walk(this);
    return out; // arrays have forEach, like NodeList
  }
  querySelector(selector) {
    return this.querySelectorAll(selector)[0] || null;
  }
  addEventListener(type, fn) {
    (this.listeners[type] = this.listeners[type] || []).push(fn);
  }
}

// Builds a container from [tag, text] pairs, e.g. [["h2", "Todo"], ["p", "x"]],
// as flat siblings — the shape goldmark renders headings in.
function buildContainer(spec) {
  const container = new FakeElement("div");
  spec.forEach(([tag, text]) => {
    const el = new FakeElement(tag);
    el.textContent = text || "";
    container.appendChild(el);
  });
  return container;
}

// Runs a static/ script against a fresh fake window/document and returns the
// window, so tests can call whatever the script exposed on it.
function loadStaticScript(name) {
  const document = {
    body: new FakeElement("body"),
    createElement: (tag) => new FakeElement(tag),
  };
  const window = { document };
  const context = vm.createContext({ window, document });
  const source = fs.readFileSync(path.join(__dirname, "..", "..", "static", name), "utf8");
  vm.runInContext(source, context, { filename: name });
  return window;
}

// Fires every listener registered on el for type (no bubbling).
function dispatch(el, type, event) {
  (el.listeners[type] || []).forEach((fn) => fn(Object.assign({ target: el }, event)));
}

// Simulates a click bubbling to document.body, where foldable-headings.js
// has its one delegated listener.
function click(window, target) {
  (window.document.body.listeners.click || []).forEach((fn) => fn({ target }));
}

module.exports = { FakeElement, buildContainer, loadStaticScript, click, dispatch };
