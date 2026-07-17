@echo off
setlocal DisableDelayedExpansion
cd /d "%~dp0"
title timgiare.shope server

if not exist .env (
  copy /y .env.example .env >nul
  echo Da tao file .env tu mau.
  echo Hay mo file .env, dien TELEGRAM_BOT_TOKEN va BOT_ACCESS_PASSWORD_SHA256.
  echo Sau khi luu file, chay lai run.bat.
  start "" notepad.exe "%CD%\.env"
  exit /b 2
)

for /f "usebackq eol=# tokens=1,* delims==" %%A in (".env") do (
  if not "%%A"=="" set "%%A=%%B"
)

if defined APP_PORT set "PORT=%APP_PORT%"
if not defined PORT set "PORT=8080"

rem .env dung chung voi Docker; doi hai duong dan Linux ve thu muc Windows cuc bo.
if /i "%BOT_USERS_FILE%"=="/app/data/bot-users.enc" set "BOT_USERS_FILE=data/bot-users.enc"
if /i "%BOT_MASTER_KEY_FILE%"=="/app/secrets/bot-master.key" set "BOT_MASTER_KEY_FILE=secrets/bot-master.key"

if not defined TELEGRAM_BOT_TOKEN echo CANH BAO: TELEGRAM_BOT_TOKEN dang trong, Telegram se khong chay.
if /i "%TELEGRAM_BOT_TOKEN%"=="replace-with-token-from-botfather" echo CANH BAO: Hay dien TELEGRAM_BOT_TOKEN that trong .env.
if not defined BOT_ACCESS_PASSWORD_SHA256 echo CANH BAO: BOT_ACCESS_PASSWORD_SHA256 dang trong.
if /i "%BOT_ACCESS_PASSWORD_SHA256%"=="replace-with-64-character-sha256-hex" echo CANH BAO: Hay dien BOT_ACCESS_PASSWORD_SHA256 that trong .env.

if not exist out mkdir out
javac -encoding UTF-8 -d out src\main\java\vn\pricecompare\App.java
if errorlevel 1 (
  echo.
  echo Khong the bien dich du an. Hay chup man hinh loi gui cho Codex.
  pause
  exit /b 1
)
echo.
if /i "%WEB_ENABLED%"=="false" (
  echo Dang chay che do Telegram-only. Website da tat.
) else (
  echo Dang mo timgiare.shope tren trinh duyet...
  start "" "http://127.0.0.1:%PORT%"
)
echo Khong dong cua so nay khi bot dang chay.
echo Nhan Ctrl+C de tat server.
echo.
java -cp out vn.pricecompare.App
echo.
echo Server da dung.
pause
