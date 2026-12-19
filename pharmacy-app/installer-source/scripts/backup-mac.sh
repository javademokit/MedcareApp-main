#!/bin/bash
set -euo pipefail
B="$HOME/pharmacy-backup"; mkdir -p "$B"
command -v mongodump >/dev/null 2>&1 || { echo "mongodump not found. Install it with: brew install mongodb-database-tools"; exit 1; }
F="$B/pharmacy-$(date +%Y%m%d-%H%M).archive.gz"
mongodump --uri="mongodb://127.0.0.1:27017/pharmacy" --archive="$F" --gzip
echo "Backup written: $F"
find "$B" -name 'pharmacy-*.archive.gz' -mtime +14 -delete
