#!/bin/bash
# Restarts the backend and UI only. MongoDB is never restarted (only started if it is stopped).
set -uo pipefail
UID_=$(id -u); LA="$HOME/Library/LaunchAgents"
for l in mongodb backend ui; do
  launchctl print "gui/$UID_/com.zavetra.$l" >/dev/null 2>&1 || launchctl bootstrap "gui/$UID_" "$LA/com.zavetra.$l.plist" 2>/dev/null || { echo "com.zavetra.$l is not installed. Run the installer first."; exit 1; }
done
echo "Restarting backend and UI..."
launchctl kickstart -k "gui/$UID_/com.zavetra.backend"
for i in $(seq 1 90); do curl -fs -o /dev/null http://127.0.0.1:8080/api/v1/license/status && break; sleep 2; done
launchctl kickstart -k "gui/$UID_/com.zavetra.ui"
for i in $(seq 1 20); do curl -fs -o /dev/null http://127.0.0.1:4173/ && { echo "Zavetra Pharmacy restarted: http://localhost:4173"; exit 0; }; sleep 2; done
echo "The UI did not come back. See ~/Zavetra/logs"; exit 1
