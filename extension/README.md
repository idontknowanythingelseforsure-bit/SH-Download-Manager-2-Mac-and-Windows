# SH Download Manager 2 — browser extension

This is the fork's own copy of the extension: its own name, its own icons, its own ID
(`ihnlljappgaieccemehoanidljoamjhp`, see below) and its own native messaging host
(`com.shdownloadmanager2.host`). It can be installed next to Mister Download Manager's
extension without either one interfering with the other.

There is no store listing for it, so it is loaded by hand, from this folder.

## What it needs

The extension talks to the app through a **native messaging host**, which the app's installer
registers. Either install the app (keeping **Set up browser integration** ticked) or register
the host by hand from the folder the app was installed in:

    "%LOCALAPPDATA%\Programs\SH Download Manager 2\shdownloadmanager2-nmhost.exe" --register

A portable copy works too, as long as the host exe sits beside `shdownloadmanager2.exe`:

    .\shdownloadmanager2-nmhost.exe --register

`--unregister` removes what `--register` wrote (`--all-users` for the machine-wide entries an
installer for everyone writes).

## Building the folders to load

    powershell -ExecutionPolicy Bypass -File tools\extension\pack.ps1

It writes `target\extension\chromium` (Chrome, Edge, Brave, Opera, Vivaldi),
`target\extension\firefox` (Firefox), `target\extension\safari`, and the zips beside them.

## Chrome, Edge, Brave, Opera, Vivaldi

1. Open the extensions page: `chrome://extensions`, `edge://extensions` or `brave://extensions`.
2. Turn on **Developer mode**.
3. Click **Load unpacked** and choose `target\extension\chromium` (or `extension\chromium` in an
   installed copy of the app).

**SH Download Manager 2** appears in the list; leave it on, and pin its button to the toolbar to
see at a glance whether the browser reaches the app.

The `key` in `manifest.json` gives the unpacked copy the fixed ID
`ihnlljappgaieccemehoanidljoamjhp`; `crates/ipc/src/extension.rs` (`UNPACKED_ID`) and the host
manifest the app writes name that same ID. If the two ever disagree the app refuses the
extension (`forbidden`) — change the key and `UNPACKED_ID` together.

## Firefox

1. Open `about:debugging#/runtime/this-firefox`.
2. Click **Load Temporary Add-on...** and choose `manifest.json` inside
   `target\extension\firefox`.

Firefox forgets a temporary add-on when it quits; its ID is `shdownloadmanager2@localhost`.
To keep it, it has to be signed by addons.mozilla.org (an `.xpi` upload) like any other add-on.

## Checking it works

With the app running, open a YouTube watch page. A small **Download video** pill shows over the
player:

- Clicking it opens the app's **Download video from a page** window, as MDM's does.
- The arrow beside it opens the menu, which now lists the video's qualities, looked up by the
  app with yt-dlp: each resolution with its size (`1080p HD (video + audio)`), then the sound
  alone (`MP3 (320 kbps)`, `M4A (original)`). Picking one adds that quality straight to the
  app — no window, it starts downloading at once.

A menu that says it is looking up the qualities and then reports none is a host problem, not an
extension one: check that `shdownloadmanager2-nmhost.exe --register` was run, and that the app
is the copy that host belongs to.
