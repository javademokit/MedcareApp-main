ZAVETRA PHARMACY - INSTALL GUIDE

1. Unzip "Zavetra Install.zip".
2. Install:
   Windows : double-click  "Install Zavetra Software.bat"   (click Yes)
   Mac     : double-click  "Install Zavetra Software.command"  (first time: right-click > Open)
3. When it finishes, open http://localhost:4173  (desktop shortcut "Zavetra Pharmacy").

The installer only installs what is missing (Java 17, Node.js, MongoDB, MongoDB Compass). If they are already on the
machine they are not touched; it just deploys the app.

Other scripts in this folder
  Restart Zavetra     restarts the app (backend + UI) only. The database is never restarted.
  Backup Database     takes a database backup now (also runs automatically every night at 2:00 AM).

Where things are
  Windows: app C:\Pharmacy | database C:\pharmacy-db\data | backups C:\pharmacy-backup
  Mac    : app ~/Zavetra   | database ~/pharmacy-db/data   | backups ~/pharmacy-backup
  Compass connection: mongodb://127.0.0.1:27017/pharmacy
  Logs: <app folder>\logs

Settings (SMS key, admin password, etc.): edit <app folder>\backend\config\application.properties, then run Restart Zavetra.
Updating: install a newer zip the same way. Data and settings are kept.

Licence: 30 days from first run. To renew, add  app.license.expires-at=2027-02-17T23:59:00  to application.properties and restart.
