#!/bin/bash
# Mac only: rebuilds just the jar into this folder.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
APP="$(dirname "$(dirname "$HERE")")"
( cd "$APP/backend" && mvn -q clean package -DskipTests )
cp "$APP/backend/target/pharmacy-backend-1.0.0.jar" "$HERE/pharmacy-backend.jar"
echo "Jar ready: $HERE/pharmacy-backend.jar"
read -r -p "Press Enter to close."
