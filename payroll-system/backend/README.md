# Payroll system backend

The React Payroll Desk uses this Spring Boot service for employee, attendance,
salary-structure, and payroll data. Run it alongside the Medcare API; the
employee endpoints validate the existing Medcare session and require the
matching CSRF token. Onboarding and employee-document routes are limited to HR
and hospital administrator roles. The same access rules apply to profile
pictures. Doctor leave requests are tied to the signed-in doctor's payroll
employee, reviewed by HR in Payroll Desk, and approved weekdays are recorded as
paid leave. Payroll Desk reads scheduled-shift check-in/out times from Medcare.

## Doctor attendance and leave

- `GET /api/leaves/me` lists the signed-in doctor's leave requests.
- `POST /api/leaves/me` submits a dated leave request and requires the CSRF token.
- `GET /api/leaves?month=2026-11` lists requests overlapping a pay period; HR and
  hospital administrators can review them in Payroll Desk.
- `PUT /api/leaves/{id}/approve` approves a request and marks its weekdays as
  paid leave in the attendance register.
- `PUT /api/leaves/{id}/reject` rejects a pending request.
- `GET /api/attendance/shifts?month=2026-11` returns doctor shift check-in/out
  data from Medcare for authorized payroll reviewers.

Requests cannot overlap another pending or approved leave, and leave changes
are blocked once any affected payroll month has been processed. Approved
paid-leave dates are locked against manual attendance changes.

## Overtime requests and payouts

- `GET /api/overtime-requests/mine` and `POST /api/overtime-requests` let linked
  employees list and submit overtime already worked.
- Employees save or update their own bank name, account number, and IFSC with
  `GET` and CSRF-protected `PUT /api/overtime-requests/bank-details`. Bank
  details are required to submit a request and are snapshotted for that request.
- Authorized reviewers can fetch a request's payout destination on demand with
  `GET /api/overtime-requests/{id}/payout-details`. The response is not cached;
  full account details are not included in the general request-list DTO.
- `GET /api/overtime-requests` lists the review queue for HR, CRM, Finance, and
  hospital administrators.
- HR manages daily per-diem rates by Payroll employee role through
  `GET /api/overtime-settings`, `GET /api/overtime-settings/roles`, and
  `PUT /api/overtime-settings`. Employees can view their configured role rate
  with `GET /api/overtime-settings/mine`.
- Each request represents one overtime date and snapshots the employee role's
  daily allowance. `PUT /api/overtime-requests/{id}/approve` approves that
  configured amount. Separate payout is the default; `includeInPayroll` can
  opt the amount into its overtime month if that payroll has not yet been processed.
- `PUT /api/overtime-requests/{id}/reject` rejects a pending request.
- `PUT /api/overtime-requests/{id}/pay` records a completed separate payout with
  its date and optional reference. It does not initiate a bank transfer, and
  salary-included overtime cannot also be marked paid separately.

## Employee onboarding documents

The onboarding API accepts Aadhaar cards, PAN cards, previous salary slips, and
degree certificates as PDF, JPEG, or PNG files up to 8 MB each. Files are stored outside MongoDB in
employee-ID folders under:

```text
~/.payroll-system/employee-documents/{employeeId}/
```

Documents are encrypted with AES-GCM before being written. The backend creates
the encryption key at `~/.payroll-system/employee-documents.key` and restricts
both the key and document files to the current operating-system user where
POSIX permissions are supported. Keep the key file with the local installation;
documents cannot be decrypted if it is lost. Do not commit the storage folder
or key to source control.

Override the defaults with `PAYROLL_DOCUMENT_STORAGE_DIR` and
`PAYROLL_DOCUMENT_KEY_FILE`. The payroll service binds to `127.0.0.1` by
default; set `PAYROLL_SERVER_ADDRESS` only when a different bind address is
deliberately required. The Medcare session verifier defaults to
`http://localhost:7771/api` and can be changed with
`MEDCARE_AUTH_API_BASE_URL`.

The onboarding endpoints are:

- `POST /api/employees/onboard`
- `PUT /api/employees/{id}/onboard`
- `GET /api/employees/{id}/documents`
- `POST /api/employees/{id}/documents/{aadhaar|pan|salary-slip|degree}`
- `GET /api/employees/{id}/documents/{type}/download`
- `DELETE /api/employees/{id}/documents/{type}`
- `POST /api/employees/{id}/profile-picture`
- `GET /api/employees/{id}/profile-picture`

Employee IDs are assigned by this backend: doctors and consultants use
`DT-` plus six digits, nurses use `NR-` plus six digits, and other employees
use `EMP-` plus six digits. Existing employee IDs are not changed.
Optional payroll bank details include the account number, IFSC code, branch
name, and city. IFSC codes are validated and saved in uppercase.

Profile pictures accept JPEG or PNG images up to 5 MB. Their bytes and content
type are stored in the `employee_profile_pictures` MongoDB collection.
The document API stores generated filenames and metadata only; it does not
retain the client-provided filename.
