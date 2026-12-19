@echo off
rem Restarts the pharmacy backend and UI only. The database is never touched.
net session >nul 2>&1
if %errorlevel% neq 0 (
  powershell -NoProfile -Command "Start-Process -FilePath '%~f0' -Verb RunAs"
  exit /b
)
if exist "%~dp0app\scripts\restart-app.ps1" (set "S=%~dp0app\scripts\restart-app.ps1") else (set "S=%~dp0scripts\restart-app.ps1")
powershell -NoProfile -ExecutionPolicy Bypass -File "%S%"
echo.
pause
