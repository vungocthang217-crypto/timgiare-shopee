#!/usr/bin/env sh
set -u

echo "=== Thiet bi ==="
if [ -r /proc/device-tree/model ]; then
  tr -d '\000' < /proc/device-tree/model
  echo
else
  echo "Khong doc duoc model tu device tree"
fi

echo "=== Kien truc ==="
uname -m

echo "=== Kernel ==="
uname -a

echo "=== RAM ==="
awk '/MemTotal|MemAvailable/ {print}' /proc/meminfo

echo "=== Luu tru ==="
df -h /

echo "=== Docker ==="
if command -v docker >/dev/null 2>&1; then
  docker --version
  docker compose version 2>/dev/null || echo "Chua co Docker Compose plugin"
else
  echo "Chua cai Docker"
fi

echo "=== Danh gia kien truc ==="
case "$(uname -m)" in
  aarch64|arm64)
    echo "ARM64: phu hop voi container da chuan bi."
    ;;
  armv7l|armv6l)
    echo "ARM 32-bit: can doi base image Java, chua nen build container hien tai."
    ;;
  x86_64|amd64)
    echo "x86_64: container co the build native, nhung day khong phai kien truc TV box ARM thuong gap."
    ;;
  *)
    echo "Kien truc chua xac dinh: can kiem tra truoc khi build."
    ;;
esac
