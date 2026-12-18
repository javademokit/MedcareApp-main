#!/bin/bash
# Starts Ollama (if needed) and downloads the vision model used for supplier invoice reading.
export PATH="/opt/homebrew/bin:/usr/local/bin:$HOME/.homebrew/bin:$PATH"
if ! command -v ollama >/dev/null 2>&1; then
  echo "Ollama is not installed. Install it from https://ollama.com/download, then run this again."; read -r -p "Press Enter"; exit 1
fi
if ! curl -s http://localhost:11434/api/tags >/dev/null 2>&1; then
  echo "Starting Ollama..."; nohup ollama serve >/tmp/ollama.log 2>&1 &
  for i in $(seq 1 20); do curl -s http://localhost:11434/api/tags >/dev/null 2>&1 && break; sleep 1; done
fi
echo "Downloading qwen2.5vl:7b (about 6 GB). Please wait..."
ollama pull qwen2.5vl:7b && echo && echo "DONE. You can close this window and restart the backend."
read -r -p "Press Enter to close"
