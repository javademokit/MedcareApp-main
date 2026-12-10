# PharmaOne 360: React + Spring Boot + MongoDB

## Run it
1. **MongoDB (replica set, needed for transactions)**
   `docker compose up -d`
2. **Backend** (Java 17+, Maven)
   `cd backend && mvn spring-boot:run`  → http://localhost:8080 (Swagger: /swagger-ui.html)
3. **Frontend** (Node 18+)
   `cd frontend && npm install && npm run dev` → http://localhost:5173

For a customer-machine installation, persistent MongoDB setup, production configuration and
backup/restore steps, see [DEPLOYMENT.md](./DEPLOYMENT.md).

## Demo logins (created on first start, change before real use)
| User | Password | Role |
|---|---|---|
| admin | Admin@12345 | ADMIN |
| manager | Manager@12345 | MANAGER |
| cashier | Cashier@12345 | CASHIER |

Create a Pharmacist account under User Accounts and enter the pharmacist's real registration number
before dispensing prescription medicines. Demo seed data does not provide a pharmacist licence.

Default seed-account details are configured in the ignored `backend/application-local.properties`
file. The backend creates configured users on startup only if their usernames are not already
assigned, and does not overwrite existing account details or passwords.

Try: sign in as **cashier** and bill "Dolo 650" (OTC). Schedule H/H1/X medicines require an
active Pharmacist account with a real registration number.

## What is built
- JWT login with role-based access on every endpoint
- Admin-only user management with a separate account-creation page for Admin and Pharmacist accounts; pharmacy staff cannot self-register
- Medicine master (schedule, GST, HSN, units per pack, reorder level)
- Batch-wise stock, FEFO selling, expiry blocking, quarantine, audited stock adjustments
- Supplier directory and purchase entry (GRN) on separate pages, with duplicate supplier-invoice check and atomic bulk stock Excel import
- Branch-scoped medicine ordering with review status, add/edit/remove, Excel download and supplier email
- Staff stock requests can include an intended patient group and age range (no patient identity), plus a mobile number
  for an availability SMS when Admin marks the request received
- POS billing: MRP cap, role-based discount cap, GST-inclusive MRP split into CGST/SGST or IGST,
  financial-year invoice numbers, atomic stock deduction inside a Mongo transaction
- Admin-managed pharmacy branches in User Accounts. Branch setup and login-account creation are separate tabs.
  Each branch has its own pharmacy name, optional contact email, address, drug licence number and GSTIN;
  staff accounts are assigned to a branch and invoices snapshot that
  branch's identity. Admins can choose the active branch for operations. Existing single-branch data
  is assigned to a default Main Branch at startup.
- Branch-specific inventory, purchases, billing, invoices, patient records, registers, stock requests,
  dashboards and purchase reports. Medicine and supplier master records are shared across branches.
- POS sells tablets and capsules by pack or individual unit; syrups and other non-countable forms are sold only as complete bottles/packs
- Customer name, mobile number and address are optional for regular bills; registered customer details can be found by entering a mobile number
- Pharmacist discounts default to 50%; Admins can set the pharmacist limit from 0% up to the 50% maximum on the **Discount limits** page
- Other non-admin staff remain capped at 30%, and Admins remain capped at 50%; pharmacists can bill within their configured limit without an approval workflow
- Optional patient type (Pediatric or Adult) and age in completed years, saved with the sale and registered patient
- Schedule H/H1/X rules: pharmacist-only, patient and doctor mandatory, H1 and X/NDPS register lines auto-created
- Statutory-register views filter and print H1 and X/NDPS dispensing lines generated from completed bills
- Invoice print, cancel with stock restored (nothing is deleted), audit log, dashboard
- Authenticated local Ollama assistant for non-clinical PharmaOne 360 workflow questions; prompts are sent to `localhost:11434` and never include pharmacy records

## Purchases, stock import and reports
The **Suppliers** page manages supplier records, search, purchase totals, supplier invoices and their full line/payment details, and (by role) supplier creation, editing and deactivation. The **Purchases** page supports manual stock entry, supplier invoice imports, payment recording, purchase details, filters, voiding with stock reversal, supplier balances and daily/monthly/vendor reports. Supplier selections remain available when entering or importing purchases. Its supplier-wise sales and purchases report compares invoice totals, paid/outstanding amounts, sales bills, units sold and billed sales for a selected month or year. Catalogue actions (add/import medicines and download the medicine template) are on **Medicines**.

The **Medicine orders** page keeps a branch-specific list of requested items, supports review, edit and removal, and exports an `.xlsx` order sheet. A supplier's email address is the recipient only; sending also needs an outgoing SMTP server and a sender address. Configure `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME` and `SPRING_MAIL_PASSWORD`, or add the equivalent settings to the ignored `backend/application-local.properties` file:

```properties
spring.mail.host=<SMTP host>
spring.mail.port=587
spring.mail.username=<sender address>
spring.mail.password=<sender password or app password>
spring.mail.properties.mail.smtp.auth=true
spring.mail.properties.mail.smtp.starttls.enable=true
```

For Gmail, use an app password. The backend imports that local properties file on startup. Select an active supplier with an email address, then restart the backend after configuring SMTP.

When a staff stock request is marked received, the backend submits an availability SMS through Twilio. Configure
`TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN` and `TWILIO_FROM_NUMBER`, or add these properties to the ignored
`backend/application-local.properties` file:

```properties
app.sms.twilio.account-sid=<Twilio account SID>
app.sms.twilio.auth-token=<Twilio auth token>
app.sms.twilio.from-number=<Twilio sender number>
```

The sender must be enabled for the recipient's destination. Without all three settings, the request is still marked
received, but its SMS status shows **SMS not configured** and Admin can retry after setup. **SMS queued** means Twilio
accepted the message; carrier delivery is not confirmed by the app.

Supplier sales are attributed to the supplier recorded on each sold batch (new sales also snapshot the supplier on the sale line). Historical sales use the batch's current supplier. When stock from multiple suppliers is combined into one batch, supplier-level sales attribution cannot distinguish those stock layers. Billed sales include GST, and sales less purchases is a period comparison—not accounting profit.

Use **Download stock template** from Purchases and upload an `.xlsx` file from **Import stock Excel**. This implementation accepts one supplier invoice per workbook; select the supplier and enter the invoice number/date in the import dialog. Stock `Qty`, `Free Qty`, PTR and MRP are per base unit. Medicine matching uses barcode/code and normalized brand or generic name. Unmatched medicines are created automatically during import using the workbook name, detected GST and pack size when available; other new-record defaults are schedule H, room-temperature storage and reorder level 0. Review newly created medicines on **Medicines**. Only Admins and Managers can import workbooks that create medicine records. The whole workbook is validated before any stock is posted; invalid rows reject the invoice. Imported quantities create normal purchase, batch and stock-movement records, so the inventory and POS share the same stock.

Current import limitations: one supplier invoice per workbook, multi-invoice grouping, persisted import audit batches, and downloadable row-level error reports are not implemented yet. Report exports, supplier ledger, and on-account payments are also not implemented yet.

Before deploying schema changes or testing with real pharmacy data, take a verified MongoDB backup. Existing supplier and purchase documents are not auto-corrected or deleted; invalid supplier details are reported for manual review.

## Not built yet
Refresh tokens, 2FA, sales returns/credit notes against specific batches, purchase returns, customer ledger,
GSTR reports, prescription uploads, clinical AI features, offline mode.

The local assistant uses `llama3.2:latest` by default. Start Ollama locally and install that model before
using the **Local AI assistant** page. Set `OLLAMA_MODEL` to use a different local model.

## Before going live
- Set `JWT_SECRET`, remove the seeded demo users and data (`DataSeeder`), enable TLS
- Review each branch's pharmacy details from the Admin **User Accounts** page before issuing bills
- Have your licensed pharmacist confirm register formats and retention periods for your state
