# Thor ROM Store

An eShop-style ROM storefront for the AYN Thor (Android 13 dual-screen handheld) — and other
Android emulation handhelds.

Browse systems, pick a game, hit **Get** — the app downloads it, extracts it, and drops it into
the right ES-DE folder on your microSD card, so Cocoon (or any frontend) picks it up automatically.

## Status

Early skeleton (v0.1.0):

- System grid (ES-DE folder layout) + DS catalog with 12 real games from an Internet Archive 1G1R set
- Download -> extract (7z/zip) -> install into `ROMS/<system>/` pipeline
- microSD auto-detection (finds your `ROMS` root) + all-files-access flow
- Play button hands installed ROMs to any registered emulator

## Roadmap

- [ ] Full catalog generator (No-Intro DATs + hShop for 3DS + Switch dump sources)
- [ ] Torrent support (libtorrent4j, selective file download) — full sets & Switch games
- [ ] hShop integration for 3DS (eShop-style listings, CIA)
- [ ] Peanut Native handoff for Switch games
- [ ] DAT verification, CHD conversion, multi-disc .m3u playlists
- [ ] Gamepad-first UI + dual-screen support for the Thor

## Building

Requires JDK 17 and the Android SDK (API 34). On this machine they live at
`D:\jdk17` and `D:\android-sdk` (referenced from the git-ignored `local.properties`).

    ./gradlew.bat assembleDebug

APK output: `app/build/outputs/apk/debug/app-debug.apk` — sideload onto the Thor.
