# Customer deployment on Windows

> **Easiest way:** use `Zavetra Install.zip`. Its installer does everything for one laptop: MongoDB, the backend, the
> screen, Ollama with both AI models, nightly backup. See `Guides/1 Installation Guide.docx`. The steps below are for a
> manual server install.
>
> The installer sets up these Windows services (NSSM runs all except MongoDB). They start with Windows, before sign-in,
> and restart after a crash:
>
> | Service | What | Address |
> |---|---|---|
> | `MongoDB` | database | 127.0.0.1:27017 |
> | `ZavetraOllama` | Ollama, reads supplier bills | 127.0.0.1:11534 |
> | `PharmacyBackend` | Spring Boot API | port 8080 |
> | `PharmacyUI` | the screen | port 4173 |
>
> Zavetra uses its own Ollama on port 11534 (models in `X:\Zavetra-Tools\OllamaModels`), so an Ollama app that is already
> on the laptop (port 11434) is not touched. The address and longer time limits are in
> `X:\Pharmacy\backend\config\application.properties` (`pharmacy.ai.local-bill.*`). Needs 25 GB free disk; 16 GB memory
> is recommended for photos of bills.

This guide covers a single Windows server/PC: MongoDB and the Spring Boot API run on that
machine, and IIS serves the React app to pharmacy staff over HTTPS. Ask the customer's IT
administrator to approve the machine, network access, TLS certificate, MongoDB security and
backup plan before entering real pharmacy data.

## What is needed

- A supported 64-bit Windows 10/11 Pro or Windows Server machine with a static LAN address.
- Java 17 runtime on the server. Install Maven only on the build machine.
- Ollama with `llama3.2` and `qwen2.5vl:7b` on the backend host for supplier invoice import (PDF or photo). Tesseract OCR 5 is optional.
- MongoDB 7 Community or a compatible managed MongoDB service, configured as a replica set.
  The replica set is required for transactional billing and purchase operations.
- IIS with Static Content, URL Rewrite and Application Request Routing (ARR); enable ARR
  proxying. The customer needs a valid TLS certificate for the pharmacy website.
- Node.js 18+ and npm on the build machine only; Node is not needed on the server after the
  frontend is built.
- SMS and supplier email are optional and require the customer's provider credentials.

## Build and copy the release

Use Java 17+, Maven, Node.js 18+ and npm directly. Before packaging the backend, edit
`backend/src/main/resources/application.yml` for the target installation.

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
C:\PharmaOne\frontend\index.html
C:\PharmaOne\frontend\assets\...
```

Do not copy developer `.env` files, database files, credentials, API keys or a developer's
MongoDB data with the release. Keep MongoDB passwords out of source control and supply them
securely to the backend service.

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

The app creates the empty Main Branch only when the selected database has no branches. It does
not seed demo medicines, suppliers, batches, stock, sales or staff. On a fresh database, it
creates only the configured `admin` account with the initial password `Arthur_1`; it does not
overwrite an existing account or password. Change that password before exposing the service to
any network.

## Configure the backend

Set ordinary backend settings in `backend/src/main/resources/application.yml` before
building. For production, change the MongoDB URI and CORS origin there. Set CORS to the exact
frontend origin or use the same-origin IIS proxy. The initial account is configured there as
`admin` / `Arthur_1` and is created only once when absent. Change its password before go-live.

The backend generates its JWT signing key on first startup and stores it in MongoDB's
`application_secrets` collection. Restrict database access and protect database backups; removing
or replacing this record invalidates existing login tokens. If MongoDB authentication is enabled,
supply the authenticated URI through `SPRING_DATA_MONGODB_URI`; otherwise the URI in
`application.yml` is used.

SMTP and Twilio settings are optional and have their non-secret configuration in
`application.yml`. Supply actual provider passwords/API tokens through the backend service's
protected environment instead of committing credentials.

SMS and SMTP are not required for billing or inventory.

Supplier invoice import (PDF or photo) runs on local Ollama on the backend host; nothing is sent to a cloud service. Install Ollama and run `ollama pull llama3.2` (digital PDFs) and `ollama pull qwen2.5vl:7b` (scans and photos). The address and models are set under `pharmacy.ai.local-bill` in `application.yml`; `OLLAMA_BASE_URL` overrides the address.

Tesseract 5 is optional: it fills missing batch/HSN values on scans. Set `pharmacy.ocr.tesseract-command` to its full path if it is not on `PATH`. Files up to 15 MB and 6 PDF pages are accepted. A user must check every value against the original before importing. Test with non-production invoices first.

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

### Ollama as a Windows service (manual install)

The normal Ollama app starts only after a user signs in. To run it always, unzip `ollama-windows-amd64.zip`
(from the Ollama releases page) and create a service in an administrator PowerShell:

```powershell
nssm install ZavetraOllama C:\Zavetra-Tools\Ollama\ollama.exe serve
nssm set ZavetraOllama AppEnvironmentExtra OLLAMA_HOST=127.0.0.1:11534 OLLAMA_MODELS=C:\Zavetra-Tools\OllamaModels
nssm set ZavetraOllama Start SERVICE_AUTO_START
nssm set ZavetraOllama AppExit Default Restart
Start-Service ZavetraOllama
$env:OLLAMA_HOST = "127.0.0.1:11534"
C:\Zavetra-Tools\Ollama\ollama.exe pull llama3.2
C:\Zavetra-Tools\Ollama\ollama.exe pull qwen2.5vl:7b
```

Then set `OLLAMA_BASE_URL=http://127.0.0.1:11534` for the backend service.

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
uses HTTPS, and `app.cors-origin` in `application.yml` must equal the frontend's origin (or
be a comma-separated list of allowed frontend origins). Do not keep development origins in
the production allowlist. Prefer IIS proxying;
when the backend address changes, update the upstream URL in `web.config` and leave the
frontend base URL as `/api/v1`.

Allow only HTTPS (normally port 443) from approved staff networks in Windows Defender
Firewall. Do not allow inbound MongoDB 27017 or backend 8080 from staff PCs or the internet.

## First-start and acceptance checks

1. Confirm the MongoDB service is running and `rs.status()` reports a primary.
2. Start the backend service. Check its logs/Event Viewer for a successful MongoDB connection
   and no startup errors.
3. Sign in as `admin` with the initial password `Arthur_1`; configure the pharmacy profile,
   licensed pharmacist and staff accounts. Change the initial password before go-live.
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

- Deploy the jar and frontend as one versioned release. Preserve MongoDB's `dbPath`; keep the
  previous application release available for rollback.
- Monitor free disk space, MongoDB/service health, logs, backup completion and certificate
  expiry. Define who may access the Windows host, database and backups.
- Have the customer's IT/pharmacist confirm local requirements for licensing, register
  formats, retention, privacy, security and disaster recovery before live billing.

This is a deployment checklist, not a security certification. The customer's IT team should
review Windows hardening, MongoDB authentication, firewall rules, TLS and backup recovery.
