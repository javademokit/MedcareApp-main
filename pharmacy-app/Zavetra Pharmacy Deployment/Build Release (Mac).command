#!/bin/bash
# Mac only. Step 1: frontend build. Step 2: Spring Boot jar. Then copy this whole folder to the Windows laptop.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
APP="$(dirname "$HERE")"
echo "== 1/2 Frontend build"
( cd "$APP/frontend" && npm ci && npm run build )
rm -rf "$HERE/frontend-build"; mkdir -p "$HERE/frontend-build"
cp -R "$APP/frontend/dist/." "$HERE/frontend-build/"
rm -rf "$HERE/frontend-build/company-site" "$HERE/frontend-build/sai-site" "$HERE/frontend-build/test-invoices"
echo "== 2/2 Spring Boot jar (needs Java 17 + Maven)"
( cd "$APP/backend" && mvn -q clean package -DskipTests )
mkdir -p "$HERE/build-jar"
cp "$APP/backend/target/pharmacy-backend-1.0.0.jar" "$HERE/build-jar/pharmacy-backend.jar"
echo
echo "Done. Copy the folder '$(basename "$HERE")' to the Windows laptop and double-click 'Install Zavetra Software.bat'."
read -r -p "Press Enter to close."
