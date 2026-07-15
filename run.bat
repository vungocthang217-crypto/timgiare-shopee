@echo off
setlocal
cd /d "%~dp0"
title timgiare.shope server
if not exist out mkdir out
javac -encoding UTF-8 -d out src\main\java\vn\pricecompare\App.java
if errorlevel 1 (
  echo.
  echo Khong the bien dich du an. Hay chup man hinh loi gui cho Codex.
  pause
  exit /b 1
)
echo.
echo Dang mo timgiare.shope tren trinh duyet...
start "" "http://127.0.0.1:8080"
echo Khong dong cua so nay khi dang test website.
echo Nhan Ctrl+C de tat server.
echo.
java -cp out vn.pricecompare.App
echo.
echo Server da dung.
pause
