# Zavetra School AI

Spring Boot + MongoDB backend (port 8081) and React frontend (port 5174).

## Run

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

There is no login yet. The backend accepts connections from this computer only.
