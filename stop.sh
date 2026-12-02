#!/usr/bin/env bash
# Backend (8080) ve frontend (5173) servislerini durdurur.
# Kullanım: ./stop.sh
set -u

killport() {
  local name="$1" port="$2" pids
  pids=$(lsof -ti tcp:"$port" -sTCP:LISTEN 2>/dev/null || true)
  if [ -z "$pids" ]; then
    echo "  $name (:$port) zaten çalışmıyor"
    return 0
  fi
  echo "  $name (:$port) -> PID" $pids "durduruluyor"
  kill $pids 2>/dev/null || true
  # Düzgün kapanması için en fazla 10 saniye beklenir
  for _ in 1 2 3 4 5 6 7 8 9 10; do
    sleep 1
    pids=$(lsof -ti tcp:"$port" -sTCP:LISTEN 2>/dev/null || true)
    [ -z "$pids" ] && return 0
  done
  echo "  $name kapanmadı, zorla sonlandırılıyor"
  kill -9 $pids 2>/dev/null || true
  sleep 1
  if lsof -ti tcp:"$port" -sTCP:LISTEN >/dev/null 2>&1; then
    echo "  HATA: $name (:$port) durdurulamadı" >&2
    return 1
  fi
}

status=0
echo "Servisler durduruluyor..."
killport Backend 8080 || status=1
killport Frontend 5173 || status=1
[ "$status" -eq 0 ] && echo "Tamamlandı."
exit "$status"
