# Customer deployment on Windows

This guide covers a single Windows server/PC: MongoDB and the Spring Boot API run on that
machine, and IIS serves the React app to pharmacy staff over HTTPS. Ask the customer's IT
administrator to approve the machine, network access, TLS certificate, MongoDB security and
backup plan before entering real pharmacy data.

## What is needed

- A supported 64-bit Windows 10/11 Pro or Windows Server machine with a static LAN address.
- Java 17 runtime on the server. Install Maven only on the build machine.
- Tesseract OCR 5 on the backend host if staff will use scanned supplier PDF import. PDF rendering is bundled in the backend.
- MongoDB 7 Community or a compatible managed MongoDB service, configured as a replica set.
  The replica set is required for transactional billing and purchase operations.
- IIS with Static Content, URL Rewrite and Application Request Routing (ARR); enable ARR
  proxying. The customer needs a valid TLS certificate for the pharmacy website.
- Node.js 18+ and npm on the build machine only; Node is not needed on the server after the
  frontend is built.
- SMS and supplier email are optional and require the customer's provider credentials.

## One-PC Windows install

For a single Windows PC used locally (not staff PCs on a network), run
`deploy-windows.ps1` from an elevated PowerShell window. It installs Node.js LTS,
MongoDB Community/Shell, Temurin Java 17 and NSSM with `winget`; it installs Maven only
when building from source. It configures a localhost-only, authenticated MongoDB replica
set and installs the backend and frontend as Windows services. Node.js serves the built
frontend locally; the IIS deployment below does not need Node.js on its web server.

To build from source, run the script in the `pharmacy-app` source folder. To deploy artifacts
you already built, pass the backend JAR file and the React build folder (the folder containing
`index.html`):

```powershell
.\deploy-windows.ps1 `
  -BackendJarPath "D:\releases\pharmacy-backend-1.0.0.jar" `
  -FrontendBuildPath "D:\releases\frontend-dist"
```

The React build should use `VITE_API_BASE_URL=/api/v1` (the app default); the local frontend
server proxies that path to the backend. Either mode creates a one-time Admin password and
prompts for a MongoDB administrator password. Save the MongoDB password securely; the
script does not retain it.

Example (from the extracted source folder):

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
.\deploy-windows.ps1
```

Run PowerShell as Administrator and ensure Windows `winget` is available. The first run
installs dependencies and prints the generated Admin password once. Keep it secure, sign in
at `http://127.0.0.1:4173`, then change that password.

The script refuses to alter an existing MongoDB service or a non-empty install directory.
The app and database listen only on localhost, and the website uses HTTP. This is not a
LAN/production deployment and must not be exposed to staff networks or the internet. For a
pharmacy-wide deployment, follow the IIS/TLS, service-account, backup and hardening steps
below before entering live pharmacy data. Re-running the script updates the app while
preserving the database and local application properties.

## Build and copy the release

From PowerShell in the `pharmacy-app` folder, using Java 17 and Node 18 or newer:

```powershell
Set-Location .\backend
mvn clean package
Set-Location ..\frontend
npm ci
npm run build
```

Copy `backend\target\pharmacy-backend-1.0.0.jar` and the contents of `frontend\dist\` to
the customer's machine, for example:

```text
C:\PharmaOne\backend\pharmacy-backend-1.0.0.jar
C:\PharmaOne\backend\application-local.properties
C:\PharmaOne\frontend\index.html
C:\PharmaOne\frontend\assets\...
```

Do not copy developer `.env` files, local properties, database files, credentials, API keys
or a developer's MongoDB data with the release.

## Install MongoDB and keep its data

Install MongoDB as a Windows service. Configure its `mongod.cfg` with persistent data and
log folders outside the application release directory. Keep the existing `storage.dbPath`
from the install unless IT deliberately moves and migrates it. Add/confirm the replica-set
setting, for example:

```yaml
storage:
  dbPath: C:\ProgramData\PharmaOne\MongoDB\data
systemLog:
  destination: file
  path: C:\ProgramData\PharmaOne\MongoDB\log\mongod.log
  logAppend: true
net:
  port: 27017
  bindIp: 127.0.0.1
replication:
  replSetName: rs0
```

Create these directories and grant the MongoDB Windows service account access. Do not
replace a working MongoDB config or point `dbPath` at an empty folder during an upgrade.
From an elevated PowerShell, restart the service after editing its config:

```powershell
Restart-Service MongoDB
```

Initialize the replica set only if it has not already been initialized:

```powershell
mongosh "mongodb://127.0.0.1:27017/admin" --eval 'rs.initiate({_id:"rs0",members:[{_id:0,host:"127.0.0.1:27017"}]})'
```

Wait until `rs.status()` reports a primary. Customer IT must configure MongoDB
authentication, an application-specific database user, and replica-set internal
authentication (keyfile) before go-live. Do not use the MongoDB root user for the app, and
do not expose port 27017 to staff networks or the internet. Use the resulting application
user credentials in the connection URI below.

MongoDB collections and documents are persistent. The application does **not** drop the
database or recreate collections on every start. MongoDB creates a collection the first time
a document is written; it stays in the configured database and `dbPath` after restarts.
The app may ensure indexes at startup and removes obsolete index names as compatibility
cleanup; that does not remove collections or documents.

Keep the same MongoDB URI, database name and data directory across restarts/upgrades. A
changed URI/database points the app at a different database, which will look empty. Do not
delete or replace the MongoDB `dbPath` when updating the app. If IT runs MongoDB in Docker
Desktop instead, keep its named data volume and never use `docker compose down -v` on live
data (`-v` deletes the volume).

The app creates the standard Main Branch only when the selected database has no branches.
Demo data is disabled by default, and the app does not seed demo medicines, suppliers or stock.
Configured bootstrap users are added only when their username does not already exist; existing
passwords and account details are not overwritten. In development mode, the legacy seeded
Manager and Cashier demo accounts are deactivated; invoice and audit attribution is retained.

## Configure the backend

Create `C:\PharmaOne\backend\application-local.properties` with UTF-8 encoding. Restrict
access to the Windows account running the backend, and do not commit or email the file.
`application.yml` imports `./application-local.properties`, so set the backend service's
working directory to `C:\PharmaOne\backend`.

Example (replace placeholders; do not use these example values as real credentials):

```properties
spring.data.mongodb.uri=mongodb://pharma_app:<URL_ENCODED_PASSWORD>@127.0.0.1:27017/pharmaone?authSource=admin&replicaSet=rs0
server.address=127.0.0.1
server.port=8080
pharmacy.demo-data.enabled=false
app.jwt.secret=<at-least-32-random-bytes-from-a-secret-manager>
app.cors-origin=https://pharmacy.customer.example
pharmacy.state-code=29
# Optional custom path when Tesseract is not available on PATH.
pharmacy.ocr.tesseract-command=C:\\Program Files\\Tesseract-OCR\\tesseract.exe

# Bootstrap one initial administrator on the first run only.
app.default-users[0].username=pharmacy-admin
app.default-users[0].full-name=Pharmacy Administrator
app.default-users[0].password=<unique-temporary-password>
app.default-users[0].roles[0]=ADMIN
app.default-users[0].active=true
```

Generate a unique JWT secret and temporary administrator password for this installation.
Start the backend once, confirm the admin can sign in, then remove the
`app.default-users[0]...` lines and restart. The created login remains in MongoDB. Configure
future staff accounts through the Admin UI. Do not enable development demo accounts or use the development JWT secret in production.

Optional integrations:

```properties
# Supplier email: customer's approved SMTP provider and sender/app password.
spring.mail.host=<smtp-host>
spring.mail.port=587
spring.mail.username=<sender-address>
spring.mail.password=<smtp-app-password>
spring.mail.properties.mail.smtp.auth=true
spring.mail.properties.mail.smtp.starttls.enable=true

# Availability SMS: optional Twilio credentials.
app.sms.twilio.account-sid=<account-sid>
app.sms.twilio.auth-token=<auth-token>
app.sms.twilio.from-number=<enabled-sender-number>

```

SMS and SMTP are not required for billing or inventory.

Scanned Avenues Pharma invoice import runs Tesseract locally on the backend host and does not send supplier PDFs to an OCR service. Install Tesseract 5, make it executable by the backend service account, and either add it to that account's `PATH` or set `pharmacy.ocr.tesseract-command` to the full executable path. The feature currently accepts one-page PDFs up to 15 MB. Test OCR and the manual review flow with a non-production invoice before importing live stock; OCR output is never posted until a user reviews and confirms it.

## Run the backend as a Windows service

First test from PowerShell:

```powershell
Set-Location C:\PharmaOne\backend
java -jar .\pharmacy-backend-1.0.0.jar
```

After confirming it starts cleanly, configure a Windows service using the customer's
approved service manager/service wrapper (for example, WinSW or NSSM). Set the executable
to the Java 17 `java.exe`, arguments to
`-jar C:\PharmaOne\backend\pharmacy-backend-1.0.0.jar`, and working directory to
`C:\PharmaOne\backend`. Run it as a restricted service account, enable start at boot and
restart on failure, and configure log rotation. Keep port 8080 loopback-only; staff access
should go through IIS over HTTPS.

## Configure IIS for the frontend and API

1. Install IIS Static Content, URL Rewrite and ARR. In IIS Manager, enable **Application
   Request Routing > Server Proxy Settings > Enable proxy**.
2. Create an IIS site rooted at `C:\PharmaOne\frontend`, with a binding for the customer's
   DNS name and HTTPS certificate. Copy the contents of `frontend\dist\` there.
3. The production frontend build includes `web.config` from `frontend/public/web.config`.
   Copy the contents of `frontend\dist\` to the IIS site root without removing this file.
   It proxies API requests to the local backend and sends React routes to `index.html`.
   URL Rewrite and ARR proxying must be enabled as above.

The frontend's default `VITE_API_BASE_URL=/api/v1` uses this same-origin IIS proxy. That is
the recommended configuration and requires no browser CORS exception. If connecting directly
to a different API host/port, copy `frontend\.env.example` to
`frontend\.env.production`, set the full API URL in that one place, and rebuild:

```properties
VITE_API_BASE_URL=https://api.customer.example:8443/api/v1
```

Vite embeds this value at build time. Direct API access requires HTTPS when the frontend
uses HTTPS, and `app.cors-origin` must equal the frontend's origin (or be a comma-separated
list of allowed frontend origins). Set `APP_CORS_ORIGIN` in the backend environment for
deployments that do not use `application-local.properties`. Do not keep development origins
in the production allowlist. Prefer IIS proxying;
when the backend address changes, update the upstream URL in `web.config` and leave the
frontend base URL as `/api/v1`.

Allow only HTTPS (normally port 443) from approved staff networks in Windows Defender
Firewall. Do not allow inbound MongoDB 27017 or backend 8080 from staff PCs or the internet.

## First-start and acceptance checks

1. Confirm the MongoDB service is running and `rs.status()` reports a primary.
2. Start the backend service. Check its logs/Event Viewer for a successful MongoDB connection
   and no startup errors.
3. Sign in with the temporary admin; configure the pharmacy profile, branch, licensed
   pharmacist and staff accounts. Change the temporary password and remove bootstrap
   credentials from the properties file.
4. Enter the customer's supplier, medicine catalogue and opening stock through the app's
   normal purchase/import workflow. Do not use demo stock.
5. From a separate staff PC, verify HTTPS login, Generate Invoice lookup, a test bill and invoice
   print. Void the test bill and verify stock is restored; do not use real customer data.
6. Restart the backend and MongoDB Windows services and confirm the same branch, accounts,
   medicines and test data remain.
7. Test a backup restore in a separate test database before go-live.

## Backups and upgrades

- Schedule encrypted MongoDB backups to a protected location on a different physical device
  or approved network storage. A backup on the same PC is not enough.
- Before each release or schema/index change, take a backup and test that it can be restored.
- For an authenticated replica-set deployment, run `mongodump` from PowerShell. Supply the
  URI via the customer's protected secret mechanism; do not put passwords in this guide,
  source control or shell history:

  ```powershell
  mongodump --uri $env:MONGODB_BACKUP_URI --out "D:\PharmaBackups\pharmaone-$(Get-Date -Format yyyy-MM-dd)"
  ```

- Deploy the jar and frontend as one versioned release. Preserve `application-local.properties`
  and MongoDB's `dbPath`; keep the previous application release available for rollback.
- Monitor free disk space, MongoDB/service health, logs, backup completion and certificate
  expiry. Define who may access the Windows host, database and backups.
- Have the customer's IT/pharmacist confirm local requirements for licensing, register
  formats, retention, privacy, security and disaster recovery before live billing.

This is a deployment checklist, not a security certification. The customer's IT team should
review Windows hardening, MongoDB authentication, firewall rules, TLS and backup recovery.
