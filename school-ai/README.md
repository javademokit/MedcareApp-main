# Zavetra School AI

Spring Boot + MongoDB backend (port 8081) and React frontend (port 5174).

## Run

On a Mac, double-click `Start School AI.command`. It starts a separate database (port 27018, data in `~/school-ai-data`), the backend and the website, then opens the browser. It stops any Java or Node app left running on port 8081 or 5174 first, such as Medora AI, and asks before stopping anything else. Logs are in `~/school-ai-logs`.

Or start each part yourself:

1. Start MongoDB on port 27017.
2. Backend: `cd backend && mvn spring-boot:run` (Java 17 or newer)
3. Frontend: `cd frontend && npm install && npm run dev`, then open http://localhost:5174

With no students yet, the Dashboard offers sample data. It includes published results, so every screen can be tried.
Tests: `cd backend && mvn test`

`DELETE /api/demo` clears the sample data. It also deletes every real student, bill and receipt, so never use it on live data.

## Admission flow

Enquiry, application (form fee), documents, test or interaction, offer or waitlist, admitted.

- **Admissions** shows each stage, call-back dates and free seats for the year.
- An offer needs a free seat, the minimum age and a fee setup. It holds the seat until its last date.
- **Collect and admit** creates the student, admission number, class registration, bills and first receipt together. The one-time fees must be paid at this step.
- RTE applicants pay nothing and are not tested. Missing documents are shown but never block an admission.

## Fees

1. **Fees, Fee setup**: instalment dates, transport, discounts, late fee, and each class's fees, seats and minimum age. A new year can be copied from the last one with an increase.
2. **Class billing**: create the year's bills for continuing students. New admissions are billed when they are admitted.
3. **Collect fees**: open a student, take the payment, print the receipt (parent and school copy).
4. **Overdue**, **Day book** and **Cheques**: follow-up, daily closing and bank clearance.

Rules:

- Amounts are whole rupees. A payment settles the oldest bill first. Late fee starts after the grace days, has a limit per bill, and stops once the fee itself is paid.
- Discounts (sibling, staff, full-year payment, extra concession) add up and apply only to fees marked for discount. An extra concession needs a reason and an approver.
- A receipt is never edited or deleted. Cancelling it keeps the number, needs a reason and opens the dues again. A bounced cheque also adds the bounce charge.
- The day book takes a cancelled receipt off on the day it was cancelled, so a closed day does not change.
- Cash of Rs 2,00,000 or more from one student in a day is refused.
- Refunds only record money the school has paid back. The app does not move money.

## Teachers and staff

1. **Teachers and staff**: add each person with their job, joining date, monthly salary and deductions. Bank details and PAN are optional.
2. **Attendance**: mark each day as present, half day, paid leave or absent.
3. **Salary**: choose the month, adjust unpaid days, bonus or other deductions if needed, pay from the bank, then record the payment.
4. **Payslip**: print it or download the PDF. It shows only the last four digits of the bank account.

Rules:

- One day's pay is the monthly salary divided by the days in that month. Absent is one unpaid day and a half day is half. Unmarked days, holidays and paid leave are paid.
- Someone who joins or leaves inside a month is paid for the days on the staff.
- PF, ESI, professional tax and TDS are the fixed amounts you enter. The app does not work them out.
- A paid salary never changes. Cancelling the payment needs a reason and opens it again with a new payslip number.
- A person with salary records cannot be deleted. Mark them as leaving instead.
- The app records salary you have paid. It does not send money.
- `DELETE /api/demo` does not touch staff or salaries.

## Result flow

1. **School details**: name and address for the marksheet, pass mark, compartment rule, semester months.
2. **Registration**: choose year, semester and class. Register students and give roll numbers.
3. **Results, Subjects**: internal and exam maximum marks per class and semester.
4. **Results, Enter marks**: type `AB` in the exam box for an absent student.
5. **Results, Result**: check, add remarks, then publish. Publishing locks marks, subjects and registration.
6. **Marksheets**: one student or the whole class. Print, or save as PDF.
7. **Full year**: opens as final when both semesters are published. Promote students to the next class from here.

## Result rules

- A subject is passed at the pass mark (33% unless changed) of internal + exam together.
- Absent in a semester exam fails that subject for the semester.
- Failing 1 or 2 subjects is Compartment, more is Fail. The limit can be changed.
- The full-year result adds both semesters' marks per subject and applies the same pass mark to the sum.
- Only students who pass get a rank. Equal percentages share a rank.
- A published result keeps the pass rules it was published with.

## Two separate sides

| | Address | Sign in with |
|---|---|---|
| School admin | http://localhost:5174 | User name and password, chosen the first time the page is opened |
| Student | http://localhost:5174/portal | Admission number and a 6-digit PIN |

- Each side has its own session. A student cannot open any admin page or API, and sees only their own published marksheets, bills and receipts.
- **Student login**: Students, Create login. The PIN is shown once. New PIN replaces it and signs the student out.
- Five wrong tries lock a sign-in for 15 minutes.
- **Marksheets and receipts**: the student opens one and presses Download PDF.
- **Forgot the admin password**: start the backend once with `SCHOOL_ADMIN_RESET=true` in the environment, then open the admin page and set it up again. Remove the setting afterwards.

## Online fees (UPI)

1. Admin: enter the school UPI ID in School details.
2. Student: Fees, scan the QR code or open the UPI app, pay, then enter the 12-digit UPI reference number.
3. Admin: Fees, Online payments. Find the money in the bank statement, then Approve. This makes the receipt. Reject shows the student the reason.

The app does not check the bank. A reported payment changes no bill until it is approved. One reference number can be used for one receipt only.

The app accepts connections from this computer only. Before students use it from their phones, it must be hosted with HTTPS.
