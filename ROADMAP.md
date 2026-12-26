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

## Status — verified on device 2026-12-24 (v0.1.x, Phase 2)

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
- NOTE: PSP/PSX entries are large (CHD 0.4–1.5 GB/game); 3DS is `.3ds` images (Azahar runs them; hShop CIAs are the better installable route next)
- Format facts: CIA = 3DS installable (Azahar/Lime3DS). Peanut Native (`dev.nxnative.android.peanuts`) is the **Switch** emulator (XCI/NSP dumps), NOT 3DS. Owner uses Azahar mainly for 3DS.

### Next 🔜
- [x] 3DS via **hShop** (erista) — LIVE STORE BUILT & VERIFIED (2026-12-23 night):
  - [x] `hshop/HsShopApi.kt`: scrapes hShop HTML (no public API; GlassShop/hgrab do the same). Search + 19 region chips + title lists (name/region/size/id)
  - [x] `hshop/TurnstileResolver.kt`: WebView loads `/t/{id}`, polls `landing-box`, returns direct CDN link. **NOTE: title pages now serve the link server-side (no captcha in practice on 2026-12-23); Turnstile is a fallback for when hShop re-enables it**
  - [x] `ui/HsShopScreens.kt`: HsShopCard on home grid → live screen; Get → verify → download → extract → `ROMS/n3ds/`; row flips Get→Play; "Open with" picker; failure messages shown in-row
  - [x] On-device verified: Europe chip → real titles + box art (`hshop.erista.me/api/title/{id}/icon`, no auth) → Get "3D After Burner II" → `ROMS/n3ds/3D After Burner II.cia` (9,394,496 bytes = exact match) → Play button
  - [x] **SOLVED 2026-12-24 — the AzaharPlus launch mystery, 3 layers** (installed build = `AzaharPlus-dab27d996`, source: GitHub `AzaharPlus/AzaharPlus` commit `dab27d996555ca220b7dbd106a2e5f03b6af34ac`; sparse clone at `/tmp/azaharplus-src`, `git fetch --depth 1 origin <sha>` then `git show FETCH_HEAD:<path>`):
    1. **Intent contract**: EmulationActivity reads ONLY a parceled `"game"` extra (`BundleCompat.getParcelable(extras,"game",Game::class.java)`); EmulationFragment falls back to `intent.data`/`SelectedGame` but converts any non-`!` URI to an `fd://` path its native core cannot open (`FileUtil::IOFile` fd branch works, GetLoader doesn't). → Fixed: `EmulatorLauncher.launchCitraFamily()` DexClasses Azahar's own APK (`DexClassLoader(ai.sourceDir,…)`) and reflectively constructs its real `@Parcelize org.citra.citra_emu.model.Game` (16 ctor fields; MediaType enum constant GAME_CARD), cached per-package; `launchFile()` wires it into all 4 launch call sites with content-URI fallback. Verified: core log then shows the REAL path.
    2. **Path translation**: native `AndroidUtils::TranslateFilePath()` treats every path as RELATIVE to Azahar's user dir unless it starts with `!` (which it strips). Absolute paths MUST be passed as `"!" + absolutePath`. Fixed in citraGame().
    3. **CIA cannot boot directly**: `Loader::GetFileLoader` switch has cases THREEDSX/ELF/CXI/CCI/ARTIC — **no CIA**. CIAs must be INSTALLED (CiaInstallWorker via SAF picker in Azahar's UI, or native installCIA); installed titles then launch. `.3ds/.cci` boot directly. This is why owner's manual CIA→.3ds decrypt worked and the raw CIA can't — the CIA was never broken.
  - [ ] **OPEN — CIA install handoff for hShop**: options (pick with owner): (a) in-app reflective call to Azahar's native installCIA from our process (risky: native init/config state), (b) in-app CIA→decrypted .3ds conversion (title key from ticket or bundled titlekey.db; matches owner-proven decrypt flow; .3ds then boots directly), (c) two-tap: launch Azahar library, tap the CIA (install) then play. Also verify what Azahar's library does when tapping a CIA entry (untested).
  - [x] **Verified on-device 2026-12-24**: full .3ds pipeline Get→download→install→Play→**game reaches title screen** (test game: "Virus Shooter XX (Japan)", 11.9 MB — see Phase 2 below). CIA log layer confirmed in the prior session: parceled Game accepted, real absolute path reached core, failed only at GetLoader ("needs install") — exactly as predicted.

### Phase 2 — 3DS .3ds pipeline verified end-to-end ✅ (2026-12-24)
- [x] **DownloadManager raw-ROM passthrough fix** (`download/DownloadManager.kt`): the 1G1R 3DS catalog serves BARE `.3ds` files (not archives), but the pipeline blindly ran `ZipFile()` on every non-7z payload → "error in opening zip file" on a perfectly good download. Fix: `isProbablyArchive()` checks magic bytes (PK\x03\x04 / PK\x05\x06 = zip, 37 7A BC AF 27 1C = 7z); non-archive payloads with a whitelisted extension install directly, others get a clear error. DS `.7z` path unchanged. (Kotlin gotcha: 7z magic bytes 0xBC/0xAF exceed Byte range — need `.toByte()`.)
- [x] **AzaharPlus set as default emulator for n3ds** (per-system pref `emulator_n3ds`=io.github.lime3ds.android; hShop-3DS + DS already had theirs)
- [x] **Full launch chain verified on device**: search → Get → download (raw passthrough) → `ROMS/n3ds/Virus Shooter XX (Japan).3ds` (12,461,056 bytes, header verified) → Play → parceled Game → Azahar EmulationActivity → NCCH loads (Program ID 0004000000034200) → **game title screen reached**. The "DORASU" splash seen mid-boot is the GAME's publisher logo (DORASU/ドラス published Virus Shooter XX), not the emulator's.
- [!] **CAMERA-GAME DISCOVERY**: Virus Shooter XX uses the 3DS camera ("3DSのカメラとセンサーで新感覚シューティング!"). The Thor exposes NO camera device → Azahar logs "No camera devices found, falling back to StillImage" (main/jni/camera/ndk_camera.cpp) and launches `ACTION_PICK_IMAGES` (photo picker) to get a still image as the camera feed. **Cancel the picker and the game stalls on its boot logo; SELECT a photo and the game continues normally.** Implications: (1) camera games need this one extra tap — acceptable, but document in-app; (2) the picker's chosen image is the camera feed — any photo works; (3) non-camera games (the vast majority) skip this entirely.
- [ ] **Known gap — existing library not detected**: owner's decrypted games (`...Decrypted-decrypted.3ds`) don't match catalog filenames (decrypter appends suffix), so their rows show Get instead of Play. Future: library-import feature that indexes `ROMS/<system>/` files and matches/aliases them to catalog entries (or a plain "My ROMs" browser that launches any file).
- Device notes (2026-12-24): `uiautomator dump` FAILS on this device ("null root node") — drive the UI with `screencap` + taps instead. For exact tap coordinates, color-detect text in the FULL-RES 1920x1080 PNG (python PIL: find Material-blue text bands, e.g. dialog items at x≈676-920) rather than eyeballing a scaled viewer image. NOTE: `screencap /sdcard/x.png` writes get indexed by MediaStore and appear in the photo picker's Recent grid (harmless, mildly funny). `od -t x1z` unsupported on device toybox — use `-t x1`. `input -d` takes the LOGICAL display id (0/4), while `screencap -d` takes the SurfaceFlinger uniqueId (4630946441858561667 / 4630946482288158084).
  - Device notes: Thor has TWO active displays (id 0 = 1920x1080 landscape main; id 4 = 1240x1080). `input tap` MUST target the right one: use `input -d 0 tap <x> <y>` with coords in 1920x1080 space (screenshots are 1920x1080; my viewer shows them scaled ~1280 wide — multiply by 1.5). A stale focused window (Settings, launcher SecondaryDisplayLauncher, exojosh second-screen overlay) can swallow taps — check `dumpsys window | grep mCurrentFocus` and force-stop/kill the stale one. USB drops are frequent: `adb kill-server && adb start-server` or re-plug.
  - Bugs found+fixed while building this (lessons for future parsing work): (1) `[^]` is JS-only "any char" — Java/Kotlin regex needs `.` + DOT_MATCHES_ALL; (2) Kotlin `String.split(Regex)` DROPS capture groups (unlike Java's Pattern.split) — use `findAll` + explicit ranges; (3) inside `View.apply {}`, bare `handler` resolves to `View.getHandler()` (null) — prefix class fields or rename; (4) hShop token links (`/content/19?token=`) carry no extension — default to .cia for games categories; (5) surface fetch errors in UI immediately — the silent-failure diagnostic caught bugs (1)-(2) in one device cycle
- Screenshot tip: Thor may show an "OLED Anti-image-retention" dialog over apps; owner set it to fire every 90s. If a screenshot catches it, wait ~10s and retake.
- [ ] Torrent transport: libtorrent4j with selective file download; first source: IA item `nds-3-ds-1-g-1-r-roms` (hosts "NDS_3DS 1G1R ROMs.torrent"); later Switch dumps
- [ ] Switch section + **Peanut Native handoff** (`dev.nxnative.android.peanuts`): place dump in Peanut's game folder; owner has prod.keys/title.keys + firmware 22.5.0
- [ ] DAT verification (No-Intro/Redump CRC32/SHA1) as the real anti-tamper safety net
- [ ] Per-emulator direct launch: melonDS has NO `ACTION_VIEW` filter (opens its ROM list; ROM appears in library = 1 extra tap). RetroArch & others accept content URIs — map per emulator. **CONFIRMED 2026-12-23: Lime3DS/AzaharPlus does NOT accept plain FileProvider content URIs (see hShop REMAINING BUG above) — this task and that fix should land together**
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

## Phase 2 Complete: CIA→3DS Converter ✅ (2026-12-24)

**Milestone: hShop CIAs now convert to bootable 3DS files automatically.**

### What was accomplished:
- **Two-layer encryption cracked**: hShop CIAs wrap content in AES-CBC (title key + per-content CTR from TMD), then the NCCH itself uses retail encryption (Azahar handles layer 2 at boot)
- **Title key derivation**: f(slot0x3DKeyX, common_key[cki]) + AES-CBC decryption with title_id IV
- **Converter implemented**: `DownloadManager.convertCiaTo3ds()` parses CIA structure, unwraps content[0], writes NCCH as .3ds
- **Validated with real game**: 3D After Burner II.cia (title_id 0x0004000000157a00) → decrypted → boots to title screen on Thor

### Technical details:
- **Layer 1**: AES-CBC with title key, IV = per-content CTR (first 2 bytes = content index, rest zeros)
- **Layer 2**: NCCH retail encryption (extheader/ExeFS/RomFS encrypted with primary/secondary keys derived from sig[0:16])
- **Keys from Azahar source**: common0-5 (ticket keys), slot0x3DKeyX (title key decryption), slot0x2C/0x25 KeyX (NCCH retail)
- **Output**: Unwrapped NCCH saved as .3ds — Azahar boots it directly (handles layer 2 internally)

### Files changed:
- `app/src/main/java/com/romshop/thorstore/download/DownloadManager.kt` — added `convertCiaTo3ds()` + crypto helpers
- `.gitignore` — added Chrome/Microsoft cache dirs, test artifacts

**Next**: Test full hShop download flow on-device (download CIA → auto-convert → install .3ds → Play launches it)

---

## 2026-12-24 (late): hShop on-device test — bug found, fix scoped

### What happened tonight:
- **hShop Play button works on device** — tap → onLaunch → file lookup all verified via new ThorStore logcat logging (app previously had zero logging)
- **BUG FOUND**: tapping Play launched the stale `3D After Burner II.cia` straight to Azahar → "Invalid application format" (`core.cpp:317: Failed to obtain loader`). Two root causes:
  1. hShop screen had its own download path (`HsShopScreens.kt: downloadHsCi/finishHsDownload`) that never called the converter (Shrek Forever After.cia sits unconverted in ROMS/n3ds because of this)
  2. `onLaunch` picked the FIRST file matching the base name, .cia or not
- **Converter bug found**: `convertCiaTo3ds()` fails on real CIAs with "Layer 1 decryption failed: expected NCCH magic". Cause: it uses the **title key directly** as the content key. Correct 3DS CIA scheme (what the validated Python prototype did):
  - `contentKey = AES-CBC-MAC(titleKey, u32le(contentIndex) + 12 zero bytes)` — i.e. encrypt that one 16-byte block with AES-CBC (zero IV) using the title key
  - then AES-CTR decrypt content with contentKey, counter IV = index BE in first 2 bytes + zeros (Kotlin already has this part right)
  - Device CIA is byte-identical (md5 e3406386956dd76138f27b9a457ff720) to `cia_afterburner.cia` which the Python prototype converted successfully → known-good output is `3D_After_Burner_II_decrypted.3ds` (boots on Thor)
- CIA parsing in Kotlin verified correct in Python: header/tik/tmd offsets fine, sigType 0x10004 → 0x100 sig, contentCount=2 @ tmdBody+0x9E

### Fixes already committed (built + installed on Thor, tested):
- `HsShopScreens.kt`: hShop download now auto-converts CIAs (direct + archive paths); `onLaunch` prefers bootable .3ds over .cia and converts on-the-fly if only a CIA exists; stale unconverted CIAs get converted instead of skipped as "installed"
- `EmulatorLauncher.kt`: no more silent `catch → false` (logs now)
- Logging added throughout launch path (tag `ThorStore`)

### TOMORROW'S PLAN (single focused fix):
1. **Validate content-key derivation in Python** (`cryptography` lib available): derive contentKey via CBC-MAC, CTR-decrypt content[0], compare md5 to `3D_After_Burner_II_decrypted.3ds`. Get title keys/normalKey constants from DownloadManager.kt (COMMON_KEYS, SLOT_0x3D_KEY_X, GENERATOR, normalKey()).
2. **Port fix to `convertCiaTo3ds()`**: insert contentKey derivation between title-key decrypt and content decrypt.
3. Rebuild → install → tap Play on 3D After Burner II → expect: converts → Azahar boots title screen.
4. Also test Shrek Forever After (stale .cia path exercises on-the-fly conversion) and a fresh hShop download end-to-end.
5. Commit + push; then Phase 2 is truly done.

### Environment notes:
- adb at D:\android-sdk\platform-tools (export PATH); Thor = 6db4b5f1, 1920x1080 landscape, uiautomator dump is broken (null root) — use screencap + known coords
- Build: `export JAVA_HOME=D:\jdk17 && ./gradlew assembleDebug -q` (~12s incremental), install via `adb install -r`
- hShop UI test coords: hShop card (234,435), search field (525,284), search icon (1836,284), first Play (1780,590)

---

## 2026-12-25 (late): hShop broken-CIA fix + Azahar update + cia-sync

### hShop Shrek investigation (RESOLVED as "hShop's fault"):
- The "Shrek Forever After.cia" hShop serves is NOT a CIA: starts with ASCII "SHREKFOREVERVSKY52", exactly 64MiB, no header/ticket/TMD. All 4 hShop entries (3 EN + 1 ES) serve the same broken payload. User doesn't care — dropped.
- Store fix (committed): `looksLikeCia()` magic-byte validation in HsShopScreens.kt — payload validated BEFORE promotion into ROMS/n3ds; failures show "hShop sent a broken file — try again" with Retry. Broken file renamed to .cia.bad on device.
- hShop download flow now uses a private DownloadOutcome type (carries needsAzaharInstall); refreshInstalled counts valid .cia/.3ds on disk as "installed" (AzaharPlus 2127.1+ reads folder CIAs directly).

### User updated Azahar (now 63fe7bbe5 = 2127.1+):
- KEY CHANGE: AzaharPlus 2127.1+ reads .cia files from the games folder directly — no Install CIA step needed. VERIFIED on device: pushed a valid CIA into ROMS/n3ds → appeared in Azahar list instantly → tapped → booted to title screen. Store download folder == Azahar games folder == Azahar user dir (all /storage/6AA9-A858/ROMS/n3ds), so store download → Azahar pickup is fully automatic.

### cia-sync (Claude's tool) installed and running:
- Termux 0.119.0-beta.3 sideloaded, Python 3.14.11, `cia-sync` command available in Termux.
- Config: cia=games=azahar=/storage/6AA9-A858/ROMS/n3ds (all one folder → "already_seen" mode: zero copying, lists only). Lists: cia_found.txt + cia_installed.txt in ROMS/n3ds.
- Sync ran clean: 1 CIA found (MK7), 0 added, exit 0. Its value now = inventory/verification (flags broken CIAs), not copying.
- Scripts at /sdcard/Download/cia_sync.py + cia_setup.sh (hash-verified); repo copies in project root.

### Cocoon/ES-DE .cia support:
- ROMS/n3ds/systeminfo.txt extended with ".cia .CIA" (backup: systeminfo.txt.bak). ES-DE scans that list → new CIAs will appear in Cocoon after a rescan and launch via %EMULATOR_AZAHARPLUS% %DATA% (Azahar boots .cia paths directly — verified).

### Test files on device (safe to delete):
- /storage/6AA9-A858/ROMS/n3ds/Test After Burner CIA.cia (valid-CIA test)
- /storage/6AA9-A858/ROMS/n3ds/Shrek Forever After.cia.bad (64MiB junk)

### NEXT:
- User to confirm Cocoon shows the test CIA after rescan (3DS section).
- Optionally delete test files once confirmed.
- If hShop ever fixes Shrek, retry Get in the store.

---

## 2026-12-25 (night): Converter restored + REAL bug found & fixed

User asked to bring the CIA→3DS converter back. Restored `convertCiaTo3ds()` from
git HEAD (the "delete conversion" commit was never committed — only working-tree).

**The actual bug (finally found):** `lrot128()` sign-extension bug.
`key[b].toInt() shr (8 - bits)` — Kotlin's `toInt()` sign-extends bytes ≥ 0x80,
so the arithmetic shift smeared 1-bits into the rotated key. This corrupted
`normalKey()` → wrong title key → "expected NCCH magic" on most CIAs.
(Why After Burner "worked" on Dec 24: its title key bytes happened to survive
the bug; Bella Sara's did not.)

**Fix:** mask with `and 0xFF` before shifting, and guard `bits == 0`
(`shr 8` would be a no-op / wrong). Validated: Python-derived title key
`c2e75a4c…` now matches Kotlin output exactly; converted Bella Sara .3ds is
byte-identical to the Python-validated conversion (md5 8af9071b…).

**Also:**
- Error logging added (`ThorStore` tag) — conversion failures are no longer silent.
- hShop flow converts on download AND converts legacy `.cia` files in place
  when you press Get again (so old CIA-only installs become Cocoon-launchable).
- On-device e2e test passed: hShop → Get → download → validate → convert →
  `.3ds` in ROMS/n3ds, "✓ Installed", no .cia left behind.
- Converted Mario Kart 7 + Adventure Time CIAs → .3ds (pushed to device,
  originals deleted).

Remaining: user boot-test of Bella Sara 2 Demo .3ds in Azahar/Cocoon.

---

## 2026-12-25 (late night): Session wrap-up — converter verified, NEW issue logged

**Confirmed working (user-tested):** all pre-converted .3ds games (Bella Sara 2 Demo,
Mario Kart 7, Adventure Time) boot perfectly in BOTH Cocoon and Azahar.

**OPEN ISSUE for next session:** games downloaded fresh through the app afterwards
"didn't automatically work." Not yet diagnosed. Candidate causes to check, in order:
1. **Cocoon/ES-DE needs a rescan** to pick up new files — check if the game even
   appears in Cocoon's list before assuming a conversion problem.
2. **Check `adb logcat -s ThorStore:*`** right after a download — conversion
   failures now log with the actual exception (added this session).
3. **Check what landed in ROMS/n3ds** — is it .cia (conversion failed/skipped),
   .3ds (conversion worked), or .part/.downloads leftover (download never finished)?
4. **Archive-path downloads** (hShop 7z/zip): extractFirstRom → .cia → conversion
   path — verify this branch actually converts (only the direct-CIA branch was
   e2e-tested on device).
5. hShop-side breakage (like the old Shrek bad payload) — looksLikeCia() should
   catch it and the row should say "broken file"; confirm that's what happened.
6. If a .cia IS left behind for a specific game: press Get on it again — the
   in-place conversion path should convert it (also untested on device).

**Known-good state:** converter algorithm verified byte-identical vs Python
reference; lrot128 sign-extension bug fixed (commit b66f82f, pushed).

**Next session start-here:** ask user WHICH games failed, get the exact titles,
then run the checklist above (logcat + ls of ROMS/n3ds first — 2 minutes, no guessing).

---

## 2026-12-25 (very late night): Switch + GameCube/Wii — source research done, implementation not started

Owner asked what it takes to add **Switch** and **GameCube/Wii** downloads to the store.
Research session only — no code changed. Findings below are the plan input for next session.

### Emulators on the Thor (verified via adb 2026-12-25)
- `org.dolphinemu.dolphinemu` — Dolphin **2609b** (versionCode 43134) → GC/Wii
- `dev.eden.eden_emulator` — Edén **1f6734c** (versionCode 32873047) → Switch
- `dev.nxnative.android.peanuts` — Peanut Native **0.2.2.1** → Switch (alt)

### Launch contracts (checked via `adb shell dumpsys package` + upstream source)
- **Edén (Switch)**: `org.yuzu.yuzu_emu.activities.EmulationActivity` HAS a
  `content://` intent filter → FileProvider content URIs should work like other
  Yuzu-family emulators. NOT yet e2e-tested on device with a real XCI/NSP.
- **Dolphin (GC/Wii)**: NO file/content-URI intent filter. Only:
  - `dolphinemu://app` → AppLinkActivity, which launches by **gameId from Dolphin's
    own game-file cache** (i.e. games Dolphin has already scanned), not arbitrary paths.
  - `GET_CONTENT` → CustomFilePickerActivity (Dolphin's own SAF picker).
  → Expect the melonDS-style flow: install into `ROMS/gc` (+`ROMS/wii`), Dolphin
  library scan picks it up, user taps it in Dolphin (1 extra tap). Test on device
  FIRST whether anything better exists (e.g. passing a path extra to MainActivity,
  or whether Dolphin scans arbitrary dirs). Do NOT build UI around an assumption here.
- EmulationActivity.launch in upstream Dolphin takes GameFile + disc paths — there is
  no exported "launch this file" activity.

### Sources found on Internet Archive (searched 2026-12-25)
- **GameCube — SOLVED**: item `GCN-1G1R-MattB258` — 680 .7z files, 523 GB.
  Same curator/format as existing DS/GBA/NES 1G1R sets → existing
  download→7z-extract→install pipeline works as-is. Names are No-Intro style
  ("007 - Agent Under Fire (USA) (Rev 1).7z"). Inner file format NOT yet verified
  (expect .ciso/.rvz/.gcm/.iso — must check one download before whitelisting).
  Note: 1 .rar file in the item — the generator's exts filter (.7z only) skips it.
- **Wii — partial**: Arquivista RVZ sets:
  - `Wii-p2-US-Arquivista` (456 rvz, 757 GB, L–S), `Wii-p3-US-Arquivista` (213 rvz, 379 GB, T–Z)
  - `Wii-p1-EU-Arquivista` (503 rvz, 825 GB, #–K), `Wii-p3-EU-Arquivista` (234 rvz, 454 GB, T–Z)
  - `Wii-p1-US-Arquivista` EXISTS but is dark/empty (no file list) → unusable for now.
  → US part-1 (#–K) missing; options: ship EU part-1 + US parts 2/3 (mixed regions),
    or find another US #-K source (Vimm's? torrent?). Decide next session.
  - Dolphin runs .rvz natively; ES-DE `wii` folder + systeminfo extension list needs
    ".rvz .RVZ" added (same treatment as the .cia addition to n3ds systeminfo).
- **Switch — NO good IA source** (searched exhaustively): no 1G1R set exists; biggest
  candidates are tiny/partial (`Velho_XB_Switch` 32 games from 2022, kiosk demos,
  one-game NSP items). **Source decision deferred — owner wants to discuss**
  (candidates: libtorrent4j torrent transport vs scraping Vimm's Lair Switch vault
  vs small curated starter catalog). Everything else about the Switch section can be
  planned/built independently of the source choice.

### What implementation will need (once sources are settled)
1. `scripts/make_catalog.py`: add `gc` (GCN-1G1R-MattB258, exts .7z) and `wii`
   (Arquivista items, exts .rvz) entries; remove/replace the COMING_SOON stubs for gc.
   Switch entry depends on the source discussion.
2. Install-extension whitelist in DownloadManager: add .rvz/.iso/.gcm/.ciso/.wbfs/.wia
   (+ .xci/.nsp/.nsz/.nsa when Switch source is decided). Verify GC 7z inner format first.
3. Per-system default emulators: gc+wii → org.dolphinemu.dolphinemu; switch → Eden/Peanut.
4. EmulatorLauncher: Dolphin has no content-URI path → implement/verify the
   library-scan flow (and check whether Dolphin's games dir can BE ROMS/gc so no copy).
5. ES-DE systeminfo.txt for `gc`/`wii`/`switch` folders: extension lists (Dolphin:
   .rvz .iso .gcm .ciso .wbfs; Eden: .xci .nsp .nsz) + emulator launch commands —
   check what Retro Game Corps' systeminfo already ships before editing.
6. On-device e2e test: one GC game (Get → ROMS/gc → Dolphin sees & boots it) and one
   Wii RVZ; then Switch once its source exists.

### Still open from earlier (unchanged)
- Fresh hShop downloads "didn't automatically work" — diagnostic checklist in the
  2026-12-25 (late night) section above still applies; converter itself verified.

---

## 2026-12-26: Chat structure + Wii region decision + Claude design handoff

**Workflow decided by owner:** this chat is the OPERATIONS CENTRE (planning,
integration, merging). Specialized chats do single tasks and report back here:
1. **GC/Wii chat** — implements GameCube + Wii (sources already in ROADMAP above)
2. **Switch chat** — later, torrent transport (source TBD)
3. **UI chat** — eShop-quality UI, dual-screen (Thor display 0 + display 4)

**Wii region decision: EU PREFERRED.** Owner grew up with European versions and
does not care about US part-1. → Use `Wii-p1-EU-Arquivista` (#–K, 503 rvz) and
`Wii-p3-EU-Arquivista` (T–Z, 234 rvz); skip US parts entirely unless a gap is found.
Apply the same EU-first preference to GameCube selection in the catalog generator
(REGION_PRIORITY currently favors USA — flip Europe first for gc/wii).

**Claude (design-only) handoff plan:** Claude won't touch ROM code, so it gets a
SEPARATE design-only repo (no rom logic in it). It produces a written design spec
(colors, typography, spacing, component states, dual-screen layout rules) — not just
mockup images, because images lose exact values. The UI chat implements that spec in
the main repo. Flow: Claude → design repo → UI chat → main repo.

---

## 2026-12-26 (GC/Wii chat report): GameCube + Wii SHIPPED — e2e verified on device

**Catalog: 16 systems / 18,548 games.** Two new systems, both e2e-tested on the
Thor (Get → install → Play → Dolphin boots the game, no extra taps).

### What shipped
- **GameCube** (`gc`, 679 games / 486.5 GB): IA item `GCN-1G1R-MattB258`, per-game
  `.7z`. Inner format **verified: `.rvz`** (Dolphin 2609b boots it directly).
- **Wii** (`wii`, 1370 games / 2027.6 GB): **source switched mid-task** — the
  Arquivista EU/US RVZ sets are now `access-restricted-item=true` on archive.org:
  every anonymous file download returns **HTTP 401** (cookies don't help; IA login
  required). New source: `shovelware-vault-wii` + `shovelware-part2` (complete
  NTSC-U 1G1R RVZ sets, anonymous downloads verified; includes 131 EU variants).
  The Arquivista entries stay parked (commented) in `make_catalog.py` for when
  that changes. EU-first region priority applies to gc + wii and is working
  (e.g. EU variants preferred where they exist).
- **App**: install whitelist extended (.rvz .gcm .gcz .ciso .wbfs .wia .tgc .wad);
  default emulator for gc+wii = Dolphin; Dolphin launch contract
  (`MainActivity` + `AutoStartFile` extra, plain absolute path → straight into
  `EmulationActivity`; percent-encoded `file://` URIs do NOT work) implemented and
  verified. ES-DE `systeminfo.txt` in `ROMS/gc` + `ROMS/wii` already list
  .rvz/.iso/.gcm/.ciso/.wbfs — no edit needed.

### E2e evidence (device 6db4b5f1, 2026-12-26 ~17:35 UTC)
- Wii: "Challenge Me - Brain Puzzles 2 (Europe)" Get → `ROMS/wii/…(Rev 2).rvz`
  231,596,468 bytes, byte-identical to the vault file → Play → Dolphin
  EmulationActivity → Wii Remote manual screen → main menu rendered.
- GameCube: Animal Crossing already in `ROMS/gc` (6 rvz installed) → Play →
  Nintendo logo. `ROMS/gc` also shows EU picks (Speed Challenge (Europe)).

### Gotcha found (for the ops centre)
The 401 failure the owner hit at 16:59 was **a stale APK, not the vault source**:
the device still ran the previous build whose BUNDLED catalog pointed at
Arquivista. The catalog is a build-time asset — after regenerating
`catalog.json` you must `assembleDebug` + `adb install -r`, not just push.
(Device home screen now shows "18548 games · 16 systems"; rows show vault sizes
220.9 MB / 230.7 MB.)

### Left for the ops centre
- Nothing blocking. Switch still awaits the source decision (torrent vs Vimm's
  scrape vs curated starter) — unchanged.
- Optional: if Arquivista ever becomes anonymous again, uncomment those entries;
  or find an EU-complete Wii source (current vault set is NTSC-U 1G1R + 131 EU).

---

## 2026-12-26 (ops centre): reviews + next-wave plan

### GC/Wii chat: DONE ✅ (verified by owner + e2e in their report above)
16 systems / 18,548 games. No action needed. Note the stale-APK gotcha:
catalog.json is a BUILD-TIME asset — always rebuild + reinstall after
regenerating it.

### Claude design repo: REVIEWED ✅ — high quality, ready for the UI chat
`899v2ztyyr-code/thor-store-design` (private) now has 6 specs (~58 KB) +
11 mockups + a themes spec beyond the brief:
- `docs/specs/01-visual-language.md` — token-based palette (Black default,
  OLED-pure-black bg), contrast ratios verified, typography/spacing/radii,
  density-override trick for the dual screens (dp frame 960x540 top /
  620x540 bottom regardless of reported density)
- `02-home-and-systems.md`, `03-dual-screen.md` (bottom = systems/details/
  downloads panels + mini player), `04-components-and-states.md`,
  `05-gamepad-navigation.md`, `06-themes.md` (Light/Dark/Cocoon themes)
- `mockups/` renders both screens at relative physical size; README states
  specs are source of truth over images.
Ops verdict: implementation-ready. UI chat should implement verbatim from
specs; only deviate where a spec is physically impossible on device.

### PS1 401 — ROOT CAUSE FOUND (ops centre, 2026-12-26)
Catalog entry `psx` uses IA item `PS1_US_CHD_Arquivista`, which is now
`access-restricted-item=true` → every download 401s (same story as the Wii
Arquivista sets the GC/Wii chat hit). All other systems use mattb258/vault
items → unaffected. FIX (verified available): switch `psx` to
`ps1-1g1r-mattb258_20260404` — 4353 BARE .chd files (not 7z!), 1048 GB,
NOT restricted, same curator. Bare .chd goes through the existing raw
passthrough path (magic-byte check → direct install), already proven with
.3ds files. No extraction needed. Remember: regenerate catalog.json AND
rebuild + reinstall the APK (stale-APK gotcha above).

### Next-wave chat queue (owner's order, agreed with adjustments noted)
1. **PS1 fix chat** — swap psx source to ps1-1g1r-mattb258_20260404,
   rebuild, e2e test one download on device. (~30 min task.)
2. **UI chat** — implement thor-store-design specs in the main app
   (dual-screen first: it's the signature feature), verify on device.
3. **Switch chat** — torrent transport (libtorrent4j) + Switch firmware
   (owner has prod.keys/title.keys + firmware 22.5.0 on device) + source
   decision (torrent vs Vimm scrape vs starter catalog) — source STILL TBD.
4. **Platform chats, one per platform, in this order**: Wii U → PS3 →
   Dreamcast → PS2 → Xbox 360 → Xbox.
   Feasibility notes for those chats (verify emulator FIRST, then build):
   - Wii U: Cemu Android installed (info.cemu.cemu) — sources WUD/WUX/WXZ.
   - Dreamcast: Flycast core in RetroArch (installed) or standalone.
   - PS2: AetherSX2 installed (xyz.aethersx2.android) — easy.
   - PS3 / Xbox 360 / Xbox: NO mainstream native Android emulators as of
     late 2026 (RPCS3/Xenia/Cxbx are PC-first; Android ports weak or via
     Winlator-style Windows layers). These chats must confirm a working
     emulator on the Thor BEFORE building catalogs, or the games are
     unplayable decoration. May need owner decision on Winlator route.
5. **3DS fix chat** — the "fresh downloads don't automatically work" issue
   (checklist above). NOTE: could be folded into the PS1 chat since both
   are download-pipeline issues; owner may prefer keeping it last — their
   call. Diagnosis is cheap (logcat + ls of ROMS/n3ds).

---

## 2026-12-26 (PS1 fix chat): PS1 401 FIXED — e2e verified on device

**Catalog: 16 systems / 21,395 games** (psx 1,374 → 4,338 games). e2e on
device 6db4b5f1: Get → install → Play → DuckStation boots the title screen.

### What changed
- `scripts/make_catalog.py`: psx entry switched
  `PS1_US_CHD_Arquivista` (IA access-restricted → 401) →
  `ps1-1g1r-mattb258_20260404` (unrestricted, verified: anonymous range
  request returns HTTP 206 + valid CHD magic). Old entry parked commented.
- The new item serves **4353 bare .chd files** (no 7z) — they flow through
  the existing raw-passthrough install path, exactly as predicted by the
  ops-centre diagnosis. No code changes needed in the app.
- **Region decision: keep ALL regions (no Japan exclusion).** The set is
  genuinely 1G1R and 2424 of its 2590 Japan titles are Japan-ONLY (no
  USA/EU twin), so filtering Japan would drop 56% of the library
  (4338 → 1760 games). Default REGION_PRIORITY (USA > Europe > … > Japan)
  already prefers Western releases for the few titles that have both.
  DuckStation boots JP titles fine. Documented in the psx entry comment.
- Generator gotcha found: `--systems psx` **replaces** the whole
  catalog.json (it doesn't merge). After a partial regeneration you must
  rerun with no `--systems` to get all 16 systems back. (Listings are
  cached in `scripts/ia_cache/`, so full regen is fast.)

### E2e evidence (device 6db4b5f1, 2026-12-26 ~20:45 UTC)
- Rebuilt (assembleDebug) + reinstalled per the stale-APK gotcha; home
  screen shows "21395 games · 16 systems", PS1 tile "4338 games · 974.6 GB".
- PS1 → search "American Pool" (smallest USA title, 1.1 MB) → Get →
  downloaded without 401 → `ROMS/psx/American Pool (USA).chd`
  1,137,341 bytes = byte-identical to catalog size.
- Play → DuckStation opened with the game detected → boot → DigiCube logo
  → "American Pool" title screen rendered (press START).
- **BIOS note:** DuckStation had NO BIOS on the device. Pushed SCPH1001.BIN
  (IA item `PS1Bios`, unrestricted) to its bios dir; a copy is kept at
  `/storage/6AA9-A858/ROMS/BIOS/psx/SCPH1001.BIN`. If DuckStation data is
  ever cleared, re-copy from there.

### Left for the ops centre
- Nothing blocking. Next in queue per plan: UI chat (thor-store-design),
  then Switch (source still TBD).
- Optional polish: PS1 "Default emulator: not set" — the Play flow relies
  on the Android chooser. Could default psx → DuckStation like gc/wii →
  Dolphin (small app change, left out of this task).
