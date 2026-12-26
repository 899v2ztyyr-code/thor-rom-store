#!/usr/bin/env python3
"""
Thor ROM Store - catalog generator.

Builds app/src/main/assets/catalog.json from Internet Archive "1G1R" sets
(one game, one region - the No-Intro convention). Every entry is a real file
on archive.org with a direct HTTPS download URL, so the app can fetch a game
without any account, API key or scraping.

Usage:
    python tools/make_catalog.py                 # all systems
    python tools/make_catalog.py --systems nds   # just some
    python tools/make_catalog.py --out /path/catalog.json
"""

import argparse
import datetime
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

UA = {"User-Agent": "Mozilla/5.0 (compatible; thor-rom-store catalog generator)"}
ARCHIVE = "https://archive.org"

# Region preference for 1G1R selection (No-Intro order: USA > Europe > Japan...)
REGION_PRIORITY = ["USA", "Europe", "World", "Japan", "Korea", "Spain", "Germany", "France", "Italy", "Netherlands", "Sweden", "Canada", "Brazil"]

# Owner prefers European releases for GameCube/Wii (grew up with EU releases).
# Systems listed with this priority get Europe first; US only as fallback.
EU_FIRST_PRIORITY = ["Europe", "Germany", "France", "Italy", "Spain", "Netherlands", "Sweden", "World", "USA", "Canada", "Brazil", "Japan", "Korea"]

# --------------------------------------------------------------------------
# System -> IA source mapping.
#
# `item`   : Internet Archive item identifier
# `folder` : ES-DE / Retro Game Corps ROMS subfolder the app installs into
# `exts`   : file extensions to treat as game files inside that item
# `filter` : optional substring filters applied to file names (in order)
# --------------------------------------------------------------------------
SYSTEMS = [
    {
        "id": "nds", "name": "Nintendo DS", "folder": "nds",
        "item": "ds-1g1r-mattb258_20260409", "exts": [".7z"],
    },
    {
        "id": "n3ds", "name": "Nintendo 3DS", "folder": "n3ds",
        "item": "n3ds-1g1r-mattb258_202611", "exts": [".3ds"],
        "note": "Decrypted .3ds images - run in Azahar/Lime3DS or convert to CIA",
    },
    {
        "id": "gba", "name": "Game Boy Advance", "folder": "gba",
        "item": "gba-1g1r-mattb258_202604", "exts": [".7z"],
    },
    {
        "id": "gb", "name": "Game Boy", "folder": "gb",
        "item": "gb-1g1r-mattb258_202604", "exts": [".7z"],
    },
    {
        "id": "gbc", "name": "Game Boy Color", "folder": "gbc",
        "item": "gbc-1g1r-mattb258_202604", "exts": [".7z"],
    },
    {
        "id": "snes", "name": "Super Nintendo", "folder": "snes",
        "item": "snes-1g1r-mattb258_202604", "exts": [".7z"],
    },
    {
        "id": "nes", "name": "Nintendo (NES/Famicom)", "folder": "nes",
        "item": "nes-1g1r-mattb258_202604", "exts": [".7z"],
    },
    {
        "id": "n64", "name": "Nintendo 64", "folder": "n64",
        "item": "n64-1g1r-mattb258_202604", "exts": [".7z"],
    },
    {
        "id": "genesis", "name": "Sega Genesis / Mega Drive", "folder": "genesis",
        "item": "gen-1g1r-mattb258_202604", "exts": [".7z"],
    },
    {
        "id": "mastersystem", "name": "Sega Master System", "folder": "mastersystem",
        "item": "massys-1g1r-mattb258_202604", "exts": [".7z"],
    },
    {
        "id": "gamegear", "name": "Sega Game Gear", "folder": "gamegear",
        "item": "gg-1g1r-mattb258_202604", "exts": [".7z"],
    },
    {
        "id": "ngpc", "name": "Neo Geo Pocket Color", "folder": "ngpc",
        "item": "ngpc-1g1r-mattb258_202604", "exts": [".7z"],
    },
    {
        "id": "psp", "name": "PlayStation Portable", "folder": "psp",
        "item": "psp-1g1r-mattb258_202604", "exts": [".chd"],
    },
    {
        "id": "psx", "name": "PlayStation", "folder": "psx",
        # 2026-12-26: PS1_US_CHD_Arquivista is access-restricted on IA
        # (anonymous downloads -> HTTP 401). Replaced by the mattb258 1G1R
        # set: 4353 BARE .chd files (no 7z wrappers), unrestricted, ~976 GB.
        # Bare .chd flows through the existing raw-passthrough install path.
        # "item": "PS1_US_CHD_Arquivista",  # parked: restricted on IA
        "item": "ps1-1g1r-mattb258_20260404", "exts": [".chd"],
        # Region decision (2026-12-26): keep ALL regions, no Japan exclusion.
        # The set is genuinely 1G1R: 2424 of 2590 Japan titles are Japan-ONLY
        # (no USA/EU twin in this set), so filtering Japan would drop 56% of
        # the library. The default REGION_PRIORITY (USA > Europe > ... >
        # Japan) already prefers Western releases for the handful of titles
        # that do have both. DuckStation boots JP titles fine.
        "note": "Redump 1G1R CHD set (bare .chd, all regions; JP-only titles kept)",
    },
    {
        "id": "gc", "name": "Nintendo GameCube", "folder": "gc",
        "item": "GCN-1G1R-MattB258", "exts": [".7z"],
        "region_priority": EU_FIRST_PRIORITY,
        "note": "1G1R set, games inside are .rvz (Dolphin boots RVZ natively)",
    },
    {
        "id": "wii", "name": "Nintendo Wii", "folder": "wii",
        # 2026-12-26: the EU/US Arquivista RVZ sets (Wii-p1/p2/p3) are now
        # ACCESS-RESTRICTED on archive.org (anonymous downloads -> HTTP 401),
        # so they are parked here for when that changes (EU-first per owner
        # decision). Meanwhile the "shovelware vault" complete NTSC-U 1G1R
        # RVZ sets download anonymously and cover the whole library.
        "items": ["shovelware-vault-wii", "shovelware-part2"],
        # "items": ["Wii-p1-EU-Arquivista", "Wii-p3-EU-Arquivista", "Wii-p2-US-Arquivista"],
        "item": "shovelware-vault-wii", "exts": [".rvz"],
        "region_priority": EU_FIRST_PRIORITY,
        "note": "Complete NTSC-U 1G1R RVZ sets (EU Arquivista sets are IA login-restricted); Dolphin boots RVZ natively",
    },
]

# Systems shown in the grid but with no downloadable catalog yet.
COMING_SOON = [
    {"id": "switch", "name": "Nintendo Switch", "folder": "switch", "note": "Peanut Native / Eden - hShop + torrent dumps next"},
]


# --------------------------------------------------------------------------
# Internet Archive helpers
# --------------------------------------------------------------------------

def fetch_json(url, retries=4):
    last = None
    for attempt in range(retries):
        try:
            req = urllib.request.Request(url, headers=UA)
            with urllib.request.urlopen(req, timeout=180) as resp:
                return json.load(resp)
        except Exception as e:  # noqa: BLE001 - network flakiness is normal
            last = e
            time.sleep(2 * (attempt + 1))
    raise RuntimeError("%s failed: %r" % (url, last))


def item_metadata(identifier):
    return fetch_json("%s/metadata/%s" % (ARCHIVE, urllib.parse.quote(identifier)))


def item_files(identifier):
    meta = item_metadata(identifier)
    files = meta.get("files")
    if files is None:
        raise RuntimeError("item %s has no file listing" % identifier)
    return files


def download_url(identifier, name):
    return "%s/download/%s/%s" % (ARCHIVE, urllib.parse.quote(identifier), urllib.parse.quote(name))


# --------------------------------------------------------------------------
# File-name parsing (No-Intro conventions)
# --------------------------------------------------------------------------

REGION_WORDS = "USA|US|EU|Europe|Japan|Japanese|Korea|World|Spain|Germany|France|Italy|Netherlands|Sweden|Canada|Brazil|Australia|South Korea|Hong Kong|Taiwan|Asia|Beta Version|Not For Resale|NDSi Enhanced|SGB Enhanced|SGB|eReader|Wii Streaming|Virtual Console|Nintendo NSCI|Sample"
REGION_RE = re.compile(r"\((?:%s)(?:[^)]*)\)" % REGION_WORDS, re.I)
# Trailing parentheticals that are metadata, not part of the game title
TRAILING_TAG_RE = re.compile(
    r"\s*\((?:%s)(?:[^)]*)\)\s*$" % REGION_WORDS, re.I
)
YEAR_RE = re.compile(r"\((\d{4})\)")
LANG_RE = re.compile(r"\((?:En|Fr|De|Es|It|Ja|Ko|Zh|Nl|Sv|Pt)(?:,[A-Za-z]{2})*\)")
REV_RE = re.compile(r"\(Rev(?:ision)?\s*[A-Za-z0-9]+\)", re.I)
BRACKETS_RE = re.compile(r"\[[^\]]*\]")
JUNK_RE = re.compile(r"(?i)\b(beta|demo|sample|unlatched|prototype|test rom|pilot)\b")


def strip_ext(name):
    return name.rsplit(".", 1)[0] if "." in name else name


def clean_title(name):
    """'Mario Kart DS (USA, Australia) (En,Fr,De,Es,It).7z' -> 'Mario Kart DS'"""
    base = strip_ext(name)
    base = BRACKETS_RE.sub(" ", base)
    base = REV_RE.sub(" ", base)
    base = LANG_RE.sub(" ", base)
    base = REGION_RE.sub(" ", base)
    base = YEAR_RE.sub(" ", base)
    # strip any trailing metadata tag left over (e.g. "(NDSi Enhanced)")
    base = TRAILING_TAG_RE.sub("", base)
    base = base.replace("_", " ")
    base = re.sub(r"\s+", " ", base).strip(" -,.")
    return base or strip_ext(name)


def region_of(name):
    m = REGION_RE.search(name)
    if m:
        raw = m.group(0)
        inner = raw[1:-1]
        # first token before any comma/paren is the region word
        token = re.split(r"[,)]", inner, 1)[0].strip()
        known = {
            "us": "USA", "usa": "USA", "eu": "Europe", "europe": "Europe", "japan": "Japan",
            "japanese": "Japan", "korea": "Korea", "south korea": "Korea",
            "world": "World", "spain": "Spain", "germany": "Germany",
            "france": "France", "italy": "Italy", "netherlands": "Netherlands",
            "sweden": "Sweden", "canada": "Canada", "brazil": "Brazil",
            "australia": "Australia", "hong kong": "Hong Kong", "taiwan": "Taiwan",
        }
        return known.get(token.lower(), token)
    if "(US)" in name:
        return "USA"
    if "(EU)" in name:
        return "Europe"
    if "(E)" in name:
        return "Europe"
    if "(J)" in name:
        return "Japan"
    return ""


def region_rank(name, priority=None):
    r = region_of(name)
    prio = priority if priority is not None else REGION_PRIORITY
    try:
        return prio.index(r)
    except ValueError:
        return len(prio)


def slugify(title, region):
    s = (title + " " + region).lower()
    s = re.sub(r"[^a-z0-9]+", "-", s).strip("-")
    return s[:70] or "game"


def is_unwanted(name):
    """Skip demos/betas/patches/sound tracks that would clutter a 1G1R shelf."""
    lower = name.lower()
    if JUNK_RE.search(lower):
        return True
    if lower.endswith((".pdf", ".txt", ".jpg", ".png", ".mp3", ".nkit")):
        return True
    if "(sound)" in lower or "(data)" in lower:
        return True
    return False


# --------------------------------------------------------------------------
# Catalog building
# --------------------------------------------------------------------------

def build_system(spec, log):
    identifier = spec["item"]
    exts = tuple(e.lower() for e in spec["exts"])
    log("fetching %s (%s)..." % (spec["name"], identifier))
    files = item_files(identifier)

    games = []
    seen = {}
    skipped = 0
    for f in files:
        name = f["name"]
        low = name.lower()
        if not low.endswith(exts):
            continue
        # archive.org returns some names with a leading directory prefix
        if "/" in name:
            name = name.rsplit("/", 1)[-1]
        if is_unwanted(name):
            skipped += 1
            continue
        try:
            size = int(f.get("size") or 0)
        except (TypeError, ValueError):
            size = 0
        title = clean_title(name)
        if not title:
            continue
        key = title.lower()
        entry = {
            "id": slugify(title, region_of(name)),
            "title": title,
            "fileName": name,
            "sourceUrl": download_url(identifier, name),
            "sizeBytes": size,
            "region": region_of(name),
        }
        prev = seen.get(key)
        if prev is None:
            seen[key] = entry
            games.append(entry)
        else:
            # same title twice in one set (multi-disc / duplicate): keep the bigger
            skipped += 1
            if entry["sizeBytes"] > prev["sizeBytes"]:
                games[games.index(prev)] = entry
                seen[key] = entry

    # 1G1R: prefer USA > Europe > ... per base title
    games.sort(key=lambda g: (g["title"].lower(), region_rank(g["title"])))

    total = sum(g["sizeBytes"] for g in games)
    log("  %d games, %.2f GB, %d skipped" % (len(games), total / 1e9, skipped))
    return {
        "id": spec["id"],
        "name": spec["name"],
        "folder": spec["folder"],
        "source": identifier,
        "note": spec.get("note", ""),
        "gameCount": len(games),
        "totalBytes": total,
        "games": games,
    }


def build_from_listing(spec, files, log):
    """Builds one system from already-fetched IA file listing(s).

    Each file dict may carry an "ia_item" key (set when merging listings from
    multiple IA items); it overrides spec["item"] for the download URL."""
    exts = tuple(e.lower() for e in spec["exts"])
    priority = spec.get("region_priority")
    games = []
    by_title = {}
    skipped = 0
    for f in files:
        name = f["name"]
        if "/" in name:
            name = name.rsplit("/", 1)[-1]
        if not name.lower().endswith(exts):
            continue
        if is_unwanted(name):
            skipped += 1
            continue
        try:
            size = int(f.get("size") or 0)
        except (TypeError, ValueError):
            size = 0
        title = clean_title(name)
        if not title:
            continue
        key = title.lower()
        entry = {
            "id": slugify(title, region_of(name)),
            "title": title,
            "fileName": name,
            "sourceUrl": download_url(f.get("ia_item") or spec["item"], name),
            "sizeBytes": size,
            "region": region_of(name),
        }
        prev = by_title.get(key)
        if prev is None:
            by_title[key] = entry
            games.append(entry)
        else:
            # duplicate title inside one 1G1R set: keep the larger dump
            skipped += 1
            if entry["sizeBytes"] > prev["sizeBytes"]:
                games[games.index(prev)] = entry
                by_title[key] = entry

    # 1G1R ordering: per-system region priority (Europe-first for gc/wii)
    games.sort(key=lambda g: (g["title"].lower(), region_rank(g["title"], priority)))

    total = sum(g["sizeBytes"] for g in games)
    log("  %d games, %.2f GB, %d skipped" % (len(games), total / 1e9, skipped))
    return {
        "id": spec["id"],
        "name": spec["name"],
        "folder": spec["folder"],
        "source": spec["item"],
        "note": spec.get("note", ""),
        "gameCount": len(games),
        "totalBytes": total,
        "games": games,
    }


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.dirname(here)
    default_out = os.path.join(root, "app", "src", "main", "assets", "catalog.json")

    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=default_out)
    ap.add_argument("--systems", default="", help="comma separated system ids")
    ap.add_argument("--cache", default=os.path.join(here, "ia_cache"))
    args = ap.parse_args()

    os.makedirs(args.cache, exist_ok=True)

    def log(msg):
        print(msg, flush=True)

    wanted = {s.strip() for s in args.systems.split(",") if s.strip()}
    selected = [s for s in SYSTEMS if not wanted or s["id"] in wanted]
    if not selected:
        log("no systems matched: %s" % args.systems)
        return 1

    systems = []
    for spec in selected:
        items = spec.get("items") or [spec["item"]]
        files = []
        for identifier in items:
            cache_path = os.path.join(args.cache, identifier + ".json")
            if os.path.exists(cache_path):
                with open(cache_path, "r", encoding="utf-8") as fh:
                    data = json.load(fh)
                log("using cached listing for %s" % identifier)
            else:
                data = item_files(identifier)
                with open(cache_path, "w", encoding="utf-8") as fh:
                    json.dump(data, fh)
            # cache holds either the full metadata object or the bare file list
            listing = data.get("files", data) if isinstance(data, dict) else data
            for f in listing:
                f = dict(f)
                f["ia_item"] = identifier
                files.append(f)
        entry = build_from_listing(spec, files, log)
        systems.append(entry)
        log("  %s: %d games" % (spec["name"], entry["gameCount"]))

    catalog = {
        "version": 2,
        "updatedAt": datetime.date.today().isoformat(),
        "generator": "tools/make_catalog.py",
        "systems": systems,
        "comingSoon": [
            {"id": c["id"], "name": c["name"], "folder": c["folder"], "note": c["note"]}
            for c in COMING_SOON
        ],
    }

    with open(args.out, "w", encoding="utf-8") as fh:
        json.dump(catalog, fh, ensure_ascii=False, separators=(",", ":"))

    total_games = sum(s["gameCount"] for s in systems)
    total_bytes = sum(s["totalBytes"] for s in systems)
    size_kb = os.path.getsize(args.out) / 1024
    log("")
    log("wrote %s" % args.out)
    log("  %d systems, %d games, %.1f GB total, catalog %.1f KB" % (len(systems), total_games, total_bytes / 1e9, size_kb))
    return 0


if __name__ == "__main__":
    sys.exit(main())
