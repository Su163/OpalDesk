import {createVirtualGamepadState, gamepadStick} from "./virtual_gamepad_state.js";

const EN = {title: "On-screen controller", modern: "Modern", classic: "Classic", close: "Close controller",
  south: "A", east: "B", west: "X", north: "Y", view: "View", menu: "Menu",
  lb: "Left bumper", rb: "Right bumper", lt: "Left trigger", rt: "Right trigger",
  l3: "Left stick click", r3: "Right stick click", l: "Left stick", r: "Right stick",
  up: "Up", right: "Right", down: "Down", left: "Left"};
const ZH = {...EN, title: "虚拟手柄", modern: "现代", classic: "经典", close: "关闭手柄",
  view: "查看", menu: "菜单", lb: "左肩键", rb: "右肩键", lt: "左扳机", rt: "右扳机",
  l3: "左摇杆按下", r3: "右摇杆按下", l: "左摇杆", r: "右摇杆",
  up: "上", right: "右", down: "下", left: "左"};

function element(doc, kind, css, text = "") {
  const el = doc.createElement(kind);
  el.className = css;
  el.textContent = text;
  return el;
}

/** Mount after authenticated lease is granted. Caller owns wire ordering, heartbeat and leave. */
export function mountVirtualGamepad(parent, {onReport, onClose, language = "en", layout = "modern"}) {
  const doc = parent.ownerDocument;
  const host = doc.defaultView;
  const words = language.startsWith("zh") ? ZH : EN;
  const abort = new AbortController();
  const opts = {signal: abort.signal};
  const panel = element(doc, "section", "virtual-gamepad");
  panel.setAttribute("aria-label", words.title);
  const state = createVirtualGamepadState(onReport);
  const owners = new Map();
  const stickCaps = [];
  let disposed = false;
  function clear() {
    const active = [...owners.entries()];
    owners.clear();
    state.reset();
    for (const [owner, control] of active) {
      control.classList.remove("is-held");
      if (typeof owner === "number" && control.hasPointerCapture(owner)) control.releasePointerCapture(owner);
    }
    for (const el of stickCaps) el.style.transform = "";
  }
  function dispose() {
    if (disposed) return;
    disposed = true;
    clear();
    abort.abort();
    panel.remove();
  }
  function group(name, ...children) {
    const el = element(doc, "div", "virtual-gamepad__" + name);
    el.append(...children);
    return el;
  }
  function chrome(name, label, text, act) {
    const el = element(doc, "button", "virtual-gamepad__chrome", text);
    el.dataset.action = name;
    el.type = "button";
    el.setAttribute("aria-label", label);
    el.addEventListener("click", act, opts);
    return el;
  }
  const toggle = chrome("layout", words.modern + " / " + words.classic, "", () => {
    showLayout(layout === "classic" ? "modern" : "classic");
  });
  function showLayout(next) {
    clear();
    layout = next === "classic" ? "classic" : "modern";
    panel.dataset.layout = layout;
    toggle.setAttribute("aria-pressed", String(layout === "classic"));
    toggle.textContent = layout === "classic" ? words.classic : words.modern;
  }
  const close = chrome("close", words.close, "×", () => { dispose(); onClose?.(); });
  panel.append(group("header", element(doc, "strong", "", words.title), toggle, close));

  function wire(control, name, sample, analog = false) {
    const keyboard = "key:" + name;
    function begin(owner, value) {
      owners.set(owner, control);
      control.classList.add("is-held");
      state.set(owner, value);
    }
    function end(owner) {
      if (owners.get(owner) !== control) return;
      owners.delete(owner);
      if (![...owners.values()].includes(control)) control.classList.remove("is-held");
      state.release(owner);
    }
    control.addEventListener("pointerdown", event => {
      if (event.button !== 0) return;
      event.preventDefault();
      control.setPointerCapture(event.pointerId);
      begin(event.pointerId, sample(event));
    }, opts);
    if (analog) control.addEventListener("pointermove", event => {
      if (owners.get(event.pointerId) === control) state.set(event.pointerId, sample(event));
    }, opts);
    control.addEventListener("pointerup", event => end(event.pointerId), opts);
    for (const type of ["pointercancel", "lostpointercapture"]) {
      control.addEventListener(type, event => { if (owners.has(event.pointerId)) clear(); }, opts);
    }
    if (!analog) {
      for (const type of ["keydown", "keyup"]) control.addEventListener(type, event => {
        if (event.key !== " " && event.key !== "Enter") return;
        event.preventDefault();
        if (type === "keyup") end(keyboard);
        else if (!event.repeat) begin(keyboard, sample(event));
      }, opts);
      control.addEventListener("click", event => {
        if (event.detail !== 0 || owners.has(keyboard)) return;
        begin(keyboard, sample(event)); end(keyboard);
      }, opts);
    }
    control.addEventListener("blur", () => end(keyboard), opts);
  }
  function button(name, text = words[name]) {
    const el = element(doc, "button", "virtual-gamepad__button", text);
    el.type = "button";
    el.setAttribute("aria-label", words[name]);
    wire(el, name, () => name === "lt" || name === "rt" ? {[name]: 255} : {button: name});
    return el;
  }
  function stick(name) {
    const outer = element(doc, "div", "virtual-gamepad__stick");
    outer.setAttribute("role", "group");
    outer.setAttribute("aria-label", words[name]);
    const cap = element(doc, "span", "virtual-gamepad__cap");
    outer.append(cap);
    stickCaps.push(cap);
    wire(outer, name, event => {
      const box = outer.getBoundingClientRect();
      const radius = Math.max(1, Math.min(box.width, box.height) / 2);
      const [x, y] = gamepadStick((event.clientX - box.left - box.width / 2) / radius,
        (event.clientY - box.top - box.height / 2) / radius);
      cap.style.transform = "translate(" + (x / 32767 * 45) + "%," + (y / 32767 * 45) + "%)";
      return {[name + "x"]: x, [name + "y"]: y};
    }, true);
    outer.addEventListener("pointerup", () => { cap.style.transform = ""; }, opts);
    return group("stick-zone", outer, button(name + "3", name.toUpperCase() + "3"));
  }
  panel.append(
    group("shoulders", button("lt", "LT"), button("lb", "LB"), button("rb", "RB"), button("rt", "RT")),
    group("surface", group("diamond", button("up", "↑"), button("left", "←"), button("right", "→"), button("down", "↓")),
      stick("l"), group("middle", button("view"), button("menu")), stick("r"),
      group("diamond", button("north"), button("west"), button("east"), button("south"))));
  panel.addEventListener("focusout", event => { if (!panel.contains(event.relatedTarget)) clear(); }, opts);
  // Prevent the parent stream surface from interpreting these as mouse/key events.
  for (const type of ["pointerdown", "pointerup", "pointermove", "keydown", "keyup", "click", "contextmenu"]) {
    panel.addEventListener(type, event => event.stopPropagation(), opts);
  }
  host.addEventListener("blur", clear, opts);
  host.addEventListener("pagehide", clear, opts);
  doc.addEventListener("visibilitychange", () => { if (doc.hidden) clear(); }, opts);
  showLayout(layout);
  parent.append(panel);
  onReport(state.snapshot());
  return {dispose, neutral: clear, snapshot: state.snapshot};
}
