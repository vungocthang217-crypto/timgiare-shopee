#!/usr/bin/env sh
set -eu

cd "$(dirname "$0")/.."

if ! command -v docker >/dev/null 2>&1; then
  echo "Chua co Docker. Hay cai Docker Engine va Docker Compose plugin tren Armbian."
  exit 1
fi

if [ ! -f .env ]; then
  cp .env.example .env
  echo "Da tao .env. Hay dien TELEGRAM_BOT_TOKEN va BOT_ACCESS_PASSWORD_SHA256 roi chay lai."
  exit 1
fi

if ! grep -Eq '^TELEGRAM_BOT_TOKEN=[^[:space:]]+' .env \
  || grep -Eq '^TELEGRAM_BOT_TOKEN=replace-' .env; then
  echo "TELEGRAM_BOT_TOKEN chua duoc cau hinh dung trong .env."
  exit 1
fi

if ! grep -Eq '^BOT_ACCESS_PASSWORD_SHA256=[[:xdigit:]]{64}$' .env; then
  echo "BOT_ACCESS_PASSWORD_SHA256 chua dung: can SHA-256 gom dung 64 ky tu hex."
  echo "Tao tren Armbian: printf %s 'MAT_KHAU_CUA_BAN' | sha256sum"
  exit 1
fi

if ! grep -Eq '^GEMINI_API_KEY=[^[:space:]]+' .env; then
  echo "Canh bao: chua co GEMINI_API_KEY, che do API chung se khong tra loi AI."
  echo "Nguoi dung van co the chon API rieng sau khi dang nhap."
fi

SHOPEE_APP_CONFIGURED=0
SHOPEE_KEY_CONFIGURED=0
if grep -Eq '^SHOPEE_AFFILIATE_APP_ID=[^[:space:]]+' .env; then
  SHOPEE_APP_CONFIGURED=1
fi
if grep -Eq '^SHOPEE_AFFILIATE_API_KEY=[^[:space:]]+' .env; then
  SHOPEE_KEY_CONFIGURED=1
fi
if [ "$SHOPEE_APP_CONFIGURED" -ne "$SHOPEE_KEY_CONFIGURED" ]; then
  echo "Canh bao: Shopee Open API can dien dong thoi AppID va API key."
  echo "Ung dung se tam dung link an_redir cho den khi cau hinh du."
elif [ "$SHOPEE_APP_CONFIGURED" -eq 0 ]; then
  echo "Thong tin: Shopee Open API chua duoc cap/cau hinh; dang dung link an_redir."
fi

chmod 600 .env
mkdir -p data secrets

docker compose build
docker compose run --rm --no-deps --user root --entrypoint sh timgiare \
  -c 'chown -R app:app /app/data /app/secrets && chmod 700 /app/data /app/secrets'
docker compose up -d
docker compose ps

APP_PORT_VALUE="$(sed -n 's/^APP_PORT=//p' .env | tail -n 1)"
APP_PORT_VALUE="${APP_PORT_VALUE:-8080}"

echo "timgiare.shope dang chay tai http://<IP-ARMBIAN>:${APP_PORT_VALUE}"
echo "Kiem tra bot: curl http://127.0.0.1:${APP_PORT_VALUE}/api/telegram/status"
echo "Mo bot, gui /start, dang nhap roi bam /skill de xem va doi nguon API."
