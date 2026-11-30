#!/usr/bin/env bash
# Backend (8080) ve frontend (5173) servislerini durdurup yeniden başlatır.
# Kullanım: ./restart.sh        (loglar: .run/backend.log, .run/frontend.log)
set -u
ROOT="$(cd "$(dirname "$0")" && pwd)"
LOGS="$ROOT/.run"
mkdir -p "$LOGS"

killport() {
  local pids
  pids=$(lsof -ti tcp:"$1" -sTCP:LISTEN 2>/dev/null || true)
  if [ -n "$pids" ]; then
    echo "  :$1 -> PID $pids durduruluyor"
    kill $pids 2>/dev/null || true
    sleep 1
    pids=$(lsof -ti tcp:"$1" -sTCP:LISTEN 2>/dev/null || true)
    [ -n "$pids" ] && kill -9 $pids 2>/dev/null || true
  fi
}

echo "[1/3] Çalışan servisler durduruluyor..."
killport 8080
killport 5173

echo "[2/3] Backend başlatılıyor..."
(cd "$ROOT/backend" && nohup mvn spring-boot:run > "$LOGS/backend.log" 2>&1 &)

echo "[3/3] Frontend başlatılıyor..."
if [ ! -d "$ROOT/frontend/node_modules" ]; then
  (cd "$ROOT/frontend" && npm install > "$LOGS/frontend.log" 2>&1)
fi
(cd "$ROOT/frontend" && nohup npm run dev >> "$LOGS/frontend.log" 2>&1 &)

echo
echo "Backend:  http://localhost:8080   (log: .run/backend.log)"
echo "Frontend: http://localhost:5173   (log: .run/frontend.log)"
