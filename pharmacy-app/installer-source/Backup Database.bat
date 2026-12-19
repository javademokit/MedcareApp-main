@echo off
rem Takes a database backup now. The app keeps running. Result: C:\pharmacy-backup
cd /d "%~dp0"
if exist "%~dp0app\scripts\backup-db.ps1" (set "S=%~dp0app\scripts\backup-db.ps1") else if exist "%~dp0scripts\backup-db.ps1" (set "S=%~dp0scripts\backup-db.ps1") else (set "S=C:\Pharmacy\scripts\backup-db.ps1")
powershell -NoProfile -ExecutionPolicy Bypass -File "%S%"
if %errorlevel% neq 0 (echo. & echo Backup FAILED.) else (echo. & echo Backup finished. Files are in C:\pharmacy-backup)
echo.
pause
