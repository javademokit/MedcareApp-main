#!/bin/bash
# Double-click in Finder to start Medora AI (backend on :8081, website on :5174).
# Uses the built-in H2 database - no PostgreSQL needed.
cd "$(dirname "$0")" || exit 1
ROOT="$PWD"
pause() { echo; read -r -p "Press Enter to close..." _; }

echo "=== Medora AI starter ==="

# Java 21+
if /usr/libexec/java_home -v 21+ >/dev/null 2>&1; then
  export JAVA_HOME="$(/usr/libexec/java_home -v 21+)"
  export PATH="$JAVA_HOME/bin:$PATH"
else
  echo "Java 21 is not installed. Install it with:  brew install openjdk@21"; pause; exit 1
fi
command -v node >/dev/null || { echo "Node.js is not installed. Install it with:  brew install node"; pause; exit 1; }

# Ollama (local AI) - start it if it is not running, then make sure the models are there
if command -v ollama >/dev/null; then
  if ! curl -s http://localhost:11434/api/tags >/dev/null 2>&1; then
    echo "Starting Ollama..."
    (ollama serve > "$ROOT/ollama.log" 2>&1 &)
    sleep 4
  fi
  ollama list 2>/dev/null | grep -q "^llama3.2" || { echo "Downloading llama3.2 (about 2 GB, one time)..."; ollama pull llama3.2; }
  ollama list 2>/dev/null | grep -q "^qwen2.5vl" || { echo "Downloading qwen2.5vl:7b for bill photos (about 6 GB, one time)..."; ollama pull qwen2.5vl:7b; }
else
  echo "WARNING: Ollama not found - the AI answers will not work. Install from https://ollama.com"
fi

# Website (Vite) in the background
cd "$ROOT/frontend" || exit 1
if [ ! -d node_modules ]; then echo "Installing website packages (one time)..."; npm install || { pause; exit 1; }; fi
npm run dev > "$ROOT/frontend-dev.log" 2>&1 &
VITE_PID=$!
trap 'kill $VITE_PID 2>/dev/null' EXIT
cd "$ROOT"
( sleep 6; open "http://localhost:5174" ) &

# Backend (foreground). Stop everything with Ctrl+C or by closing this window.
mkdir -p "$HOME/medora-uploads"
chmod +x ./mvnw
echo "Starting backend on http://localhost:8081 ..."
UPLOADS_DIR="$HOME/medora-uploads" ./mvnw spring-boot:run
pause
