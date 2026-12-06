# PharmaOne 360: React + Spring Boot + MongoDB

## Run it
1. **MongoDB (replica set, needed for transactions)**
   `docker compose up -d`
2. **Backend** (Java 17+, Maven)
   `cd backend && mvn spring-boot:run`  → http://localhost:8080 (Swagger: /swagger-ui.html)
3. **Frontend** (Node 18+)
   `cd frontend && npm install && npm run dev` → http://localhost:5173

## Demo logins (created on first start, change before real use)
| User | Password | Role |
|---|---|---|
| admin | Admin@12345 | ADMIN |
| manager | Manager@12345 | MANAGER |
| pharmacist | Pharma@12345 | PHARMACIST |
| cashier | Cashier@12345 | CASHIER |

Default seed-account details are configured in the ignored `backend/application-local.properties`
file. The backend creates configured users on startup only if their usernames are not already
assigned, and does not overwrite existing account details or passwords.

Try: sign in as **cashier**, bill "Dolo 650" (OTC). Then try "Azithral 500" (Schedule H) and
see it refused, and complete it as **pharmacist**. "Alprax 0.25" (H1) fills the H1 register.

## What is built
- JWT login with role-based access on every endpoint
- Admin-only user management with a separate account-creation page for Admin and Pharmacist accounts; pharmacy staff cannot self-register
- Medicine master (schedule, GST, HSN, units per pack, reorder level)
- Batch-wise stock, FEFO selling, expiry blocking, quarantine, audited stock adjustments
- Supplier + purchase entry (GRN) with duplicate supplier-invoice check and atomic bulk stock Excel import
- Staff stock requests can optionally include an intended patient group and age range (no patient identity)
- POS billing: MRP cap, role-based discount cap, GST-inclusive MRP split into CGST/SGST or IGST,
  financial-year invoice numbers, atomic stock deduction inside a Mongo transaction
- POS sells tablets and capsules by pack or individual unit; syrups and other non-countable forms are sold only as complete bottles/packs
- Pharmacist discounts default to 50%; Admins can set the pharmacist limit from 0% up to the 50% maximum on the **Discount limits** page
- Other non-admin staff remain capped at 30%, and Admins remain capped at 50%; pharmacists can bill within their configured limit without an approval workflow
- Optional patient type (Pediatric or Adult) and age in completed years, saved with the sale and registered patient
- Schedule H/H1/X rules: pharmacist-only, patient and doctor mandatory, H1 and X/NDPS register lines auto-created
- Invoice print, cancel with stock restored (nothing is deleted), audit log, dashboard
- Authenticated local Ollama assistant for non-clinical PharmaOne 360 workflow questions; prompts are sent to `localhost:11434` and never include pharmacy records

## Bulk supplier stock import
From **Purchases**, download the stock template and import one workbook per supplier invoice. Select the saved supplier and enter the supplier invoice number and date; the supplier ID, GSTIN, drug licence number, and email are loaded from its profile. Supplier profiles can be edited to fill in missing contact details.

Medicine names in the workbook must match exactly one active Brand Name or Generic Name in the catalogue. Add new medicines through the medicine import or medicine form first, then import their batches. The importer validates the full workbook before receiving stock; an invalid, ambiguous, or expired row rejects the complete invoice. Successful imports use the normal GRN flow, so invoice totals, batches, stock movements, inventory, and POS availability stay in sync.

## Not built yet (see the requirements MD)
Refresh tokens, 2FA, sales returns/credit notes against specific batches, purchase returns, customer ledger,
GSTR reports, report exports, file upload for prescriptions, clinical AI features, offline mode.

The local assistant uses `llama3.2:latest` by default. Start Ollama locally and install that model before
using the **Local AI assistant** page. Set `OLLAMA_MODEL` to use a different local model.

## Before going live
- Set `JWT_SECRET`, remove the seeded demo users and data (`DataSeeder`), enable TLS
- Edit your store name, GSTIN and drug licence numbers in `frontend/src/config.js`
- Have your licensed pharmacist confirm register formats and retention periods for your state
