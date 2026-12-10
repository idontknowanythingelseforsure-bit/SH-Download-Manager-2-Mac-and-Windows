// SH Download Manager 2's download button over videos (a content script, in every page and
// frame). Our own design: a small pill at the video's edge that appears while the pointer is
// over the video (or it has the keyboard's focus) and fades when the pointer rests or leaves.
// Clicking it opens the app's Download video window for this page (an embedded player's own
// address, which yt-dlp understands), with the video's own address when it has a plain one. It can be dragged along the video's edge, and stays where
// it was put on that site. Its menu hides it on this video, keeps it off the site (the app's
// Options → General → Download panels lists those sites), or opens those settings. The app
// decides where it may show at all (the native host: integration on, this browser captured,
// the button on, the site not excluded).
(() => {
  // One button per page: a copy cut off from the extension (after an update) gives way to the
  // new one.
  const prev = globalThis.__mdmVideoButton;
  if (prev && typeof prev === "object" && prev.alive()) return;
  if (prev && typeof prev.teardown === "function") prev.teardown();
  const ext = globalThis.browser ?? globalThis.chrome;

  // A video worth a button: big enough to be content, not a short muted looping clip (an
  // animated picture or a background). A sound player (<audio> with controls) gets one too.
  const MIN_W = 200;
  const MIN_H = 112;
  const MIN_AUDIO_H = 24;
  const CLIP_S = 15;
  // Shown this long after the pointer last moved over the video, kept while it is on the button.
  const IDLE_MS = 2600;
  const INSET = 10;
  const DRAG_PX = 4;
  // Our app icon (extension/icons/icon-48.png, as data: no extension file is exposed to pages).
  const LOGO = "data:image/png;base64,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";

  const t = (key, ...subs) => ext.i18n.getMessage(key, subs) || FALLBACK[key] || key;
  const FALLBACK = {
    video_download: "Download video",
    video_more: "More options",
    video_hide_here: "Hide on this video",
    video_settings: "Button settings...",
    video_sent: "Sent to SH Download Manager 2",
    video_queued: "Downloading in SH Download Manager 2",
    video_failed: "SH Download Manager 2 isn't installed or didn't start",
    video_off: "The download button is off on this site",
    video_drm: "Protected video: it can't be saved",
    video_unnamed: "Can't tell which video this is: open its own page and try there",
    video_drag: "Drag to move it along the video's edge",
    video_qualities: "Video qualities",
    video_qualities_loading: "Looking up the qualities...",
    video_qualities_none: "No qualities found for this video",
  };
  // To the background. After the extension was updated or removed, this page's copy of the script
  // is cut off from it (calls throw at once): then it takes itself away.
  const send = (m) => {
    try {
      if (!ext.runtime?.id) throw new Error("gone");
      return ext.runtime.sendMessage(m).catch(() => ({ ok: false }));
    } catch {
      teardown();
      return Promise.resolve({ ok: false, gone: true });
    }
  };
  const host = location.hostname;
  // The address the app looks the video up by — the video's, not the page's. Most pages that play
  // a video are not the video's page: YouTube's home, a search, a channel or a playlist carries a
  // list in its address ("recommended", the results, the channel's videos), and yt-dlp reads such
  // an address as the list, so the app offered the whole feed instead of the video the button was
  // on. A watch page opened from a mix or a playlist has the same problem one level down
  // (…&list=…&index=…): its own page is watch?v=<id>, and nothing else.
  //
  // Null when the page plays a video but its DOM doesn't name it: YouTube's channel masthead player
  // has no video-id attribute, no link to the video inside the player and a blob: source. The page
  // itself never goes to the app then (a channel is a whole list to yt-dlp): the background asks
  // the player what it plays, in the page's own world (background.js playingVideo), and this
  // answer is only what it falls back on.
  function videoPage(v) {
    const watch = (id) =>
      /^[\w-]+$/.test(id || "") ? `https://www.youtube.com/watch?v=${id}` : null;
    try {
      const url = new URL(location.href);
      const name = url.hostname.replace(/^(www|m|music)\./, "");
      if (name === "youtu.be") {
        const id = url.pathname.split("/")[1];
        if (watch(id)) return `https://youtu.be/${id}`;
      }
      if (name === "youtube.com" || name === "youtube-nocookie.com") {
        // An embed's own page is the video's (…/embed/<id>).
        if (url.pathname.startsWith("/embed/")) {
          const id = watch(url.pathname.split("/")[2]);
          if (id) return id;
        }
        // A Short's or a live stream's own page (/shorts/<id>, /live/<id>). yt-dlp reads these as
        // the same one video as watch?v=<id>.
        const [, kind, pathId] = url.pathname.split("/");
        if (kind === "shorts" || kind === "live") {
          const id = watch(pathId);
          if (id) return id;
        }
        // The page is this video's own: a watch page, with or without a list on it.
        const own = watch(url.searchParams.get("v"));
        if (own && url.pathname.startsWith("/watch")) return own;
        const shown = watch(document.querySelector("ytd-watch-flexy")?.getAttribute("video-id"));
        if (shown && url.pathname.startsWith("/watch")) return shown;
        const player = watch(document.querySelector("#movie_player")?.getAttribute("video-id"));
        if (player) return player;
        // A player inside the card it belongs to (a feed, a search, a playlist): the card links to
        // the video. Only a container that names exactly one video counts — walking on into the
        // page's column would find some other card's link and send the wrong video, which is worse
        // than sending none.
        for (let node = v, i = 0; node && i < 12; i += 1, node = node.parentElement) {
          const ids = new Set();
          for (const a of node.querySelectorAll?.('a[href*="/watch?"], a[href*="youtu.be/"]') || []) {
            const link = new URL(a.href, location.href);
            const id = link.hostname.endsWith("youtu.be")
              ? link.pathname.split("/")[1]
              : link.searchParams.get("v");
            if (watch(id)) ids.add(id);
          }
          if (ids.size === 1) return watch([...ids][0]);
          if (ids.size > 1) break;
        }
        // A page that plays a video and names none: not the video's page, so not the app's.
        return null;
      }
    } catch {
      // Not an address this page can reason about: its own follows.
    }
    return location.href;
  }

  // The address this page first loaded at (`download`: a page that moves in place keeps its first
  // page's og:title).
  const landedAt = location.href;
  const reduced = matchMedia("(prefers-reduced-motion: reduce)").matches;

  // "Hide on this video": the video's address (players reuse one element for the next video),
  // else the element.
  const dismissed = new WeakSet();
  const dismissedSrc = new Set();
  const isDismissed = (v) => dismissed.has(v) || (v.currentSrc && dismissedSrc.has(v.currentSrc));
  let allowed = null; // asked once per page: may it show here?
  let place = { x: 1, y: 0 }; // where on the edge: fractions of the room, top right by default
  let chosen = false; // the user put it where it is (dragged it, on this site): theirs, never moved for a page's control
  let auto = { v: null, at: null, t: 0 }; // the spot found for this video, kept for a moment
  const AUTO_MS = 400;
  let video = null; // the video it is over
  let lastMove = 0;
  let pointer = { x: -1, y: -1 };
  let menuOpen = false;
  let dragging = null;
  let busy = false;
  let flashing = false;
  let raf = 0;
  let scan = 0;
  // Kept on screen while the keyboard is on it (not after a mouse click: that leaves focus too),
  // or on the video's player (its own controls).
  const keyboardOn = () =>
    Boolean(shadow.activeElement && shadow.activeElement.matches(":focus-visible")) || playerFocused();
  let focusedPlayer = null;
  const playerFocused = () =>
    Boolean(video && focusedPlayer && document.activeElement === focusedPlayer && focusedPlayer.contains(video));

  // ---- the button: a closed shadow tree the page's styles and scripts can't reach ----------
  const root = document.createElement("mdm-video-button");
  // Each with !important: a page's own rules can't hide or move it.
  for (const [k, v] of Object.entries({
    all: "initial", position: "fixed", "z-index": "2147483647", left: "0", top: "0", display: "none",
    contain: "layout style", opacity: "1", visibility: "visible", "pointer-events": "auto",
  })) root.style.setProperty(k, v, "important");
  const shadow = root.attachShadow({ mode: "closed" });
  const CSS = `
:host { all: initial; }
* { box-sizing: border-box; }
/* A light, glossy panel that stands out over a dark video, with our icon: the classic download
   button's feel, made modern (rounded, crisp type, soft shadow and motion). */
.pill {
  display: flex; align-items: stretch; height: 34px; border-radius: 9px;
  background: linear-gradient(#ffffff, #f1f4f8 48%, #e3e8ef 52%, #eef2f6);
  color: #17324d; border: 1px solid rgba(23, 50, 77, .28);
  box-shadow: 0 4px 14px rgba(0, 0, 0, .32), 0 1px 0 rgba(255, 255, 255, .9) inset;
  font: 600 13px/1 "Segoe UI", system-ui, -apple-system, Roboto, sans-serif;
  opacity: 0; transform: translateY(-3px) scale(.98);
  transition: opacity .16s ease-out, transform .16s ease-out, filter .12s;
  user-select: none; -webkit-user-select: none; touch-action: none; white-space: nowrap;
}
.pill.shown { opacity: 1; transform: none; }
.pill.dragging { cursor: grabbing; box-shadow: 0 10px 28px rgba(0, 0, 0, .45); transition: none; }
.pill.dragging .go { cursor: grabbing; }
.pill.ok { background: linear-gradient(#f2fff6, #d4f3df); border-color: #2f9a5b; color: #135c33; }
.pill.err { background: linear-gradient(#fff4f4, #f6d6d6); border-color: #c24848; color: #7d1f1f; }
button {
  /* all: unset resets box-sizing too, past the rule above: without it a menu item's 100 % width
     plus its padding ran past the menu's edge (#81). */
  all: unset; box-sizing: border-box; display: flex; align-items: center; gap: 8px;
  color: inherit; cursor: pointer; font: inherit;
}
.go { padding: 0 12px 0 8px; border-radius: 8px 0 0 8px; cursor: grab; }
.more { padding: 0 9px; border-left: 1px solid rgba(23, 50, 77, .18); border-radius: 0 8px 8px 0; }
.go:hover, .more:hover { background: linear-gradient(rgba(214, 232, 255, .9), rgba(182, 212, 250, .9)); }
.go:active, .more:active { background: rgba(160, 196, 242, .9); }
button:focus-visible { outline: 2px solid #2a78d6; outline-offset: -2px; }
.go img { width: 22px; height: 22px; flex: none; filter: drop-shadow(0 1px 1px rgba(0, 0, 0, .25)); }
.more svg { width: 12px; height: 12px; color: #3b5876; }
.compact .label { display: none; }
.compact .go { padding: 0 6px; border-radius: 8px 0 0 8px; }
.menu {
  position: absolute; min-width: 210px; padding: 4px; border-radius: 9px;
  background: #fbfcfe; color: #17324d; border: 1px solid rgba(23, 50, 77, .22);
  box-shadow: 0 12px 32px rgba(0, 0, 0, .35);
  font: 400 13px/1.2 "Segoe UI", system-ui, -apple-system, Roboto, sans-serif;
  display: none; overflow: auto;
}
.menu.open { display: block; }
.menu button { display: block; width: 100%; padding: 8px 12px; border-radius: 6px; cursor: default; }
.menu button:hover, .menu button:focus-visible { background: #dceafb; outline: none; }
.menu hr { border: 0; border-top: 1px solid rgba(23, 50, 77, .12); margin: 4px 2px; }
/* The video's qualities, from the app (yt-dlp): one row each, the size on the right. */
.qualities { display: none; }
.qualities.shown { display: block; }
.menu .quality { display: flex; align-items: baseline; gap: 10px; text-align: left; }
.menu .quality .what { flex: 1 1 auto; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.menu .quality .size {
  flex: none; color: #5a7691; font-size: 12px; font-variant-numeric: tabular-nums;
}
.menu .note { padding: 7px 12px; color: #6d849c; }
.menu.wide { min-width: 270px; }
@media (prefers-reduced-motion: reduce) { .pill { transition: none; transform: none; } }
`;
  // A constructed sheet: a page whose Content-Security-Policy refuses inline styles can't strip
  // it (Firefox applies the page's policy to what a content script adds).
  try {
    const sheet = new CSSStyleSheet();
    sheet.replaceSync(CSS);
    shadow.adoptedStyleSheets = [sheet];
  } catch {
    const style = document.createElement("style");
    style.textContent = CSS;
    shadow.appendChild(style);
  }
  shadow.innerHTML += `
<div class="pill" part="pill">
  <button class="go" type="button">
    <img alt="" draggable="false">
    <span class="label"></span>
  </button>
  <button class="more" type="button" aria-haspopup="menu" aria-expanded="false">
    <svg viewBox="0 0 12 12" fill="none" stroke="currentColor" stroke-width="1.6"
      stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 4.5 6 7.5l3-3"/></svg>
  </button>
</div>
<div class="menu" role="menu">
  <button role="menuitem" data-act="download"></button>
  <div class="qualities" role="group" aria-label=""></div>
  <hr>
  <button role="menuitem" data-act="hide"></button>
  <button role="menuitem" data-act="never"></button>
  <hr>
  <button role="menuitem" data-act="settings"></button>
</div>`;
  shadow.querySelector(".go img").src = LOGO;
  const pill = shadow.querySelector(".pill");
  const go = shadow.querySelector(".go");
  const label = shadow.querySelector(".label");
  const more = shadow.querySelector(".more");
  const menu = shadow.querySelector(".menu");
  const item = (act) => menu.querySelector(`[data-act="${act}"]`);
  pill.dir = ext.i18n.getMessage("@@bidi_dir") || "ltr";
  menu.dir = pill.dir;
  const idleLabel = t("video_download");
  label.textContent = idleLabel;
  go.title = `${idleLabel} — ${t("video_drag")}`;
  go.setAttribute("aria-label", idleLabel);
  more.title = t("video_more");
  more.setAttribute("aria-label", t("video_more"));
  item("download").textContent = idleLabel;
  item("hide").textContent = t("video_hide_here");
  item("never").textContent = ext.i18n.getMessage("video_never_site", [host]) || `Never on ${host}`;
  item("settings").textContent = t("video_settings");

  // ---- the qualities: the app's, for this video (yt-dlp asks the site) ----------------------
  // The menu's rows under the download button: each resolution, then the sound alone, the size
  // when the site says it. Picked, the app adds that quality at once (no window).
  const qualities = shadow.querySelector(".qualities");
  qualities.setAttribute("aria-label", t("video_qualities"));
  let qualityPage = ""; // the video the rows are for
  let qualityAt = 0; // when they came
  let qualityRows = null; // the app's answer, kept while the menu is reopened on it
  // The video's own title (yt-dlp's), which names the file the app adds: the page's
  // document title would take its site's name along ("... - YouTube").
  let qualityTitle = "";
  let qualityBusy = false;
  const QUALITY_MS = 120000;

  function sizeText(n) {
    if (!Number.isFinite(n) || n <= 0) return "";
    const mb = n / (1024 * 1024);
    if (mb >= 1024) return `${(mb / 1024).toFixed(1)} GB`;
    return mb >= 10 ? `${Math.round(mb)} MB` : `${mb.toFixed(1)} MB`;
  }

  // `1080p 60fps MP4` → `MP4 file, quality 1080p 60fps HD (video + audio)`;
  // `Audio only MP3 320 kbps` → `Audio only, MP3 (320 kbps)`; `Audio only original M4A` →
  // `Audio only, M4A (original)`.
  function qualityText(c) {
    const ext = String(c.ext || "").toUpperCase();
    const label = String(c.label || "").trim();
    if (c.audio) {
      const original = /^Audio only original\s*(.*)$/i.exec(label);
      if (original) return `Audio only, ${(original[1] || ext || "audio").toUpperCase()} (original)`;
      const rest = label.replace(/^Audio only\s*/i, "").trim();
      const kbps = /^([A-Za-z0-9]+)\s+(\d+\s*kbps)$/.exec(rest);
      if (kbps) return `Audio only, ${kbps[1].toUpperCase()} (${kbps[2].toLowerCase()})`;
      return `Audio only, ${rest || ext || "audio"}`;
    }
    const kind = `${ext || "video"} file, quality `;
    const m = /^(\d+p)(?:\s+(\d+fps))?\b/i.exec(label);
    if (m) {
      const hd = Number(m[1]) >= 720 ? " HD" : "";
      const fps = m[2] ? ` ${m[2]}` : "";
      return `${kind}${m[1]}${fps}${hd} (video + audio)`;
    }
    // No resolution (a plain file, a stream by bitrate): what the app called it.
    return `${kind}${label || "video"} (video + audio)`;
  }

  function renderQualities(state, answer) {
    qualities.textContent = "";
    qualities.classList.add("shown");
    menu.classList.add("wide");
    const line = (cls, text) => {
      const el = document.createElement("div");
      el.className = cls;
      el.textContent = text;
      qualities.appendChild(el);
      return el;
    };
    if (state === "loading") return line("note", t("video_qualities_loading"));
    if (state === "error") return line("note", String(answer || t("video_qualities_none")));
    const choices = (answer && answer.choices) || [];
    if (!choices.length) return line("note", t("video_qualities_none"));
    qualityTitle = String((answer && answer.title) || "").trim();
    for (const c of choices) {
      const b = document.createElement("button");
      b.type = "button";
      b.className = "quality";
      b.setAttribute("role", "menuitem");
      b.dataset.selector = String(c.selector || "");
      b.dataset.ext = String(c.ext || "");
      b.dataset.size = c.size == null ? "" : String(c.size);
      const what = document.createElement("span");
      what.className = "what";
      what.textContent = qualityText(c);
      const size = document.createElement("span");
      size.className = "size";
      size.textContent = sizeText(Number(c.size));
      b.append(what, size);
      b.title = `${c.label || what.textContent}${size.textContent ? ` - ${size.textContent}` : ""}`;
      qualities.appendChild(b);
    }
  }

  // Asked when the menu opens (and kept for two minutes for the same video): a fresh address,
  // the page's own player what plays it, then the app.
  async function loadQualities() {
    if (!video) return;
    const page = videoPage(video);
    if (!page) {
      qualityPage = "";
      renderQualities("error", t("video_unnamed"));
      return position();
    }
    if (page === qualityPage && qualityBusy) return;
    if (page === qualityPage && qualityRows && Date.now() - qualityAt < QUALITY_MS) {
      renderQualities("answer", qualityRows);
      return position();
    }
    qualityPage = page;
    qualityBusy = true;
    renderQualities("loading");
    position();
    try {
      const box = video.getBoundingClientRect();
      const r = await send({
        type: "video-formats",
        url: page,
        title: (document.title || "").trim(),
        at: { x: box.left + box.width / 2, y: box.top + box.height / 2 },
      });
      if (qualityPage !== page) return;
      if (r && r.ok) {
        qualityRows = r;
        qualityAt = Date.now();
        renderQualities("answer", r);
      } else {
        qualityRows = null;
        renderQualities("error", (r && (r.error || r.why)) || t("video_qualities_none"));
      }
      position();
    } finally {
      qualityBusy = false;
    }
  }

  // One of the rows: that quality, added by the app at once.
  async function pick(b) {
    if (busy || !video) return;
    closeMenu();
    busy = true;
    try {
      const box = video.getBoundingClientRect();
      const size = Number(b.dataset.size);
      const r = await send({
        type: "video-quality",
        url: videoPage(video),
        selector: b.dataset.selector,
        ext: b.dataset.ext,
        size: Number.isFinite(size) && size > 0 ? size : 0,
        title: qualityTitle || (document.title || "").trim(),
        at: { x: box.left + box.width / 2, y: box.top + box.height / 2 },
      });
      if (r.gone) return;
      flash(r.ok ? "ok" : "err", t(r.ok ? "video_queued" : "video_failed"));
    } finally {
      busy = false;
    }
  }

  // ---- which video ----------------------------------------------------------------------------
  const videos = document.getElementsByTagName("video");
  const audios = document.getElementsByTagName("audio");

  // Videos inside open shadow roots (players built as web components), looked for again every
  // few seconds at most.
  let shadowed = [];
  let shadowedAt = 0;
  function shadowVideos() {
    if (Date.now() - shadowedAt < 3000) return shadowed;
    shadowedAt = Date.now();
    const found = [];
    const walk = (root, depth) => {
      if (depth > 4) return;
      const w = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT);
      for (let n = w.nextNode(), seen = 0; n && seen < 20000; n = w.nextNode(), seen++) {
        if (n.shadowRoot) {
          found.push(...n.shadowRoot.querySelectorAll("video"));
          walk(n.shadowRoot, depth + 1);
        }
      }
    };
    walk(document.documentElement, 0);
    shadowed = found;
    return found;
  }

  function eligible(v) {
    if (!v.isConnected || isDismissed(v)) return false;
    const r = v.getBoundingClientRect();
    const audio = v instanceof HTMLAudioElement;
    if (audio ? !v.controls || r.width < MIN_W || r.height < MIN_AUDIO_H : r.width < MIN_W || r.height < MIN_H) {
      return false;
    }
    // A short muted loop without controls: a moving picture, not something to save.
    if (v.muted && v.loop && !v.controls && !(v.duration > CLIP_S)) return false;
    const s = getComputedStyle(v);
    return s.visibility !== "hidden" && s.display !== "none" && Number(s.opacity) > 0.05;
  }

  // The topmost eligible video under (x, y): players lay their controls over the video, so the
  // video itself rarely gets the pointer's events.
  function videoAt(x, y) {
    let best = null;
    for (const v of [...videos, ...audios, ...shadowVideos()]) {
      const r = v.getBoundingClientRect();
      if (x < r.left || x > r.right || y < r.top || y > r.bottom || !eligible(v)) continue;
      if (!best || r.width * r.height < best.r.width * best.r.height) best = { v, r };
    }
    return best && best.v;
  }

  // ---- placing it -------------------------------------------------------------------------
  // `place` is where it sits in the room the video leaves around it: x and y from 0 to 1, one of
  // them 0 or 1 (on an edge).
  function rects() {
    const r = video.getBoundingClientRect();
    const w = pill.offsetWidth || 150;
    const h = pill.offsetHeight || 32;
    return { r, w, h, roomX: Math.max(0, r.width - w - 2 * INSET), roomY: Math.max(0, r.height - h - 2 * INSET) };
  }

  // Is a control of the page under this spot (a viewport rectangle)? What counts is something
  // on top of the video that the user clicks and that is much smaller than the video: a button,
  // a small link, a watch-later or menu button on a preview (#421); a link or layer over the
  // whole video isn't one. On the video itself, and below it, is nothing to cover.
  function onControl(b, video, videoRect) {
    const area = (x) => Math.max(0, x.width) * Math.max(0, x.height);
    const small = (el) => area(el.getBoundingClientRect()) < area(videoRect) / 5;
    const points = [
      [(b.left + b.right) / 2, (b.top + b.bottom) / 2],
      [b.left + 4, b.top + 4],
      [b.right - 4, b.top + 4],
      [b.left + 4, b.bottom - 4],
      [b.right - 4, b.bottom - 4],
    ];
    for (const [x, y] of points) {
      for (const el of document.elementsFromPoint(x, y)) {
        if (el === root) continue;
        if (el === video || el.contains(video)) break;
        const control = el.closest("button, [role=button], a[href], input, select, [onclick]");
        if (control && !control.contains(video) && small(control)) return true;
        if (small(el) && getComputedStyle(el).cursor === "pointer") return true;
      }
    }
    return false;
  }

  // Where it goes now: the place the user gave it, else the default corner, or the next corner
  // free of the page's own controls (a thumbnail's watch-later button at the top right, #421).
  function spot(r, w, h, roomX, roomY) {
    if (chosen) return place;
    const now = Date.now();
    if (auto.v === video && now - auto.t < AUTO_MS) return auto.at;
    let at = place;
    for (const c of [place, { x: 0, y: 0 }, { x: 0, y: 1 }, { x: 1, y: 1 }]) {
      const left = r.left + INSET + c.x * roomX;
      const top = r.top + INSET + c.y * roomY;
      if (!onControl({ left, top, right: left + w, bottom: top + h }, video, r)) {
        at = c;
        break;
      }
    }
    auto = { v: video, at, t: now };
    return at;
  }

  function position() {
    if (!video) return;
    const { r, w, roomX, roomY } = rects();
    // A narrow video gets the icon only.
    pill.classList.toggle("compact", r.width < 360);
    const at = dragging ? dragging.at : spot(r, w, pill.offsetHeight || 32, roomX, roomY);
    const left = r.left + INSET + at.x * roomX;
    // In the part of the video on screen: one scrolled half out keeps its button in view.
    const h = pill.offsetHeight || 32;
    const visTop = Math.max(r.top, 0) + INSET;
    const visBottom = Math.min(r.bottom, innerHeight) - INSET - h;
    const top = Math.min(Math.max(r.top + INSET + at.y * roomY, visTop), Math.max(visTop, visBottom));
    root.style.setProperty("transform", `translate(${Math.round(left)}px, ${Math.round(top)}px)`, "important");
    if (menuOpen) placeMenu(top, left, w);
  }

  // The menu opens below the button, or above it near the bottom of the window; aligned with
  // whichever of its sides is nearer the video's middle. With the qualities' rows it can be
  // taller than the window: it scrolls, inside a height that fits.
  function placeMenu(top, left, w) {
    menu.style.maxHeight = `${Math.max(160, Math.min(innerHeight - 20, 520))}px`;
    const h = menu.offsetHeight;
    const below = top + 36 + h < innerHeight;
    menu.style.top = below ? "36px" : `${-h - 4}px`;
    const { r } = rects();
    const rightHalf = left + w / 2 > r.left + r.width / 2;
    menu.style.left = rightHalf ? "" : "0";
    menu.style.right = rightHalf ? "0" : "";
  }

  // Snap a free spot (fractions, after a drag) to the nearest edge.
  function snap(at) {
    const d = { left: at.x, right: 1 - at.x, top: at.y, bottom: 1 - at.y };
    const edge = Object.keys(d).reduce((a, b) => (d[a] <= d[b] ? a : b));
    // Along the edge it stays where it was dropped, but close to a corner it goes into it.
    const c = (n) => (n < 0.08 ? 0 : n > 0.92 ? 1 : n);
    if (edge === "left") return { x: 0, y: c(at.y) };
    if (edge === "right") return { x: 1, y: c(at.y) };
    if (edge === "top") return { x: c(at.x), y: 0 };
    return { x: c(at.x), y: 1 };
  }

  // ---- showing and hiding ---------------------------------------------------------------------
  function attach() {
    // Over the video in fullscreen: inside the fullscreen element (a fullscreen <video> itself
    // can't hold it: then it hides).
    const fs = document.fullscreenElement;
    const parent = fs && fs !== video && fs.contains(video) ? fs : document.documentElement;
    if (root.parentNode !== parent) parent.appendChild(root);
    return !(fs && (fs === video || !fs.contains(video)));
  }

  function show(v) {
    if (video !== v) {
      video = v;
      closeMenu();
    }
    if (!attach()) return hide(true);
    root.style.setProperty("display", "block", "important");
    position();
    if (!pill.classList.contains("shown")) requestAnimationFrame(() => pill.classList.add("shown"));
    if (!raf) raf = requestAnimationFrame(tick);
  }

  // `now`: at once and whatever has the focus (dismissed, the video gone).
  function hide(now) {
    if (!now && (menuOpen || dragging || keyboardOn())) return;
    if (now) {
      closeMenu();
      shadow.activeElement?.blur();
    }
    pill.classList.remove("shown");
    cancelAnimationFrame(raf);
    raf = 0;
    const was = video;
    setTimeout(() => {
      if (!pill.classList.contains("shown") && video === was) root.style.setProperty("display", "none", "important");
    }, now || reduced ? 0 : 180);
  }

  // While shown: follow the video (scrolling, layout) and fade when the pointer rests.
  function tick() {
    raf = 0;
    if (!video || !video.isConnected || !eligible(video)) {
      video = null;
      return hide(true);
    }
    const r = video.getBoundingClientRect();
    const over =
      pointer.x >= r.left && pointer.x <= r.right && pointer.y >= r.top && pointer.y <= r.bottom;
    const onButton = root.matches(":hover");
    if (!onButton && !menuOpen && !dragging && !keyboardOn() && (!over || Date.now() - lastMove > IDLE_MS)) {
      return hide();
    }
    position();
    raf = requestAnimationFrame(tick);
  }

  // At most one look per frame, however fast the pointer moves.
  function onMove(e) {
    pointer = { x: e.clientX, y: e.clientY };
    lastMove = Date.now();
    if (!scan) scan = requestAnimationFrame(look);
  }

  function look() {
    scan = 0;
    if (dragging || allowed === false) return;
    const v = videoAt(pointer.x, pointer.y);
    if (!v) return;
    if (allowed === null) return void ask().then(() => allowed && look());
    show(v);
  }

  async function ask() {
    if (allowed !== null) return;
    allowed = false; // until answered: one question per page
    const r = await send({ type: "panel" });
    allowed = Boolean(r && r.on);
    if (allowed) {
      try {
        const { positions } = await ext.storage.local.get({ positions: {} });
        if (positions[host]) {
          place = snap(positions[host]);
          chosen = true;
        }
      } catch {
        // Default spot.
      }
    }
  }

  // ---- acting ---------------------------------------------------------------------------------
  async function download() {
    if (busy || !video) return;
    busy = true;
    try {
      closeMenu();
      // Encrypted (DRM): no tool can save it; say so rather than send it.
      if (video.mediaKeys) return flash("err", t("video_drm"));
      const src = /^https?:/i.test(video.currentSrc || "") ? video.currentSrc : "";
      // A page that moved in place keeps its first page's og:title; its document title follows.
      const og = location.href === landedAt ? document.querySelector('meta[property="og:title"]')?.content : "";
      const title = (og || document.title || "").trim();
      // The middle of the video: where the background asks the page's own player what it plays.
      const box = video.getBoundingClientRect();
      const at = { x: box.left + box.width / 2, y: box.top + box.height / 2 };
      // Asked now, not kept: one <video> plays many videos at the same address (a feed's previews).
      const r = await send({ type: "video", src, title, url: videoPage(video), at });
      if (r.gone) return;
      flash(r.ok ? "ok" : "err", t(r.ok ? "video_sent" : r.why === "options" ? "video_off" : r.why === "unnamed" ? "video_unnamed" : "video_failed"));
    } finally {
      busy = false;
    }
  }

  // A short confirmation on the button itself, then back to normal.
  function flash(kind, text) {
    flashing = true;
    pill.classList.remove("ok", "err");
    pill.classList.add(kind);
    label.textContent = text;
    lastMove = Date.now();
    position();
    setTimeout(() => {
      flashing = false;
      pill.classList.remove(kind);
      label.textContent = idleLabel;
      if (video) position();
    }, 2200);
  }

  function openMenu() {
    menuOpen = true;
    menu.classList.add("open");
    more.setAttribute("aria-expanded", "true");
    position();
    menu.querySelector("button").focus();
    loadQualities();
  }

  function closeMenu() {
    if (!menuOpen) return;
    menuOpen = false;
    menu.classList.remove("open");
    more.setAttribute("aria-expanded", "false");
  }

  menu.addEventListener("click", (e) => {
    if (!e.isTrusted) return;
    const row = e.target.closest?.(".quality");
    if (row) return pick(row);
    const act = e.target.closest("[data-act]")?.dataset.act;
    if (act) run(act);
  });

  async function run(act) {
    if (act === "download") return download();
    closeMenu();
    if (act === "hide") {
      dismissed.add(video);
      if (video.currentSrc) dismissedSrc.add(video.currentSrc);
      video = null;
      return hide(true);
    }
    if (act === "never") {
      allowed = false;
      video = null;
      hide(true);
      return send({ type: "hide-site" });
    }
    if (act === "settings") send({ type: "options" });
  }

  more.addEventListener("click", () => (menuOpen ? closeMenu() : openMenu()));

  // Keys: Escape closes the menu, arrows move through it.
  shadow.addEventListener("keydown", (e) => {
    if (e.key === "Escape" && menuOpen) {
      closeMenu();
      more.focus();
      e.stopPropagation();
    } else if (menuOpen && (e.key === "Enter" || e.key === " ") && menu.contains(shadow.activeElement)) {
      // The focused command, whatever the browser does with a key on a button.
      const row = shadow.activeElement.closest?.(".quality");
      if (row) pick(row);
      else run(shadow.activeElement.dataset.act);
      e.preventDefault();
    } else if (menuOpen && (e.key === "ArrowDown" || e.key === "ArrowUp")) {
      const items = [...menu.querySelectorAll("button")];
      const i = items.indexOf(shadow.activeElement);
      items[(i + (e.key === "ArrowDown" ? 1 : items.length - 1)) % items.length].focus();
      e.preventDefault();
    }
  });

  // The main part: a click downloads, a drag moves it (and is not a click).
  // Only the user's own clicks and keys (never events a page script makes up).
  go.addEventListener("pointerdown", (e) => {
    if (e.button !== 0 || !video || !e.isTrusted) return;
    const { r, roomX, roomY } = rects();
    dragging = {
      id: e.pointerId,
      startX: e.clientX,
      startY: e.clientY,
      // Where in the button it was taken.
      dx: e.clientX - (r.left + INSET + (chosen ? place : auto.at || place).x * roomX),
      dy: e.clientY - (r.top + INSET + (chosen ? place : auto.at || place).y * roomY),
      at: chosen ? place : auto.at || place,
      moved: false,
    };
    go.setPointerCapture(e.pointerId);
    e.preventDefault();
  });
  go.addEventListener("pointermove", (e) => {
    if (!dragging || e.pointerId !== dragging.id) return;
    if (!dragging.moved && Math.hypot(e.clientX - dragging.startX, e.clientY - dragging.startY) < DRAG_PX) return;
    if (!dragging.moved) {
      dragging.moved = true;
      closeMenu();
      pill.classList.add("dragging");
    }
    const { r, roomX, roomY } = rects();
    const c = (n) => Math.min(1, Math.max(0, n));
    dragging.at = {
      x: roomX ? c((e.clientX - dragging.dx - r.left - INSET) / roomX) : 0,
      y: roomY ? c((e.clientY - dragging.dy - r.top - INSET) / roomY) : 0,
    };
    position();
  });
  const endDrag = (e) => {
    if (!dragging || e.pointerId !== dragging.id) return;
    const d = dragging;
    dragging = null;
    pill.classList.remove("dragging");
    if (!d.moved) {
      if (e.type === "pointerup") download();
      return;
    }
    place = snap(d.at);
    chosen = true;
    position();
    lastMove = Date.now();
    // Remembered per site, not in a private window (it would keep the site's name), and the
    // 200 sites used last only.
    if (ext.extension?.inIncognitoContext) return;
    try {
      ext.storage.local
        .get({ positions: {} })
        .then(({ positions }) => {
          delete positions[host];
          positions[host] = place;
          const sites = Object.keys(positions);
          for (const s of sites.slice(0, Math.max(0, sites.length - 200))) delete positions[s];
          return ext.storage.local.set({ positions });
        })
        .catch(() => {});
    } catch {
      teardown();
    }
  };
  go.addEventListener("pointerup", endDrag);
  go.addEventListener("pointercancel", endDrag);
  // Keyboard: Enter / Space (a real button's click without a pointer).
  go.addEventListener("click", (e) => {
    if (e.detail === 0 && e.isTrusted) download();
  });

  // ---- wiring -----------------------------------------------------------------------------------
  // The extension updated or removed under this page: the button and its listeners go (a fresh
  // copy of this script comes with the new extension).
  function teardown() {
    cancelAnimationFrame(raf);
    cancelAnimationFrame(scan);
    removeEventListener("pointermove", onMove, true);
    removeEventListener("keydown", onTab, true);
    root.remove();
    allowed = false;
    video = null;
  }
  globalThis.__mdmVideoButton = { alive: () => Boolean(ext.runtime?.id), teardown };
  addEventListener("pointermove", onMove, { capture: true, passive: true });
  addEventListener("pointerdown", (e) => {
    if (menuOpen && !e.composedPath().includes(root)) closeMenu();
  }, { capture: true, passive: true });
  // A video with the keyboard's focus, or a player around one (its controls), gets the button
  // too, kept while the focus stays there; Tab goes from there to the button.
  addEventListener("focusin", (e) => {
    if (!(e.target instanceof Element) || e.composedPath().includes(root)) return;
    const t = e.target;
    const v =
      t instanceof HTMLMediaElement ? t : [...t.querySelectorAll("video, audio")].find(eligible) || null;
    if (!v || !eligible(v)) return;
    focusedPlayer = t;
    ask().then(() => {
      if (!allowed) return;
      lastMove = Date.now();
      show(v);
    });
  }, true);
  // Tab on the focused player moves into the button first; Tab from the button goes back to
  // the player and on from there (its own controls next), as if the button sat at its start.
  let tabOn = 0;
  function onTab(e) {
    if (e.key !== "Tab" || e.shiftKey) return;
    // The Tab that just left the button: on from the player, as the browser goes.
    if (Date.now() - tabOn < 100) {
      tabOn = 0;
      return;
    }
    if (video && playerFocused() && root.style.getPropertyValue("display") === "block") {
      go.focus();
      e.preventDefault();
    }
  }
  addEventListener("keydown", onTab, true);
  go.addEventListener("keydown", (e) => {
    if (e.key === "Tab" && !e.shiftKey && focusedPlayer && focusedPlayer.isConnected) {
      tabOn = Date.now();
      focusedPlayer.focus();
    }
  });
  document.addEventListener("fullscreenchange", () => video && show(video));
  addEventListener("blur", () => hide());
})();
