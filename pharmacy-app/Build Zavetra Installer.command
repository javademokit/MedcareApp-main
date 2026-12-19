#!/bin/bash
# Mac only. Builds the frontend, then the Spring Boot jar, then creates the 'Zavetra Install' folder and zip.
set -euo pipefail
APP="$(cd "$(dirname "$0")" && pwd)"
echo "== 1/3 Frontend build"
( cd "$APP/frontend" && npm ci && npm run build )
echo "== 2/3 Spring Boot jar (needs Java 17 + Maven)"
( cd "$APP/backend" && mvn -q clean package -DskipTests )
echo "== 3/3 Creating Zavetra Install folder and zip"
bash "$APP/installer-source/assemble.sh" "$APP/frontend/dist" "$APP/backend/target/pharmacy-backend-1.0.0.jar" "$APP/Zavetra Install"
rm -f "$APP/Zavetra Install.zip"
( cd "$APP" && zip -qr "Zavetra Install.zip" "Zavetra Install" -x "*.DS_Store" )
echo
echo "Done: $APP/Zavetra Install.zip  - send this zip. Users unzip it and run 'Install Zavetra Software'."
read -r -p "Press Enter to close."
