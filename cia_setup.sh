#!/data/data/com.termux/files/usr/bin/bash
# Runs inside Termux. Everything it prints goes to cia_setup.log in Downloads,
# so it can be read from a PC with adb.
#
#   bash cia_setup.sh install   install Python and the cia-sync command
#   bash cia_setup.sh find      list the folders that hold games
#   bash cia_setup.sh folders   use the folders in cia_folders.txt, then do a dry run
#   bash cia_setup.sh sync      add the missing CIAs to Azahar Plus

DL="${CIA_DL:-/sdcard/Download}"
LOG="$DL/cia_setup.log"
APP="$HOME/cia_sync.py"

echo "Working... details are in $LOG"
exec 3>&1 > "$LOG" 2>&1 < /dev/null
echo "=== STARTED: $1 ==="

case "$1" in
  install)
    keep="-o Dpkg::Options::=--force-confold"
    if ! python --version; then
      pkg upgrade -y $keep && pkg install -y $keep python
    fi
    python --version && cp "$DL/cia_sync.py" "$APP" &&
      printf '#!%s\nexec python "%s" "$@"\n' "$PREFIX/bin/bash" "$APP" > "$PREFIX/bin/cia-sync" &&
      chmod +x "$PREFIX/bin/cia-sync" && echo "cia-sync is installed"
    ;;
  find)    python "$APP" --find ;;
  folders) python "$APP" --folders "$DL/cia_folders.txt" --list ;;
  sync)    python "$APP" ;;
  *)       echo "Use one of: install, find, folders, sync"; false ;;
esac

code=$?
echo "=== FINISHED: $1 (exit code $code) ==="
echo "Finished with exit code $code" >&3
exit $code
