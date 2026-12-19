# Zavetra Pharmacy Deployment

Contents: `frontend-build` (React build), `build-jar` (Spring Boot jar), `ui-server`, `scripts`,
**Install Zavetra Software.bat** and **Restart Zavetra.bat**.

## On the Mac (before copying)
Double-click `Build Release (Mac).command`: it builds the frontend first, then the Spring Boot jar into `build-jar`.
The jar must exist in `build-jar\pharmacy-backend.jar` before installing.

## On a Mac
Double-click **Install Zavetra Software.command** (first time: right-click > Open if macOS blocks it). It installs via Homebrew,
stores the database in `~/pharmacy-db`, installs the app in `~/Zavetra` and starts it. Restart with **Restart Zavetra.command**.
App: http://localhost:4173. Backups: `~/pharmacy-backup`.

## On the Windows laptop
Copy this whole folder, then double-click **Install Zavetra Software.bat**. Everything else is automatic.

1. Copy this whole folder to the laptop (for example to the Desktop).
2. Double-click **Install Zavetra Software.bat** and click Yes. It needs internet the first time (winget installs Java 17, Node.js, MongoDB, MongoDB Shell, Compass, Database Tools and NSSM).
3. When it finishes, open http://localhost:4173 (desktop shortcut "Zavetra Pharmacy").

Where things go
- Database files: `C:\pharmacy-db\data` (logs in `C:\pharmacy-db\log`). Never a temp folder.
- App: `C:\Pharmacy` (jar, UI, logs in `C:\Pharmacy\logs`).
- Nightly backup at 2:00 AM: `C:\pharmacy-backup` (last 14 days kept).
- Compass: connect to `mongodb://127.0.0.1:27017/pharmacy`.

## Restart (database untouched)
Double-click **Restart Zavetra.bat** (or the desktop shortcut "Restart Zavetra Pharmacy"). It restarts only the backend and UI.

## New release
Build on the Mac with `Build Release (Mac).command`, copy the new folder over, run **Install Zavetra Software.bat** again. Data and settings are kept
(`C:\Pharmacy\backend\config\application.properties` is never overwritten).

## Settings
Edit `C:\Pharmacy\backend\config\application.properties`, then run Restart Zavetra.bat. Put the SMS key, a new admin password
and other secrets here, not in the jar. Spring Boot reads this file automatically.

## Licence
The app has a 30-day licence that starts on first run. To renew, add `app.license.expires-at=2027-02-17T23:59:00` to the
properties file and restart.

## Manual backup
Double-click **Backup Database.bat** (Windows) or **Backup Database.command** (Mac). The app keeps running.
Files go to `C:\pharmacy-backup` / `~/pharmacy-backup` (last 14 days kept on the nightly run). Installed copies are on the Desktop as "Backup Zavetra Database".
