# SH Download Manager 2 — rebrand notes

This tree is a fork of **Mister Download Manager** (MDM), © 2026 Ahmed Nefzaoui,
**GPL-3.0-or-later**, <https://github.com/anefzaoui/misterdownloadmanager>, taken at tag
`v0.5.2` (commit `605a0c7`).

The fork keeps every MDM feature and its interface. Only the identity strings change.

## Licence

GPL-3.0-or-later, unchanged (see `LICENSE`). A modified version that is distributed must:

- stay under GPL-3.0-or-later, with the licence text shipped (`LICENSE`, `LICENSE.txt` in the
  installer/zip);
- keep the original author's copyright notices and `ATTRIBUTION.md` (third-party icons, flags,
  geo data, fonts);
- make the modified source available to whoever receives the binaries;
- mark the files it changed (this file, `REBASED.md` and the git history are that record).

The name "Mister Download Manager" and its icon belong to the original project; this fork is
independent and not endorsed by it.

## Identity map

| MDM | SH Download Manager 2 |
|---|---|
| Mister Download Manager (display) | SH Download Manager 2 |
| MDM (abbreviation) | SHDM2 |
| `misterdownloadmanager.exe` | `shdownloadmanager2.exe` |
| `misterdownloadmanager-cli.exe` | `shdownloadmanager2-cli.exe` |
| `misterdownloadmanager-nmhost.exe` | `shdownloadmanager2-nmhost.exe` |
| `misterdownloadmanager-mcp.exe` | `shdownloadmanager2-mcp.exe` |
| `%APPDATA%\misterdownloadmanager` | `%APPDATA%\shdownloadmanager2` (Windows paths ignore case) |
| `Software\MisterDownloadManager` (registry) | `Software\SHDownloadManager2` |
| `MisterDownloadManager.Torrent` (ProgID) | `SHDownloadManager2.Torrent` |
| `MisterDownloadManager.Running` (mutex) | `SHDownloadManager2.Running` |
| `com.misterdownloadmanager.host` | `com.shdownloadmanager2.host` |
| `integration@misterdownloadmanager.com` (Firefox id) | `integration@shdownloadmanager2.local` |
| `MisterDownloadManager-<v>-setup.exe` | `SHDownloadManager2-<v>-setup.exe` |
| Windows Credential Manager service | `SH Download Manager 2` |

Internal crate names (`mdm-engine`, `mdm-ipc`, …), environment variables (`MDM_DATA_DIR`,
`MDM_OFFSCREEN`, …) and the `mdm.ico` asset filename stay as they are: they are not user
visible and renaming them adds risk without changing anything the user sees.

## Manual steps after `tools\rebrand-shdm2.ps1`

1. `crates/app/src/help.rs`: `REPO`, `LATEST` and `SPONSORS` point at MDM's GitHub. Point them
   at this fork's repository, or leave `LATEST` pointing nowhere (the update check then simply
   finds nothing). **Done:** all three point at `idontknowanythingelseforsure-bit/SH-Download-Manager-2`.
2. `crates/crash/src/github.rs`: `REPO` — crash reports must not be filed on the upstream
   project's issue tracker. **Done.**
3. `crates/app/src/settings.rs`: default `update_check` to `false` so a fresh install does not
   look for MDM releases. **Done.**
4. `Cargo.toml`: workspace `version = "1.0.0"`, and add the fork's authors line. **Done** (version;
   `authors` stays the original copyright holder).
5. `tools/installer/mdm.iss`: new `AppId` GUID (never reuse MDM's), publisher, URLs. **Done**
   (`{9C4E1A76-5B2D-4F38-9E71-2A8D6C0F3B54}`).
6. `crates/app/build.rs`: exe version info (`CompanyName`, `LegalCopyright`) keeps the original
   copyright and names the fork. **Done.**
7. Icons: `art/shdm2.png` (drawn by `tools/icon/draw_icon.py`) is the artwork; `tools/icon/build_icon.py`
   writes `crates/app/assets/icons/app/shdm2-*.png`, `shdm2.ico` and the extension's icons. The
   original `mdm-*.png`, `mdm.ico` and `art/Mister Download Manager.png` are gone.
8. Rebuild: `tools\installer\build.ps1` (needs Inno Setup 6) or just
   `cargo build --release -p mdm-app -p mdm-nmhost -p mdm-cli -p mdm-mcp`.

## Still MDM's on purpose

- `help::SITE` and the help pages (`https://misterdownloadmanager.com/...`): they document this
  exact interface, and they are the upstream project's site.
- Internal crate names, `MDM_*` environment variables and the `mdm` window classes.
- `website/`, `docs/`, `README.md` (except the fork notice) and `.github/`: upstream documentation.

## YouTube qualities

MDM's video window already lists every quality (4K…144p), audio-only choices and the FLAC/MP3
conversions that need ffmpeg, so the SH Download Manager quality picker is covered. Nothing had
to be ported.
