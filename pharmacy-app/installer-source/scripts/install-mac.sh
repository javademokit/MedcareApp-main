#!/bin/bash
# Zavetra Pharmacy installer for macOS. Safe to run again to install a new release.
set -euo pipefail
REL="$(cd "$(dirname "$0")/.." && pwd)"   # the app folder
TOP="$(dirname "$REL")"
ROOT="$HOME/Zavetra"
DB="$HOME/pharmacy-db"
BACKUP="$HOME/pharmacy-backup"
PORT=4173
UID_=$(id -u)
step() { printf '\n== %s\n' "$1"; }

step "Checking the release files"
JAR="$REL/build-jar/pharmacy-backend.jar"
UI="$REL/frontend-build"
SRV="$REL/ui-server/server.cjs"
for f in "$JAR" "$UI/index.html" "$SRV"; do
  [ -e "$f" ] || { echo "Missing $f. Run 'Build Zavetra Installer.command' on the Mac first."; exit 1; }
done

step "Checking what is already installed (only missing items are installed)"
java_ok() { local j="$1"; [ -x "$j" ] && "$j" -version 2>&1 | head -1 | grep -Eq 'version "(1[7-9]|[2-9][0-9])'; }
JAVA=""
for c in "$(command -v java 2>/dev/null || true)" /opt/homebrew/opt/openjdk@17/bin/java /usr/local/opt/openjdk@17/bin/java /Library/Java/JavaVirtualMachines/*/Contents/Home/bin/java; do
  [ -n "$c" ] && java_ok "$c" && { JAVA="$c"; break; }
done
NODE="$(command -v node 2>/dev/null || true)"
MONGOD="$(command -v mongod 2>/dev/null || true)"
MONGOSH="$(command -v mongosh 2>/dev/null || true)"
MONGO_RUNNING=0; lsof -nP -iTCP:27017 -sTCP:LISTEN >/dev/null 2>&1 && MONGO_RUNNING=1
[ -n "$JAVA" ] && echo "  Java 17+ found: $JAVA" || echo "  Java 17 missing"
[ -n "$NODE" ] && echo "  Node found: $NODE" || echo "  Node missing"
{ [ -n "$MONGOD" ] || [ "$MONGO_RUNNING" = 1 ]; } && echo "  MongoDB found" || echo "  MongoDB missing"

NEED_BREW=0
{ [ -z "$JAVA" ] || [ -z "$NODE" ] || { [ -z "$MONGOD" ] && [ "$MONGO_RUNNING" = 0 ]; } || [ -z "$MONGOSH" ]; } && NEED_BREW=1
if [ "$NEED_BREW" = 1 ]; then
  for p in /opt/homebrew/bin/brew /usr/local/bin/brew; do [ -x "$p" ] && eval "$($p shellenv)" && break; done
  if ! command -v brew >/dev/null 2>&1; then
    echo "Homebrew is not installed. Installing it now (it will ask for your Mac password)..."
    /bin/bash -c "$(curl -fsSL https://raw.githubusercontent.com/Homebrew/install/HEAD/install.sh)"
    for p in /opt/homebrew/bin/brew /usr/local/bin/brew; do [ -x "$p" ] && eval "$($p shellenv)" && break; done
  fi
  command -v brew >/dev/null 2>&1 || { echo "Homebrew install failed."; exit 1; }
  [ -z "$JAVA" ] && { brew install openjdk@17; JAVA="$(brew --prefix openjdk@17)/bin/java"; }
  [ -z "$NODE" ] && { brew install node; NODE="$(command -v node)"; }
  if [ -z "$MONGOD" ] && [ "$MONGO_RUNNING" = 0 ]; then brew tap mongodb/brew; brew install mongodb-community; MONGOD="$(command -v mongod)"; fi
  [ -z "$MONGOSH" ] && { brew install mongosh; MONGOSH="$(command -v mongosh)"; }
  command -v mongodump >/dev/null 2>&1 || brew install mongodb-database-tools || true
  [ -d "/Applications/MongoDB Compass.app" ] || brew install --cask mongodb-compass || echo "Compass could not be installed (continuing)."
fi
[ -x "$JAVA" ] && [ -x "$NODE" ] && [ -x "$MONGOSH" ] || { echo "A required program was not found."; exit 1; }
BREW="$(command -v brew >/dev/null 2>&1 && brew --prefix || echo /opt/homebrew)"

step "Stopping the old app (database stays running)"
LA="$HOME/Library/LaunchAgents"
mkdir -p "$LA" "$ROOT/backend/config" "$ROOT/frontend" "$ROOT/ui-server" "$ROOT/scripts" "$ROOT/logs" "$DB/data" "$DB/log" "$BACKUP"
for l in ui backend; do launchctl bootout "gui/$UID_/com.zavetra.$l" 2>/dev/null || true; done

MONGO_URI="mongodb://127.0.0.1:27017/pharmacy"
MS() { "$MONGOSH" --quiet 'mongodb://127.0.0.1:27017/?directConnection=true' --eval "$1" 2>/dev/null || true; }
OURS=0; launchctl print "gui/$UID_/com.zavetra.mongodb" >/dev/null 2>&1 && OURS=1
if [ "$MONGO_RUNNING" = 1 ] && [ "$OURS" = 0 ]; then
  step "MongoDB is already running here - leaving its data and settings untouched"
else
  step "Starting MongoDB with data in $DB"
  [ -n "$MONGOD" ] || { echo "mongod was not found."; exit 1; }
  cat > "$LA/com.zavetra.mongodb.plist" <<P
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>Label</key><string>com.zavetra.mongodb</string>
<key>ProgramArguments</key><array>
<string>$MONGOD</string><string>--dbpath</string><string>$DB/data</string>
<string>--logpath</string><string>$DB/log/mongod.log</string><string>--logappend</string>
<string>--bind_ip</string><string>127.0.0.1</string><string>--port</string><string>27017</string></array>
<key>RunAtLoad</key><true/><key>KeepAlive</key><true/>
</dict></plist>
P
  [ "$OURS" = 1 ] || launchctl bootstrap "gui/$UID_" "$LA/com.zavetra.mongodb.plist"
  for i in $(seq 1 40); do [ "$(MS 'db.adminCommand({ping:1}).ok' | tail -1)" = "1" ] && break; sleep 2; done
  echo "  MongoDB is running."
fi

step "Installing the app into $ROOT"
cp "$JAR" "$ROOT/backend/pharmacy-backend.jar"
rm -rf "$ROOT/frontend"; mkdir -p "$ROOT/frontend"; cp -R "$UI/." "$ROOT/frontend/"
cp "$SRV" "$ROOT/ui-server/server.cjs"
cp "$REL/scripts/restart-mac.sh" "$REL/scripts/backup-mac.sh" "$ROOT/scripts/"
cp "$TOP/Restart Zavetra.command" "$TOP/Backup Database.command" "$ROOT/"
chmod +x "$ROOT/scripts/"*.sh "$ROOT/"*.command
PROPS="$ROOT/backend/config/application.properties"
if [ ! -f "$PROPS" ]; then
cat > "$PROPS" <<P
# Local overrides for this Mac (kept when a new release is installed).
spring.data.mongodb.uri=$MONGO_URI
server.address=127.0.0.1
server.port=8080
app.cors-origin=http://localhost:$PORT,http://127.0.0.1:$PORT
P
fi

step "Creating background services (start at login, restart if they stop)"
cat > "$LA/com.zavetra.backend.plist" <<P
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>Label</key><string>com.zavetra.backend</string>
<key>ProgramArguments</key><array><string>$JAVA</string><string>-Xms256m</string><string>-Xmx1024m</string><string>-Dfile.encoding=UTF-8</string><string>-jar</string><string>$ROOT/backend/pharmacy-backend.jar</string></array>
<key>WorkingDirectory</key><string>$ROOT/backend</string>
<key>StandardOutPath</key><string>$ROOT/logs/backend.out.log</string>
<key>StandardErrorPath</key><string>$ROOT/logs/backend.err.log</string>
<key>RunAtLoad</key><true/><key>KeepAlive</key><true/><key>ThrottleInterval</key><integer>10</integer>
</dict></plist>
P
cat > "$LA/com.zavetra.ui.plist" <<P
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>Label</key><string>com.zavetra.ui</string>
<key>ProgramArguments</key><array><string>$NODE</string><string>$ROOT/ui-server/server.cjs</string></array>
<key>EnvironmentVariables</key><dict><key>PORT</key><string>$PORT</string><key>API_PORT</key><string>8080</string><key>FRONTEND_DIR</key><string>$ROOT/frontend</string></dict>
<key>StandardOutPath</key><string>$ROOT/logs/ui.out.log</string>
<key>StandardErrorPath</key><string>$ROOT/logs/ui.err.log</string>
<key>RunAtLoad</key><true/><key>KeepAlive</key><true/>
</dict></plist>
P
cat > "$LA/com.zavetra.backup.plist" <<P
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>Label</key><string>com.zavetra.backup</string>
<key>ProgramArguments</key><array><string>/bin/bash</string><string>$ROOT/scripts/backup-mac.sh</string></array>
<key>EnvironmentVariables</key><dict><key>PATH</key><string>$BREW/bin:/usr/bin:/bin</string></dict>
<key>StartCalendarInterval</key><dict><key>Hour</key><integer>2</integer><key>Minute</key><integer>0</integer></dict>
</dict></plist>
P
launchctl bootout "gui/$UID_/com.zavetra.backup" 2>/dev/null || true
for l in backend ui backup; do launchctl bootstrap "gui/$UID_" "$LA/com.zavetra.$l.plist"; done

wait_url() { for i in $(seq 1 "$2"); do curl -fs -o /dev/null "$1" && { echo "  $3 is up."; return 0; }; sleep 2; done; echo "$3 did not start. See $ROOT/logs"; exit 1; }
wait_url "http://127.0.0.1:8080/api/v1/license/status" 90 "Backend"
wait_url "http://127.0.0.1:$PORT/" 20 "UI"

printf '[InternetShortcut]\nURL=http://localhost:%s\n' "$PORT" > "$HOME/Desktop/Zavetra Pharmacy.url" 2>/dev/null || true
cp "$ROOT/Restart Zavetra.command" "$HOME/Desktop/Restart Zavetra.command" 2>/dev/null || true
cp "$ROOT/Backup Database.command" "$HOME/Desktop/Backup Zavetra Database.command" 2>/dev/null || true

echo
echo "Installation complete."
echo "  Open the app:     http://localhost:$PORT"
echo "  Restart app only: Restart Zavetra (Desktop). The database is not restarted."
echo "  Database folder:  $DB/data"
echo "  Compass:          mongodb://127.0.0.1:27017/pharmacy"
echo "  Nightly backup:   $BACKUP (2:00 AM, last 14 days)"
open "http://localhost:$PORT" 2>/dev/null || true
