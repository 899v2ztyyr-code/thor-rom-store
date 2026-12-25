#!/usr/bin/env python3
"""
cia_sync.py - keeps Azahar Plus in step with a folder of CIA files.

Each run it:
  1. writes every CIA in your CIA folder to cia_found.txt
  2. checks them against cia_installed.txt, your Azahar Plus games folder,
     and anything you installed earlier with "Install CIA"
  3. copies the missing ones into the Azahar Plus games folder, where
     Azahar Plus picks them up by itself, and adds them to cia_installed.txt

It never changes or deletes your original files unless you use --move.

  python cia_sync.py            run it (asks for your folders the first time)
  python cia_sync.py --list     show what it would do, without copying anything
  python cia_sync.py --move     move the files instead of copying, to save space
  python cia_sync.py --setup    choose the folders again

For setting it up from a PC, without any questions:
  python cia_sync.py --find             print the folders that hold games, then stop
  python cia_sync.py --folders FILE     take the folders from a text file with lines
                                        cia=..., games=... and (optional) azahar=...
"""

import argparse
import json
import os
import re
import shutil
import struct
import sys
import time
from pathlib import Path

CONFIG = Path.home() / ".cia_sync.json"
INTERNAL = Path("/storage/emulated/0")
CIA_EXT = {".cia", ".zcia"}
GAME_EXT = {".cia", ".zcia", ".3ds", ".cci", ".zcci", ".cxi", ".zcxi", ".3dsx", ".z3dsx"}
GAMES_DEPTH = 2          # Azahar Plus looks this many subfolders deep
TMP_PREFIX = ".cia_sync_"  # Azahar Plus ignores names that start with a dot
SPARE = 200 * 1024 * 1024  # always leave this much space free
KINDS = {0x00040000: "Game", 0x00040002: "Demo", 0x0004000E: "Update",
         0x0004008C: "DLC", 0x00048004: "DSiWare"}


class BadFile(Exception):
    """A file that isn't a complete CIA."""


# ---------- reading CIA files (headers only) ----------

def align(n):
    return (n + 63) & ~63


def parse_tmd(data):
    """Return (title id, version) from a title metadata block."""
    if len(data) < 4:
        raise BadFile("title info is missing")
    sig = struct.unpack(">I", data[:4])[0]
    start = {0x10000: 0x240, 0x10003: 0x240, 0x10001: 0x140,
             0x10004: 0x140, 0x10002: 0x80, 0x10005: 0x80}.get(sig)
    if start is None or len(data) < start + 0xA0:
        raise BadFile("title info can't be read")
    title_id = struct.unpack(">Q", data[start + 0x4C:start + 0x54])[0]
    version = struct.unpack(">H", data[start + 0x9C:start + 0x9E])[0]
    return title_id, version


def read_title_name(f, offset, size):
    """Return the game's name, if the CIA includes one."""
    if size < 0x400 + 0x2008:
        return ""
    f.seek(offset + 0x400)
    smdh = f.read(0x2008)
    if smdh[:4] != b"SMDH":
        return ""
    for language in (1, 0, 2, 3, 4, 5):  # English first
        at = 8 + language * 0x200
        text = smdh[at:at + 0x80].decode("utf-16-le", "ignore").split("\0")[0]
        text = " ".join(text.split())
        if text:
            return text
    return ""


def read_cia(path):
    """Read one file's details. Raises BadFile if it's damaged or incomplete."""
    size = path.stat().st_size
    if path.suffix.lower() == ".zcia":  # compressed, so go by file name
        with open(path, "rb") as f:
            if f.read(4) != b"Z3DS":
                raise BadFile("not a real .zcia file")
        return {"id": "zcia:" + path.stem.lower().replace("|", "/"), "version": 0, "kind": "Compressed",
                "name": path.stem, "size": size, "path": path}
    with open(path, "rb") as f:
        head = f.read(0x20)
        if len(head) < 0x20:
            raise BadFile("file is empty or cut off")
        header, _, _, cert, ticket, tmd, meta, content = struct.unpack("<IHHIIIIQ", head)
        if header != 0x2020 or not 0 < tmd < 0x1000000:
            raise BadFile("not a CIA file")
        tmd_at = align(header) + align(cert) + align(ticket)
        content_at = tmd_at + align(tmd)
        if size < content_at + content:
            done = 100 * size // (content_at + content)
            raise BadFile(f"incomplete, only {done}% is there")
        f.seek(tmd_at)
        title_id, version = parse_tmd(f.read(tmd))
        name = read_title_name(f, content_at + align(content), meta)
    return {"id": f"{title_id:016X}", "version": version,
            "kind": KINDS.get(title_id >> 32, "Other"),
            "name": name or path.stem, "size": size, "path": path}


# ---------- finding files ----------

def walk(root, exts, depth=8, skip=None):
    """Yield matching files, ignoring hidden ones and Android's own folder."""
    root = Path(root)
    for here, dirs, files in os.walk(root, onerror=lambda e: None):
        here = Path(here)
        level = len(here.relative_to(root).parts)
        dirs[:] = sorted(d for d in dirs if level < depth and not d.startswith(".")
                         and not (level == 0 and d == "Android")
                         and (skip is None or (here / d).resolve() != skip))
        for name in sorted(files):
            if not name.startswith(".") and Path(name).suffix.lower() in exts:
                yield here / name


def storage_roots():
    """Internal storage plus any SD card. Android won't let apps list /storage."""
    roots = [INTERNAL]
    try:
        with open("/proc/mounts") as f:
            roots += [Path(p) for p in re.findall(r" (/storage/[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}) ",
                                                  f.read())]
    except OSError:
        pass
    for link in sorted((Path.home() / "storage").glob("external-*")):
        found = re.match(r"/storage/[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}", str(link.resolve()))
        if found:
            roots.append(Path(found.group()))
    return [r for r in dict.fromkeys(roots) if r.is_dir()]


def installed_in_azahar(user_dir):
    """Yield (title id, version) for titles added with Azahar's Install CIA."""
    if not user_dir:
        return
    for tmd in Path(user_dir).glob("sdmc/Nintendo 3DS/*/*/title/*/*/content/*.tmd"):
        try:
            title_id, version = parse_tmd(tmd.read_bytes())
            yield f"{title_id:016X}", version
        except (BadFile, OSError):
            continue


# ---------- first-time setup ----------

def can_write(folder):
    probe = Path(folder) / (TMP_PREFIX + "test")
    try:
        probe.write_text("ok")
        probe.unlink()
        return True
    except OSError:
        return False


def choose(question, options):
    print(f"\n{question}")
    for i, (folder, note) in enumerate(options, 1):
        print(f"  {i}) {folder}  ({note})")
    print("Type a number, or type the full folder path.")
    while True:
        answer = input("> ").strip().strip("'\"")
        if answer.isdigit() and 1 <= int(answer) <= len(options):
            folder = Path(options[int(answer) - 1][0])
        elif answer:
            folder = Path(answer).expanduser()
        else:
            continue
        if not folder.is_dir():
            print("That folder doesn't exist. Try again.")
        elif not can_write(folder):
            print("I can't write to that folder. Turn on 'All files access' for Termux "
                  "in Android's settings, or pick another folder.")
        else:
            return folder.resolve()


def search_storage():
    """Return folders with CIA files, folders with any games, and Azahar data folders."""
    roots = storage_roots()
    if not any(os.access(r, os.R_OK) for r in roots):
        sys.exit("I can't read your storage yet. Run: termux-setup-storage\n"
                 "Then turn on 'All files access' for Termux in Android's settings.")
    print("Looking for games. This can take a minute...", flush=True)
    cia, games, users = {}, {}, []
    for root in roots:
        for f in walk(root, GAME_EXT, depth=6):
            games[f.parent] = games.get(f.parent, 0) + 1
            if f.suffix.lower() in CIA_EXT:
                cia[f.parent] = cia.get(f.parent, 0) + 1
        for pattern in ("sdmc", "*/sdmc", "*/*/sdmc", "*/*/*/sdmc"):
            users += [p.parent for p in root.glob(pattern) if (p / "Nintendo 3DS").is_dir()]

    def ranked(found, what):
        return [(k, f"{v} {what}") for k, v in sorted(found.items(), key=lambda x: -x[1])]

    return ranked(cia, "CIA files"), ranked(games, "game files"), list(dict.fromkeys(users))


def save_config(source, target, user):
    config = {"cia_folder": str(source), "games_folder": str(target),
              "azahar_folder": str(user) if user else ""}
    CONFIG.write_text(json.dumps(config, indent=2))
    return config


def show_folders():
    cia, games, users = search_storage()
    for title, rows in (("Folders with CIA files", cia), ("Folders with any games", games),
                        ("Azahar data folders", [(u, "has installed games") for u in users])):
        print(f"\n{title}:")
        for folder, what in rows:
            print(f"  {folder}  ({what})")
        if not rows:
            print("  none found")


def folders_from_file(path):
    """Set the folders from a text file, checking each one first."""
    given = {}
    for line in Path(path).read_text(encoding="utf-8-sig").splitlines():
        key, sep, value = line.partition("=")
        if sep and value.strip():
            given[key.strip().lower()] = Path(value.strip())
    for key in ("cia", "games"):
        if key not in given:
            sys.exit(f"{path} needs a line starting {key}=")
        if not given[key].is_dir():
            sys.exit(f"The {key} folder doesn't exist: {given[key]}")
        if not can_write(given[key]):
            sys.exit(f"Can't write to the {key} folder: {given[key]}\n"
                     "Termux needs 'All files access'.")
    if "azahar" in given and not (given["azahar"] / "sdmc").is_dir():
        sys.exit(f"That isn't an Azahar data folder (no sdmc inside): {given['azahar']}")
    print("Folders saved.")
    return save_config(given["cia"].resolve(), given["games"].resolve(), given.get("azahar"))


def setup():
    cia, games, users = search_storage()
    source = choose("Which folder do your CIA files go into?", cia[:9])
    target = choose("Which folder is set as the games folder in Azahar Plus?", games[:9])
    user = None
    if len(users) == 1:
        user = users[0]
        print(f"\nFound Azahar's own data folder: {user}")
    elif users:
        user = choose("Which one is Azahar Plus's data folder?",
                      [(u, "has installed games") for u in users])
    config = save_config(source, target, user)
    print("\nSaved. Run with --setup if you want to change these.")
    return config


# ---------- the lists ----------

def load_installed(path):
    """Read cia_installed.txt as {title id: version}."""
    known = {}
    if path.exists():
        for line in path.read_text(encoding="utf-8").splitlines():
            parts = [p.strip() for p in line.split("|")]
            if line.startswith("#") or len(parts) < 2 or not parts[0]:
                continue
            version = int(parts[1]) if parts[1].isdigit() else 0
            known[parts[0]] = max(version, known.get(parts[0], 0))
    return known


def add_installed(path, title_id, version, kind, name, how):
    new = not path.exists()
    with open(path, "a", encoding="utf-8") as f:
        if new:
            f.write("# Games already in Azahar Plus. Delete a line (and the game itself)\n"
                    "# to have it installed again next time.\n"
                    "# title id | version | type | name | how it got here | date\n")
        f.write(f"{title_id} | {version} | {kind} | {name.replace('|', '/')} | {how} | "
                f"{time.strftime('%Y-%m-%d %H:%M')}\n")
        f.flush()
        os.fsync(f.fileno())


# ---------- copying ----------

def free_name(folder, path):
    """A safe name with a lowercase extension, which Azahar Plus needs."""
    stem = re.sub(r'[<>:"/\\|?*\x00-\x1f]', "_", path.stem).strip(" .") or "game"
    ext = path.suffix.lower()
    target, n = folder / (stem + ext), 2
    while target.exists():
        target, n = folder / f"{stem} ({n}){ext}", n + 1
    return target


def put_in_games(item, folder, move):
    source, target = item["path"], free_name(folder, item["path"])
    if move:
        try:
            os.rename(source, target)  # instant when it's the same storage
            return target
        except OSError:
            pass
    if shutil.disk_usage(folder).free < item["size"] + SPARE:
        raise OSError("not enough free space")
    part = folder / f"{TMP_PREFIX}{target.name}.part"
    try:
        done, shown = 0, -1
        with open(source, "rb") as src, open(part, "wb") as dst:
            while chunk := src.read(4 * 1024 * 1024):
                dst.write(chunk)
                done += len(chunk)
                percent = 100 * done // max(item["size"], 1)
                if percent != shown and sys.stdout.isatty():
                    print(f"\r    {percent}%", end="", flush=True)
                    shown = percent
            dst.flush()
            os.fsync(dst.fileno())
        if sys.stdout.isatty():
            print("\r         \r", end="")
        if part.stat().st_size != item["size"]:
            raise OSError("the copy came out the wrong size")
        os.rename(part, target)
    finally:
        if part.exists():
            part.unlink()
    if move:
        source.unlink()
    return target


# ---------- main ----------

def main():
    ap = argparse.ArgumentParser(description="Add new CIA files to Azahar Plus.")
    ap.add_argument("--list", action="store_true", help="show what would happen, copy nothing")
    ap.add_argument("--move", action="store_true", help="move files instead of copying them")
    ap.add_argument("--setup", action="store_true", help="choose the folders again")
    ap.add_argument("--find", action="store_true", help="print folders that hold games")
    ap.add_argument("--folders", metavar="FILE", help="read the folders from a text file")
    args = ap.parse_args()

    if args.find:
        show_folders()
        return 0
    if args.folders:
        config = folders_from_file(args.folders)
    elif args.setup or not CONFIG.exists():
        config = setup()
    else:
        config = json.loads(CONFIG.read_text())
    source, target = Path(config["cia_folder"]), Path(config["games_folder"])
    for folder in (source, target):
        if not folder.is_dir():
            sys.exit(f"Can't find {folder}. Is the SD card in? If it moved, run with --setup.")
    source, target = source.resolve(), target.resolve()

    # If Azahar Plus already looks inside the CIA folder, there's nothing to copy.
    already_seen = source == target or target in source.parents
    found_list, installed_list = source / "cia_found.txt", source / "cia_installed.txt"

    # 1. List every CIA in the folder.
    items, bad = [], []
    for path in walk(source, CIA_EXT, skip=None if already_seen else target):
        try:
            items.append(read_cia(path))
        except (BadFile, OSError) as e:
            bad.append((path, str(e)))
    with open(found_list, "w", encoding="utf-8") as f:
        f.write(f"# CIA files in {source} on {time.strftime('%Y-%m-%d %H:%M')}\n"
                "# title id | version | type | name | file\n")
        for i in items:
            f.write(f"{i['id']} | {i['version']} | {i['kind']} | "
                    f"{i['name'].replace('|', '/')} | {i['path'].relative_to(source)}\n")
        for path, why in bad:
            f.write(f"# PROBLEM: {path.relative_to(source)} - {why}\n")

    # 2. Work out what's already installed, and add anything the list is missing.
    known = load_installed(installed_list)

    def note(title_id, version, kind, name, how):
        if title_id not in known:
            known[title_id] = version
            if not args.list:
                add_installed(installed_list, title_id, version, kind, name, how)

    names = {i["id"]: i["name"] for i in items}
    for title_id, version in installed_in_azahar(config.get("azahar_folder")):
        kind = KINDS.get(int(title_id, 16) >> 32)
        if kind:  # leaves out system files
            note(title_id, version, kind, names.get(title_id, "(already installed)"),
                 "Install CIA")
    for path in walk(target, CIA_EXT, depth=GAMES_DEPTH):
        try:
            i = read_cia(path)
            note(i["id"], i["version"], i["kind"], i["name"], "in games folder")
        except (BadFile, OSError):
            continue

    # 3. Add what's missing.
    added, failed, have, differ = 0, 0, 0, []
    for i in items:
        if i["id"] in known:
            have += 1
            if i["version"] > known[i["id"]]:
                differ.append(i)
            continue
        if already_seen:  # only files too deep for Azahar Plus get here
            continue
        size = f"{i['size'] / 1024 ** 2:,.0f} MB"
        if args.list:
            print(f"  would add: {i['name']} [{i['kind']}, {size}]")
        else:
            print(f"  adding: {i['name']} [{i['kind']}, {size}]")
            try:
                put_in_games(i, target, args.move)
                add_installed(installed_list, i["id"], i["version"], i["kind"], i["name"],
                              "added by cia_sync")
            except OSError as e:
                print(f"    didn't work: {e.strerror or e}")
                failed += 1
                continue
        known[i["id"]] = i["version"]
        added += 1

    # 4. Report.
    print(f"\n{len(items)} CIA files found, {have} already in Azahar Plus, "
          f"{added} {'to add' if args.list else 'added'}"
          + (f", {failed} failed" if failed else "") + ".")
    for i in differ:
        print(f"  newer version found: {i['name']} (v{i['version']}, you have "
              f"v{known[i['id']]}). Remove the old one and its line in the list to swap.")
    for path, why in bad:
        print(f"  skipped {path.name}: {why}")
    deep = [i for i in items if already_seen
            and len(i["path"].relative_to(target).parts) - 1 > GAMES_DEPTH]
    if already_seen:
        print("Your CIA folder is inside the games folder, so Azahar Plus reads it directly "
              "and nothing needs copying.")
        if deep:
            print(f"  But {len(deep)} files are more than {GAMES_DEPTH} folders deep, "
                  "where it won't look. Move those up.")
    print(f"Lists saved in {source}")
    if added and not args.list:
        print("Open Azahar Plus and pull down on the game list to refresh it.")
    return 1 if failed else 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except PermissionError as e:
        sys.exit(f"Android blocked access to {e.filename}.\nTurn on 'All files access' for "
                 "Termux in Android's settings, then try again.")
    except (KeyboardInterrupt, EOFError):
        sys.exit("\nStopped. Run it again to carry on.")
