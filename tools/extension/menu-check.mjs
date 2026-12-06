// The download button's qualities menu, in a real browser and against a real site: the button
// is shown over a video, its menu is opened, the app looks the video up with yt-dlp, the rows it
// sends back are read (they live in the button's closed shadow root, which only the browser's own
// protocol reaches), one of them is clicked, and the app's list is asked whether that download
// started. A screenshot of the open menu is saved beside the run.
//
//   cargo build --release -p mdm-app -p mdm-nmhost; powershell -File tools\extension\pack.ps1
//   node tools/extension/menu-check.mjs [url]
//
// Needs the network (the video's page is looked up for real), yt-dlp installed in the app's data
// folder, the app running, and the native host registered (shdownloadmanager2-nmhost --register).
// MENU_OUT: where the screenshot goes (default target/menu-check.png).
import { spawn } from "node:child_process";
import fs from "node:fs";
import net from "node:net";
import os from "node:os";
import path from "node:path";
import { Pipe, root } from "./e2e.mjs";

const url = process.argv[2] || "https://www.youtube.com/watch?v=aqz-KE-bpKQ";
const out = process.env.MENU_OUT ? path.resolve(process.env.MENU_OUT) : path.join(root, "target", "menu-check.png");
const chrome =
  process.env.MENU_CHROME ||
  [
    `${process.env.ProgramFiles || "C:\\Program Files"}\\Google\\Chrome\\Application\\chrome.exe`,
    `${process.env.LOCALAPPDATA || ""}\\Google\\Chrome\\Application\\chrome.exe`,
  ].find((p) => fs.existsSync(p));
if (!chrome) throw new Error("no chrome.exe (MENU_CHROME)");

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// The app's channel (ipc.json): its token and port.
function endpoint() {
  const dir = process.env.APPDATA ? path.join(process.env.APPDATA, "shdownloadmanager2") : "";
  const file = path.join(dir, "ipc.json");
  if (!fs.existsSync(file)) throw new Error(`no ${file}: is the app running?`);
  return JSON.parse(fs.readFileSync(file, "utf8"));
}

// One request line, one answer line (crates/ipc: a question is answered with its object).
function ask(cmd, ms = 150000) {
  const ep = endpoint();
  return new Promise((resolve, reject) => {
    const s = net.connect(ep.port, "127.0.0.1", () => {
      s.write(JSON.stringify({ token: ep.token, ...cmd }) + "\n");
    });
    let buf = "";
    s.setTimeout(ms, () => {
      s.destroy();
      reject(new Error("the app did not answer"));
    });
    s.on("data", (d) => {
      buf += d.toString("utf8");
      if (!buf.includes("\n")) return;
      s.end();
      resolve(buf.slice(0, buf.indexOf("\n")));
    });
    s.on("error", reject);
  });
}

// The app's downloads. The automation API answers a question only while it is on: this check
// turns it on itself (it is a dev tool's own app). A list that still isn't there is said as it
// came, not as "cannot read properties of undefined".
let apiOn = false;
async function downloads() {
  let answer = JSON.parse(await ask({ query: "list" }));
  if (answer.error && !apiOn) {
    const on = JSON.parse(await ask({ api: true }));
    if (on.api !== true) throw new Error(`the automation API did not turn on: ${JSON.stringify(on)}`);
    apiOn = true;
    answer = JSON.parse(await ask({ query: "list" }));
  }
  if (!Array.isArray(answer.downloads)) {
    throw new Error(`no list from the app: ${JSON.stringify(answer)}`);
  }
  return answer.downloads;
}

async function main() {
  // What the app has now, to tell the new download apart.
  const before = (await downloads()).map((d) => d.id);

  const profile = fs.mkdtempSync(path.join(os.tmpdir(), "shdm2-menu-"));
  const proc = spawn(
    chrome,
    [
      "--headless",
      "--remote-debugging-pipe",
      "--enable-unsafe-extension-debugging",
      `--user-data-dir=${profile}`,
      "--no-first-run",
      "--no-default-browser-check",
      "--window-size=1280,860",
      "about:blank",
    ],
    { env: process.env, stdio: ["ignore", "ignore", "ignore", "pipe", "pipe"], windowsHide: true },
  );
  const cdp = new Pipe(proc);
  try {
    await cdp.send("Browser.getVersion");
    const { id: extId } = await cdp.send("Extensions.loadUnpacked", {
      path: path.join(root, "target", "extension", "chromium"),
    });
    console.log(`extension ${extId}`);
    // Its service worker reaching the host is what makes the button appear at all.
    for (let i = 0; i < 60; i++) {
      const { targetInfos } = await cdp.send("Target.getTargets");
      if (targetInfos.some((t) => t.url.startsWith(`chrome-extension://${extId}/`))) break;
      await sleep(250);
    }
    const page = (await cdp.send("Target.getTargets")).targetInfos.find((t) => t.type === "page");
    const { sessionId } = await cdp.send("Target.attachToTarget", { targetId: page.targetId, flatten: true });
    const send = (method, params = {}) => cdp.send(method, params, sessionId);
    await send("Page.enable");
    await send("DOM.enable");
    await send("Runtime.enable");
    await send("Page.navigate", { url });
    await sleep(1500);
    const evalJs = async (expression) => {
      const r = await send("Runtime.evaluate", { expression, awaitPromise: true, returnByValue: true });
      if (r.exceptionDetails) throw new Error(r.exceptionDetails.text);
      return r.result.value;
    };
    // The page's video, playing or not (its poster leaves a box all the same).
    let video = null;
    for (let i = 0; i < 120 && !video; i++) {
      video = await evalJs(`(() => {
        const v = [...document.querySelectorAll("video")].find((v) => v.getBoundingClientRect().width > 200);
        if (!v) return null;
        const r = v.getBoundingClientRect();
        return { x: r.left + r.width / 2, y: r.top + r.height / 2, w: r.width, h: r.height, src: v.currentSrc };
      })()`);
      if (!video) await sleep(500);
    }
    if (!video) throw new Error("no video on the page");
    console.log(`video ${Math.round(video.w)}x${Math.round(video.h)}`);

    // The button shows on the pointer over the video.
    await send("Input.dispatchMouseEvent", { type: "mouseMoved", x: video.x, y: video.y });
    let host = null;
    for (let i = 0; i < 40 && !host; i++) {
      host = await evalJs(`(() => {
        const el = document.querySelector("mdm-video-button");
        if (!el) return null;
        const r = el.getBoundingClientRect();
        return r.width > 10 && getComputedStyle(el).display !== "none" ? { x: r.left, y: r.top, w: r.width, h: r.height } : null;
      })()`);
      if (!host) await sleep(250);
    }
    if (!host) throw new Error("the download button did not show (host, extension or Options)");
    console.log(`button at ${Math.round(host.x)},${Math.round(host.y)} ${Math.round(host.w)}x${Math.round(host.h)}`);

    // The menu's rows and notes, out of the closed shadow root (pierced), by node.
    const nodes = async () => {
      const { root: doc } = await send("DOM.getDocument", { depth: -1, pierce: true });
      const found = { qualities: null, qualitiesHtml: "", rows: [], more: null };
      const walk = (n) => {
        const attrs = (n.attributes || []).reduce((a, v, i, all) => (i % 2 ? a : { ...a, [v]: all[i + 1] }), {});
        const classes = (attrs.class || "").split(" ");
        if (classes.includes("qualities")) found.qualities = n;
        if (classes.includes("quality")) found.rows.push({ node: n, label: attrs["data-selector"] });
        if (classes.includes("more")) found.more = found.more || n;
        for (const c of [...(n.children || []), ...(n.shadowRoots || [])]) walk(c);
      };
      walk(doc);
      if (found.qualities) {
        found.qualitiesHtml = (await send("DOM.getOuterHTML", { nodeId: found.qualities.nodeId })).outerHTML;
      }
      return found;
    };
    const text = (html) =>
      html
        .replace(/<[^>]*>/g, "\n")
        .split("\n")
        .map((s) => s.trim())
        .filter(Boolean);

    // The arrow at the pill's end opens the menu.
    const arrow = (await nodes()).more;
    if (!arrow) throw new Error("the button's menu arrow was not found");
    const aq = (await send("DOM.getContentQuads", { nodeId: arrow.nodeId })).quads[0];
    const ax = Math.round((aq[0] + aq[2] + aq[4] + aq[6]) / 4);
    const ay = Math.round((aq[1] + aq[3] + aq[5] + aq[7]) / 4);
    for (const type of ["mouseMoved", "mousePressed", "mouseReleased"]) {
      await send("Input.dispatchMouseEvent", {
        type,
        x: ax,
        y: ay,
        button: "left",
        clickCount: 1,
      });
    }

    // The rows come from the app: yt-dlp looks the page up, which takes seconds.
    let state = null;
    for (let i = 0; i < 90; i++) {
      state = await nodes();
      const words = text(state.qualitiesHtml);
      if (state.rows.length || words.some((w) => /No qualities|isn't|not installed|did not/i.test(w))) break;
      if (i === 0) console.log(`menu: ${words.join(" ") || "(no rows yet)"}`);
      await sleep(1000);
    }
    const words = text(state.qualitiesHtml);
    console.log(`menu after the look-up: ${words.length} line(s)`);
    for (const w of words) console.log(`  ${w}`);
    fs.mkdirSync(path.dirname(out), { recursive: true });
    const shot = await send("Page.captureScreenshot", { format: "png" });
    fs.writeFileSync(out, Buffer.from(shot.data, "base64"));
    console.log(`screenshot: ${out}`);
    if (!state.rows.length) throw new Error("no qualities were offered");

    // The first row: that quality, added at once.
    const first = state.rows[0].node;
    const quads = (await send("DOM.getContentQuads", { nodeId: first.nodeId })).quads;
    const q = quads[0];
    const cx = Math.round((q[0] + q[2] + q[4] + q[6]) / 4);
    const cy = Math.round((q[1] + q[3] + q[5] + q[7]) / 4);
    console.log(`clicking the first row at ${cx},${cy}`);
    await send("Input.dispatchMouseEvent", { type: "mouseMoved", x: cx, y: cy });
    await send("Input.dispatchMouseEvent", { type: "mousePressed", x: cx, y: cy, button: "left", clickCount: 1 });
    await send("Input.dispatchMouseEvent", { type: "mouseReleased", x: cx, y: cy, button: "left", clickCount: 1 });

    // The app's list, until the new download shows up (it starts on its own).
    let added = null;
    for (let i = 0; i < 60 && !added; i++) {
      await sleep(1000);
      const now = await downloads();
      added = now.find((d) => !before.includes(d.id));
    }
    if (!added) throw new Error("the app added nothing");
    console.log(
      `added: ${added.file} — ${added.status}${added.size ? ` ${Math.round(added.size / 1048576)} MB` : ""}, ${added.url}`,
    );
  } finally {
    proc.kill();
    await sleep(300);
    try {
      fs.rmSync(profile, { recursive: true, force: true });
    } catch {}
  }
}

main().catch((e) => {
  console.error(`menu-check: ${e.message}`);
  process.exit(1);
});
