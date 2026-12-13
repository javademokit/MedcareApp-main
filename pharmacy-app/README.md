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

## Default logins

The app does not seed demo medicines, suppliers, batches, stock or staff accounts by default.
Configure an initial Admin account in the ignored `backend/application-local.properties` file.
Create a Pharmacist account under User Accounts with the pharmacist's real registration number
before dispensing prescription medicines; the app does not create a pharmacist with a fake
registration number.

Default seed-account details are configured in the ignored `backend/application-local.properties`
file. The backend creates configured users on startup only if their usernames are not already
assigned, and does not overwrite existing account details or passwords.

Import the pharmacy's actual medicine catalogue before billing. Schedule H/H1/X/NDPS medicines
require an active Pharmacist account with a real registration number. An Admin creating a
prescription-medicine bill must select an active registered Pharmacist linked to that branch.

## What is built
- JWT login with role-based access on every endpoint
- Admin-only user management with a separate account-creation page for Admin and Pharmacist accounts; pharmacy staff cannot self-register
- Medicine master (schedule, GST, HSN, units per pack, reorder level)
- Batch-wise stock, FEFO selling, expiry blocking, quarantine, audited stock adjustments
- Supplier directory and purchase entry (GRN) on separate pages, with duplicate supplier-invoice checks, stock Excel import, and reviewed Avenues Pharma PDF import
- Branch-scoped medicine ordering with review status, add/edit/remove, Excel download and supplier email
- Staff stock requests can include an intended patient group and age range (no patient identity), plus a mobile number
  for an availability SMS when Admin marks the request received
- POS billing: MRP cap, role-based discount cap, GST-inclusive MRP split into CGST/SGST or IGST,
  financial-year invoice numbers, atomic stock deduction inside a Mongo transaction
- POS supports private branch/user-specific invoice drafts: save a cart, start another invoice, then reopen and edit the draft. Drafts do not reserve stock; availability and prices are checked again at checkout.
- Admin-managed pharmacy branches in User Accounts. Branch setup and login-account creation are separate tabs.
  Each branch has its own pharmacy name, optional contact email, address, drug licence number,
  pharmacist registration number and GSTIN. Selecting a branch pre-fills the pharmacist number
  during account creation; Admin accounts display the branch number without receiving a personal
  pharmacist registration. Staff accounts are assigned to a branch and invoices snapshot that
  branch's identity. Admins can choose the active branch for operations. Existing single-branch data
  is assigned to a default Main Branch at startup.
- Branch-specific inventory, purchases, billing, invoices, patient records, registers, stock requests,
  dashboards and purchase reports. Medicine and supplier master records are shared across branches.
- POS sells tablets and capsules by pack or individual unit; syrups and other non-countable forms are sold only as complete bottles/packs
- A valid mobile number is required for every bill; customer name, address, patient type, age, and Schedule H prescriber details are optional. H1/X/NDPS bills still require patient and doctor names for statutory register entries. Registered customer details can be found by entering a mobile number.
- Pharmacist discounts default to 50%; Admins can set the pharmacist limit from 0% up to the 50% maximum on the **Discount limits** page
- Other non-admin staff remain capped at 30%, and Admins remain capped at 50%; pharmacists can bill within their configured limit without an approval workflow
- Optional patient type (Pediatric or Adult) and age in completed years, saved with the sale and registered patient
- Schedule H/H1/X/NDPS dispensing is pharmacist-only; Admins must select an active linked Pharmacist.
  Patient and doctor names are required for H1/X/NDPS register entries, which are created automatically.
- Statutory-register views filter and print H1 and X/NDPS dispensing lines generated from completed bills
- Invoice print, cancel with stock restored (nothing is deleted), audit log, dashboard
- Admin-only **Audit invoices** view: print any selection of a day's invoices with item/tax details and related audit events; the report also shows completed sales totals for that day.

## Purchases, stock import and reports
The **Suppliers** page manages supplier records, search, purchase totals, supplier invoices and their full line/payment details, and (by role) supplier creation, editing and deactivation. The **Supplier order list** page shows branch-scoped active purchase lines by supplier, including invoice and imported medicine details, with date/search filters and daily/monthly charts of received stock units. The **Purchases** page supports manual stock entry, supplier invoice imports, payment recording, purchase details, filters, voiding with stock reversal, supplier balances and daily/monthly/vendor reports. Supplier selections remain available when entering or importing purchases. Its supplier-wise sales and purchases report compares invoice totals, paid/outstanding amounts, sales bills, units sold and billed sales for a selected month or year. Catalogue actions (add/import medicines and download the medicine template) are on **Medicines**.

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

Use **Download stock template** from Purchases and select a supplier from the supplier list before choosing an `.xlsx` file in **Import stock Excel**. Invoice number and date are read from the workbook automatically; supplier metadata, when present, must match the selected supplier. One workbook represents one invoice. The preview starts after both the supplier and file are selected, and the same supplier invoice is blocked across Excel and PDF imports. Stock `Qty`, `Free Qty`, PTR and MRP are per base unit. Medicine matching uses barcode/code and normalized brand or generic name. Add an optional **Salt / Generic Name** value (the active ingredient, not the brand) to each stock row; it is saved when an unmatched medicine is created, but does not overwrite existing catalogue records. Unmatched medicines are created automatically during import using the workbook name, detected GST and pack size when available; they default to OTC, shown in the app as **Available (OTC)**, with room-temperature storage and reorder level 0. Review and set each new medicine's correct schedule on **Medicines** before dispensing; prescription rules apply after the schedule is updated. Only Admins and Managers can import workbooks that create medicine records. The whole workbook is validated before any stock is posted; invalid rows reject the invoice. Imported quantities create normal purchase, batch and stock-movement records, so the inventory and POS share the same stock.

The **Stock Import PDF** tab accepts the one-page Avenues Pharma distributor invoice scan. Select the supplier from the supplier list before choosing the PDF. The backend renders and OCRs the PDF locally using Tesseract 5; no invoice is sent to a third-party OCR service. Install Tesseract on the backend host and ensure it is on `PATH`, or set `pharmacy.ocr.tesseract-command` to its executable path. Invoice number and date are read from the PDF when available, including spaced OCR characters, with a filename fallback for the invoice number. Representative, salesman mobile and ED Order are also extracted and saved for the purchase list. OCR produces a review preview only; invoice number/date can be corrected when OCR misses them. The supplier must already exist in the supplier directory and is never created by this import. A user must review the invoice header, footer and line items, map every medicine, confirm the totals (line totals plus rounding = invoice amount; Qty and FQty must match their footer totals), then explicitly confirm before stock is written. Saved supplier-item mappings are reused on later invoices. `Qty + FQty` adds stock, month/year expiry is converted to the last day of the month, the batch keeps old and new MRP plus sale rate/effective cost/GST, and the invoice due date/amount remain in the supplier purchase balance. Supplier “Outs” balances are ignored. Only the fixed one-page Avenues layout is supported; unclear or unmatched OCR fields must be corrected in the preview.

Current import limitations: one supplier invoice per workbook, multi-invoice grouping, persisted Excel import audit batches, and downloadable row-level error reports are not implemented yet. Report exports, supplier ledger, and on-account payments are also not implemented yet.

Before deploying schema changes or testing with real pharmacy data, take a verified MongoDB backup. Existing supplier and purchase documents are not auto-corrected or deleted; invalid supplier details are reported for manual review.

## Not built yet
Refresh tokens, 2FA, sales returns/credit notes against specific batches, purchase returns, customer ledger,
GSTR reports, prescription uploads, clinical AI features, offline mode.

## Before going live
- Set `JWT_SECRET`, remove the seeded demo users and data (`DataSeeder`), enable TLS
- Review each branch's pharmacy details from the Admin **User Accounts** page before issuing bills
- Have your licensed pharmacist confirm register formats and retention periods for your state
