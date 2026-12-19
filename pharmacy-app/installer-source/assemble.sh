#!/bin/bash
# usage: assemble.sh <frontend-dist-folder> <jar-file or ""> <output folder>
set -euo pipefail
SRC="$(cd "$(dirname "$0")" && pwd)"; FE="$1"; JAR="$2"; OUT="$3"
rm -rf "$OUT"; mkdir -p "$OUT/app/frontend-build" "$OUT/app/build-jar" "$OUT/app/ui-server" "$OUT/app/scripts"
cp -R "$FE/." "$OUT/app/frontend-build/"
rm -rf "$OUT/app/frontend-build/company-site" "$OUT/app/frontend-build/sai-site" "$OUT/app/frontend-build/test-invoices"
[ -n "$JAR" ] && cp "$JAR" "$OUT/app/build-jar/pharmacy-backend.jar"
cp "$SRC/ui-server/server.cjs" "$OUT/app/ui-server/"
cp "$SRC/scripts/"* "$OUT/app/scripts/"
cp "$SRC/Install Zavetra Software."* "$SRC/Restart Zavetra."* "$SRC/Backup Database."* "$SRC/README.md" "$OUT/"
mv "$OUT/README.md" "$OUT/READ ME FIRST.txt"
# Windows files need CRLF line endings
for f in "$OUT/"*.bat "$OUT/app/scripts/"*.ps1; do sed -i.bak 's/\r$//; s/$/\r/' "$f"; rm -f "$f.bak"; done
chmod +x "$OUT/"*.command "$OUT/app/scripts/"*.sh
