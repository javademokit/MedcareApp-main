#!/bin/bash
# Double-click in Finder to start School AI (backend on :8081, website on :5174).
# Stop everything with Ctrl+C or by closing the window.
cd "$(dirname "$0")" || exit 1
ROOT="$PWD"
LOGS="$HOME/school-ai-logs"
mkdir -p "$LOGS"
stop() { echo; echo "$1"; echo; [ -t 0 ] && read -r -p "Press Enter to close..." _; exit 1; }
busy() { lsof -nP -iTCP:"$1" -sTCP:LISTEN >/dev/null 2>&1; }

echo "=== School AI starter ==="

# Homebrew and downloaded tools are not always on the path of a double-clicked script.
export PATH="$PATH:/opt/homebrew/bin:/usr/local/bin:$HOME/.homebrew/bin"
for d in "$HOME"/apache-maven-*/bin "$HOME"/mongodb-macos-*/bin; do [ -d "$d" ] && PATH="$PATH:$d"; done

JAVA_HOME="$(/usr/libexec/java_home -v 21 2>/dev/null || /usr/libexec/java_home -v 17+ 2>/dev/null)" || stop "Java 17 or newer is not installed. Install it with:  brew install openjdk@21"
export JAVA_HOME; export PATH="$JAVA_HOME/bin:$PATH"
command -v mvn >/dev/null || stop "Maven is not installed. Install it with:  brew install maven"
command -v npm >/dev/null || stop "Node.js is not installed. Install it with:  brew install node"
# School AI always uses 8081 and 5174. Medora AI uses them too, so an app left running there is stopped first.
# Java and Node apps are stopped at once. For any other program it asks.
free_up() {
  local pid name answer
  for pid in $(lsof -nP -t -iTCP:"$1" -sTCP:LISTEN | sort -u); do
    name="$(basename "$(ps -p "$pid" -o comm=)")"
    case "$name" in
      java|node) ;;
      *) read -r -p "Port $1 is used by $name (process $pid). Stop it? [y/N] " answer
         [ "$answer" = y ] || [ "$answer" = Y ] || stop "Port $1 is still in use by $name." ;;
    esac
    echo "Stopping $name (process $pid) on port $1..."
    kill "$pid" 2>/dev/null
  done
  for _ in $(seq 1 15); do busy "$1" || return 0; sleep 1; done
  stop "Port $1 is still in use. Close that program yourself, then start again."
}
for p in 8081 5174; do busy $p && free_up $p; done

PIDS=()
trap 'kill "${PIDS[@]}" 2>/dev/null' EXIT

# School AI has its own database on port 27018, so it never touches the pharmacy database on 27017.
DATA="$HOME/school-ai-data"
export SPRING_DATA_MONGODB_URI="mongodb://127.0.0.1:27018/zavetra_school"
if busy 27018; then
  echo "The School AI database is already running."
else
  command -v mongod >/dev/null || stop "MongoDB is not installed."
  echo "Starting the database..."
  mkdir -p "$DATA"
  mongod --dbpath "$DATA" --bind_ip 127.0.0.1 --port 27018 > "$LOGS/mongodb.log" 2>&1 &
  PIDS+=($!)
  for _ in $(seq 1 30); do busy 27018 && break; sleep 1; done
  busy 27018 || { tail -5 "$LOGS/mongodb.log"; stop "The database did not start. See $LOGS/mongodb.log"; }
fi

cd "$ROOT/frontend" || exit 1
# Packages copied from another kind of computer lack this Mac's program files, so test them.
if ! node -e "require('rollup'); require('esbuild').transformSync('1'); ['qrcode-generator', 'html2canvas', 'jspdf'].forEach((p) => require.resolve(p))" >/dev/null 2>&1; then
  echo "Installing website packages (one time)..."
  npm ci || stop "The website packages could not be installed. Check the internet connection."
fi
echo "Starting website..."
node node_modules/vite/bin/vite.js > "$LOGS/website.log" 2>&1 &
PIDS+=($!)

( for _ in $(seq 1 120); do
    if curl -s -o /dev/null http://127.0.0.1:8081/api/academics/years; then
      echo; echo "=== READY: http://localhost:5174 ==="; open "http://localhost:5174"; exit
    fi
    sleep 2
  done ) &
PIDS+=($!)

echo "Starting backend. The first start can take a few minutes..."
cd "$ROOT/backend" || exit 1
mvn spring-boot:run 2>&1 | tee "$LOGS/backend.log"
stop "The backend has stopped. The log is in $LOGS/backend.log"
