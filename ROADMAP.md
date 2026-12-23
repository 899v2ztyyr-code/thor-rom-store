# Thor ROM Store — Roadmap & Project Notes

> Living document. Update at the end of every work session. This file is the
> project's memory: if an AI assistant's context gets compacted, THIS is what
> it should read first to recover state.

## What this is

An eShop-style ROM storefront Android app for the **AYN Thor** (and other
Android emulation handhelds): browse systems, tap **Get**, and the app
downloads the game, extracts it, and installs it into the correct ES-DE
folder on the microSD so the frontend (Cocoon) and emulators pick it up.

- Repo: https://github.com/899v2ztyyr-code/thor-rom-store
- Package: `com.romshop.thorstore` · Kotlin + Jetpack Compose · sideload only
- Owner: Sean (GitHub `899v2ztyyr-code`)

## Status — verified on device 2026-12-23 (v0.1.x)

### Done ✅
- [x] Toolchain bootstrap: JDK 17 at `D:\jdk17`, Android SDK 34 at `D:\android-sdk`, Gradle 8.9 wrapper in repo
- [x] App skeleton: Compose dark-theme UI, builds clean debug APK
- [x] System grid using exact ES-DE folder names (from retrogamecorps/ES-DE-Directories): `nds`, `n3ds`, `switch`, `gb`, `gbc`, `gba`, `nes`, `snes`, `n64`, `psx`, `psp`, `gc`, …
- [x] Starter catalog: 12 real DS games (Internet Archive item `ds-1g1r-mattb258_20260409`, per-game `.7z`, direct HTTPS)
- [x] microSD auto-detection: scans `/storage` for a `ROMS` root (verified: `/storage/6AA9-A858/ROMS`)
- [x] Android 13 "All files access" permission flow
- [x] Download pipeline: OkHttp + live progress → 7z/zip extract → extension-whitelist install → `ROMS/<system>/` → staging cleanup (`ROMS/.downloads`)
- [x] Malware hardening: archives containing only exe/dll/bat/scr/etc. are rejected with a clear error (Vimm's-hacked-mirror scenario)
- [x] Per-system default-emulator picker: scans installed apps (`<queries>` in manifest), scrollable dialog, remembers choice, "Other app…" chooser fallback
- [x] On-device verified: browse → download → extract → install into `ROMS/nds/` → melonDS sees the game
- [x] GitHub repo created + push working (fine-grained PAT, Contents: Read+Write)

### Phase 1 complete ✅ (2026-12-23, verified on device)
- [x] Catalog generator `scripts/make_catalog.py`: pulls Internet Archive 1G1R sets (No-Intro naming parsed: title/region/size; junk filtered; 1G1R region ordering) → catalog v2 with **14 systems / 16,499 games** (DS 3708, 3DS 923, GBA 1543, SNES 1724, NES 1389, N64 389, GB 1047, GBC 929, Genesis 950, MS 335, GG 365, NGPC 73, PSP 1634, PSX 1491)
- [x] In-app daily catalog refresh from this repo (raw.githubusercontent) + local cache; bundled snapshot is fallback
- [x] Search box on every system page (verified on device: "sonic" → 5 matches)
- [x] System cards show real game counts + total sizes; Switch/GC shown as "coming soon" cards
- [x] Emulator picker hardening: known packages (melonDS, Lime3DS, Eden, Peanut, PPSSPP…) always offered by package name
- [x] Fixed: KB-size display bug; missing ROM extensions in install whitelist (sms/md/smd/gen/gg/ngc/ngp/pce/sgx/sgb)
- [x] On-device verified: grid, search, download+extract+install ("20 em 1" → `ROMS/mastersystem/20 em 1 (Brazil).sms`), Play → emulator picker
- Build note: with `MSYS_NO_PATHCONV=1` set, gradlew.bat needs `JAVA_HOME='D:\jdk17'` (Windows-style), the `/d/jdk17` form stops being translated
- NOTE: PSP/PSX entries are large (CHD 0.4–1.5 GB/game); 3DS is `.3ds` images (Peanut wants `.cia` → hShop next)

### Next 🔜
- [ ] 3DS via **hShop** (erista): CIA catalog + CDN downloads — the true "eShop" feel
- [ ] Torrent transport: libtorrent4j with selective file download; first source: IA item `nds-3-ds-1-g-1-r-roms` (hosts "NDS_3DS 1G1R ROMs.torrent"); later Switch dumps
- [ ] Switch section + **Peanut Native handoff** (`dev.nxnative.android.peanuts`): place dump in Peanut's game folder; owner has prod.keys/title.keys + firmware 22.5.0
- [ ] DAT verification (No-Intro/Redump CRC32/SHA1) as the real anti-tamper safety net
- [ ] Per-emulator direct launch: melonDS has NO `ACTION_VIEW` filter (opens its ROM list; ROM appears in library = 1 extra tap). RetroArch & others accept content URIs — map per emulator
- [ ] Dual-screen UI for the Thor (see notes below)
- [ ] Gamepad-first navigation (Thor has a full gamepad; D-pad + AB should drive the whole app)
- [ ] CHD conversion, multi-disc `.m3u` playlists, duplicate/repair tools

## Device & environment notes

- **Device**: AYN Thor (`kalama`), Android 13, Thor Pro. Displays: `display 0` = 1920×1080 top screen, `display 4` = 1240×1080 bottom screen.
- **SD card**: `/storage/6AA9-A858` (volume label "Main"), ROMS root `/storage/6AA9-A858/ROMS` (ES-DE layout from Retro Game Corps zip).
- **Frontend**: Cocoon (`rip.moth.cocoonshell`); iiSU also installed. Cocoon is folder-agnostic → correct folder placement IS the integration.
- **Emulator packages on device**:
  - `me.magnum.melonds` (DS) · `io.github.lime3ds.android` + AzaharPlus (3DS) · `dev.eden.eden_emulator` (Switch) · `dev.nxnative.android.peanuts` (Peanut Native)
  - `org.ppsspp.ppsspp` (PSP) · `com.github.stenzek.duckstation` (PS1) · `com.retroarch.aarch64` · `org.dolphinemu.dolphinemu` (GC/Wii) · `xyz.aethersx2.android` (PS2) · `info.cemu.cemu` (Wii U)
- **Build**: `JAVA_HOME=D:\jdk17` then `./gradlew.bat assembleDebug`. APK at `app/build/outputs/apk/debug/app-debug.apk`.
- **adb**: `D:\android-sdk\platform-tools\adb.exe`. Device serial `6db4b5f1`.
  - Install: `adb install -r app/build/outputs/apk/debug/app-debug.apk`
  - Screenshot: `adb exec-out screencap -p > s.png` (then view it)
  - Permission without UI: `adb shell appops set com.romshop.thorstore MANAGE_EXTERNAL_STORAGE allow`
  - **Git Bash quirk**: prefix `/storage/...` adb paths with `MSYS_NO_PATHCONV=1` or the path gets mangled.
  - Screen coords in screenshots are scaled 1024×576 vs real 1920×1080 → multiply by 1.875 for `input tap`.

## Source & trust notes

- **Myrient shut down 31 Mar 2026** — anything referencing it is dead. Do not use.
- **Primary sources**: Internet Archive (stable, no account; DS 1G1R: `ds-1g1r-mattb258_20260409`), hShop for 3DS, torrents for full sets/Switch.
- **Vimm's Lair**: community source, use with care (2026 hack incident: mirrors shipped EXE payloads). Mitigations: extension whitelist + planned DAT verification. Never a default source.
- **Box art**: libretro-thumbnails GitHub repo (no API key), matched by No-Intro filename.

## Decisions (why things are the way they are)

- Build from scratch (Kotlin + Compose) instead of forking romgi/Dogmatix: owner-specific integrations (Cocoon + ES-DE folders + Peanut) and full ownership.
- Standalone on-device only (no server/NAS). Catalog updates ship as a file in this repo.
- Sideload APK only (no Play Store policy friction).
- Per-system default emulator with picker (Android package-visibility `<queries>` required or the app sees zero other apps).
- Keep this ROADMAP.md updated every session — it is the context-compaction insurance policy.

## Dual-screen plan (for the Thor)

Goal: browse on the 6" top screen, details/download-queue/companion on the 3.92" bottom screen.
Approach: Thor exposes two displays (0 and 4). Options: launch a second Activity on display 4 via `ActivityOptions.setLaunchDisplayId`, or use Compose `Presentation`/multi-window. Cocoon and Console Launcher already do dual-screen; `Devisione/ayn-thor-swap` moves tasks between displays over ADB. Planned after core store works (see Next list).
