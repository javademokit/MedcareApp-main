#!/bin/bash
D="$(cd "$(dirname "$0")" && pwd)"
if [ -f "$D/app/scripts/restart-mac.sh" ]; then bash "$D/app/scripts/restart-mac.sh"; elif [ -f "$D/scripts/restart-mac.sh" ]; then bash "$D/scripts/restart-mac.sh"; else bash "$HOME/Zavetra/scripts/restart-mac.sh"; fi
echo
read -r -p "Press Enter to close."
