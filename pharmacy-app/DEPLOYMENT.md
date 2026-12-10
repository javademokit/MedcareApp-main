# Customer machine deployment

This guide describes a single-server installation: MongoDB and the Spring Boot API run on
the pharmacy server, and a web server serves the built React app to staff computers on the
same trusted network. Have the customer's IT administrator approve the host, firewall,
TLS certificate, backup location and access policy before putting real pharmacy data on it.

## What the customer machine needs

- A supported 64-bit Linux server/PC (Ubuntu LTS recommended) with a static LAN address.
- Java 17 runtime. Maven is only needed on the build machine.
- MongoDB 7 or a compatible managed MongoDB deployment, configured as a replica set;
  the replica set is required for transactional billing and purchase operations.
- Nginx (or an equivalent HTTPS reverse proxy) to serve the frontend and forward `/api/`
  requests to the backend.
- Node.js 18+ and npm on the build machine to create the frontend bundle. Node is not
  required on the customer machine when the built files are copied there.
- An Ollama installation and the configured model only if the customer wants the local
  assistant. SMS and supplier email are optional integrations and need their own provider
  accounts and credentials.

## Build release files

Build from the `pharmacy-app` directory using Java 17 and Node 18 or newer:

```sh
cd backend
mvn clean package
cd ../frontend
npm ci
npm run build
```

Transfer `backend/target/pharmacy-backend-1.0.0.jar` and the contents of
`frontend/dist/` to the customer's machine. Do not copy `.env` files, local properties,
database files, passwords, API keys or a developer's MongoDB data with the release.

## MongoDB and persistent collections

Use one stable MongoDB database name in the connection URI, and keep MongoDB's data
directory on persistent storage. For example:

```properties
spring.data.mongodb.uri=mongodb://pharma_app:<URL_ENCODED_PASSWORD>@127.0.0.1:27017/pharmaone?authSource=admin&replicaSet=rs0
```

Use a unique, strong MongoDB application-user password and percent-encode reserved
characters in the URI. Have IT create the database user with only the permissions the app
needs; do not use a MongoDB root/admin account for the application. Restrict MongoDB to
localhost or a private database network and never expose port 27017 to the internet or
staff devices. The app's `docker-compose.yml` is a local development convenience, not a
production MongoDB security configuration.

MongoDB collections and documents are persistent. The application does **not** drop the
database or recreate collections on every start. MongoDB creates a collection the first
time a document is written to it; it remains in that database after the app stops. The
application may ensure indexes at startup, and it removes two obsolete index names as a
one-time compatibility cleanup; this does not remove collections or documents.

The app's Docker Compose setup uses the named volume `mongo_data`. Normal container
restarts and `docker compose down` preserve that volume. **Never run `docker compose down
-v` on a live installation**: `-v` deletes the database volume. Keep the same MongoDB URI,
database name and data directory across restarts/upgrades. If a changed URI points at a
different database, MongoDB will correctly show a new, empty set of collections.

The app creates the standard Main Branch when the selected database has no branches.
Demo accounts and sample medicines/stock are enabled by default for development, but
should be disabled for customer deployment. Configured bootstrap accounts are created only
when their username does not already exist; the app does not replace existing passwords
or account details.

## Configure the backend

Create `backend/application-local.properties` on the customer machine, restrict its file
permissions to the service account, and do not commit or email it. Because
`application.yml` imports `./application-local.properties`, run the jar with `backend` as
its working directory (or explicitly configure Spring to load the file from its installed
path).

Example (replace every placeholder; do not use these example values as real credentials):

```properties
spring.data.mongodb.uri=mongodb://pharma_app:<URL_ENCODED_PASSWORD>@127.0.0.1:27017/pharmaone?authSource=admin&replicaSet=rs0
server.address=127.0.0.1
pharmacy.demo-data.enabled=false
app.jwt.secret=<at-least-32-random-bytes-from-a-secret-manager>
app.cors-origin=https://pharmacy.customer.example
pharmacy.state-code=29

# Bootstrap one initial administrator on the first run only.
app.default-users[0].username=pharmacy-admin
app.default-users[0].full-name=Pharmacy Administrator
app.default-users[0].password=<unique-temporary-password>
app.default-users[0].roles[0]=ADMIN
app.default-users[0].active=true
```

Generate a unique JWT secret and temporary administrator password for this installation.
Start the backend once, confirm the administrator can log in, then remove the
`app.default-users[0]...` lines and restart. The created login remains in MongoDB. Configure
future staff accounts through the Admin UI. Do not use the development fallback accounts
(`admin`, `manager`, `cashier`) or the development JWT secret in production.

Optional integrations:

```properties
# Supplier email: use the customer's approved SMTP provider and sender/app password.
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

# Optional local assistant; Ollama must run on this same machine.
app.ollama.model=llama3.2:latest
```

The assistant calls Ollama at `http://localhost:11434`; it is unavailable unless Ollama is
running on the backend host with the selected model installed. SMS and SMTP are not needed
for billing or inventory.

## Start the application

Run the backend as a restricted operating-system service account, from the `backend`
directory so that the local properties file is found:

```sh
cd /opt/pharmaone/backend
java -jar pharmacy-backend-1.0.0.jar
```

For ongoing use, configure `systemd` to start it on boot, restart on failure, and write logs
to the system journal. Keep the backend port 8080 bound to localhost or block it with the
host firewall; staff should access the app through the HTTPS reverse proxy only.

Copy the contents of `frontend/dist/` to the Nginx document root. Configure Nginx to:

- Serve static assets from that directory.
- Return `index.html` for client-side routes (for example `try_files $uri $uri/ /index.html`).
- Proxy `/api/` to `http://127.0.0.1:8080/api/` and preserve the original host and forwarded
  protocol headers.
- Terminate HTTPS with a customer-approved certificate.

Example site routing (install the TLS certificate and private key using the customer's
approved certificate process):

```nginx
server {
    listen 443 ssl;
    server_name pharmacy.customer.example;

    ssl_certificate     /etc/ssl/customer/fullchain.pem;
    ssl_certificate_key /etc/ssl/customer/private-key.pem;

    root /opt/pharmaone/frontend;
    index index.html;

    location /api/ {
        proxy_pass http://127.0.0.1:8080/api/;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-Host $host;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    }

    location / {
        try_files $uri $uri/ /index.html;
    }
}
```

Use the same HTTPS origin for `app.cors-origin`. The frontend calls `/api/v1` on its own
origin by default, so the example reverse proxy needs no browser CORS exception. All
frontend REST calls use the single `VITE_API_BASE_URL` setting in `frontend/src/api.js`.
For the recommended same-origin deployment, leave it as `/api/v1`; `frontend/.env.example`
shows the default. To connect the browser directly to a different API host/port, copy
`frontend/.env.example` to `frontend/.env.production` and change only this line:

```properties
VITE_API_BASE_URL=https://api.customer.example:8443/api/v1
```

Rebuild the frontend after changing the value; Vite embeds it into the static bundle at
build time. Direct API access requires HTTPS when the web app uses HTTPS, and the backend's
`app.cors-origin` must equal the frontend's origin. Prefer the same-origin reverse proxy
above; in that setup, change the upstream host/port in the Nginx `proxy_pass` if the backend
address changes, and keep the frontend value `/api/v1`. Open only HTTPS (normally port 443)
from approved staff networks.

## First-start and acceptance checks

1. Confirm MongoDB is healthy and its replica set is initialized before starting the API.
2. Start the API and check its logs for a successful MongoDB connection and no startup errors.
3. Sign in with the temporary administrator; configure the pharmacy profile, branch, licensed
   pharmacist and staff accounts. Replace the temporary password and remove bootstrap
   credentials from the properties file.
4. Enter the real supplier, medicine catalogue and opening stock through the app's normal
   purchase/import workflow. Do not use demo stock.
5. From a staff computer, verify HTTPS login, New bill lookup, a test bill and invoice print.
   Void the test bill and verify stock is restored; do not use real customer data for testing.
6. Confirm a backend restart retains the same accounts, branch, medicines and test data.
   Confirm the same by stopping and restarting MongoDB without deleting its data directory.
7. Test a backup and restore on a separate test database before go-live.

## Backups, upgrades and operations

- Schedule encrypted, off-machine MongoDB backups. A backup on the same disk is not enough.
- Before each release or schema/index change, take a backup and verify that it can be restored.
- For an authenticated replica-set deployment, a typical dump command is:

  ```sh
  mongodump --uri "$MONGODB_BACKUP_URI" --out "/secure-backups/pharmaone-$(date +%F)"
  ```

  Keep the URI in a protected environment/secret store, not in shell history or this guide.
  Restore only under an approved recovery procedure; test restores against a separate
  database so production data is not overwritten.
- Deploy the new jar and frontend as one versioned release. Preserve `application-local.properties`
  and the MongoDB data directory. Keep the previous application release available for rollback.
- Monitor disk space, MongoDB health, service logs, backups and certificate expiry. Define who
  can access the host, database and backup media.
- Confirm with the customer's pharmacist/IT and applicable local authority the required
  licensing, statutory register formats, retention, privacy, security and disaster-recovery
  obligations before live billing.

This guide is a deployment checklist, not a security certification. Have the customer's IT
team review the final network, MongoDB authentication, host hardening, TLS and backup setup.
