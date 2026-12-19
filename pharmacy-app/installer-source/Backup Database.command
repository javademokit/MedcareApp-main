#!/bin/bash
# Takes a database backup now. The app keeps running. Result: ~/pharmacy-backup
D="$(cd "$(dirname "$0")" && pwd)"
S="$D/app/scripts/backup-mac.sh"; [ -f "$S" ] || S="$D/scripts/backup-mac.sh"; [ -f "$S" ] || S="$HOME/Zavetra/scripts/backup-mac.sh"
for p in /opt/homebrew/bin /usr/local/bin; do [ -d "$p" ] && PATH="$p:$PATH"; done
if bash "$S"; then echo; echo "Backup finished. Files are in ~/pharmacy-backup"; ls -1t "$HOME/pharmacy-backup" | head -3; else echo; echo "Backup FAILED."; fi
echo; read -r -p "Press Enter to close."
