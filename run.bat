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

set "JAVAC_EXE="
for /f "delims=" %%J in ('where javac.exe 2^>nul') do if not defined JAVAC_EXE set "JAVAC_EXE=%%J"
for /d %%D in ("%ProgramFiles%\Microsoft\jdk-17*") do if not defined JAVAC_EXE if exist "%%~fD\bin\javac.exe" set "JAVAC_EXE=%%~fD\bin\javac.exe"
for /d %%D in ("%ProgramFiles%\Eclipse Adoptium\jdk-17*") do if not defined JAVAC_EXE if exist "%%~fD\bin\javac.exe" set "JAVAC_EXE=%%~fD\bin\javac.exe"
for /d %%D in ("%ProgramFiles%\Java\jdk-17*") do if not defined JAVAC_EXE if exist "%%~fD\bin\javac.exe" set "JAVAC_EXE=%%~fD\bin\javac.exe"
if not defined JAVAC_EXE (
  echo LOI: Khong tim thay Java JDK 17 hoac javac.exe.
  echo Hay chay lai install-windows.ps1 de cai du Java JDK 17.
  pause
  exit /b 1
)
for %%J in ("%JAVAC_EXE%") do set "JAVA_EXE=%%~dpJjava.exe"
if not exist "%JAVA_EXE%" set "JAVA_EXE=java.exe"

if not exist out mkdir out
"%JAVAC_EXE%" -encoding UTF-8 -d out src\main\java\vn\pricecompare\App.java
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
"%JAVA_EXE%" -cp out vn.pricecompare.App
echo.
echo Server da dung.
pause
