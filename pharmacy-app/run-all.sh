#!/usr/bin/env bash
# Starts MongoDB (replica set), the Spring Boot backend and the React UI.
# Usage:  bash run-all.sh      (stop everything started here with Ctrl+C)
set -e
cd "$(dirname "$0")"
mkdir -p logs .mongo-data

need() { command -v "$1" >/dev/null 2>&1; }

if ! need brew; then
  echo "Homebrew is missing. Install it from https://brew.sh, then run this again."
  exit 1
fi

echo "==> Checking tools"
need node || brew install node
need mvn  || brew install maven

if /usr/libexec/java_home -v 17+ >/dev/null 2>&1; then
  export JAVA_HOME="$(/usr/libexec/java_home -v 17+)"
else
  brew install openjdk@17
  export JAVA_HOME="$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home"
fi
export PATH="$JAVA_HOME/bin:$PATH"
echo "Using Java: $(java -version 2>&1 | head -1)"

if ! need mongod; then
  brew tap mongodb/brew
  brew install mongodb-community
fi
need mongosh || brew install mongosh

echo "==> Starting MongoDB"
if ! pgrep -x mongod >/dev/null; then
  nohup mongod --replSet rs0 --dbpath "$PWD/.mongo-data" --bind_ip localhost > logs/mongo.log 2>&1 &
  sleep 6
fi
mongosh --quiet --eval "try { rs.status().ok } catch (e) { rs.initiate({_id:'rs0',members:[{_id:0,host:'localhost:27017'}]}) }" || {
  echo "MongoDB did not start. See logs/mongo.log"; tail -20 logs/mongo.log; exit 1; }

echo "==> Starting backend (first run downloads dependencies, can take a few minutes)"
(cd backend && nohup mvn -q spring-boot:run > ../logs/backend.log 2>&1 &)
BACK_PID=$(pgrep -f "spring-boot:run" | head -1 || true)
trap 'echo; echo "Stopping backend..."; pkill -f "spring-boot:run" || true' EXIT

for i in $(seq 1 90); do
  if curl -s -o /dev/null http://localhost:8080/swagger-ui.html; then echo "Backend is up: http://localhost:8080"; break; fi
  if [ "$i" = 90 ]; then echo "Backend did not start. Last log lines:"; tail -30 logs/backend.log; exit 1; fi
  sleep 3
done

echo "==> Starting UI at http://localhost:5173  (login: admin / Arthur_1)"
cd frontend
npm install
npm run dev
