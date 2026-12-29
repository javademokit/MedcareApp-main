# Zavetra School AI

Spring Boot + MongoDB backend (port 8081) and React frontend (port 5174).

## Run

1. Start MongoDB on port 27017.
2. Backend: `cd backend && mvn spring-boot:run` (Java 17 or newer)
3. Frontend: `cd frontend && npm install && npm run dev`, then open http://localhost:5174

With no students yet, the Dashboard offers sample data. It includes published results, so every screen can be tried.
Tests: `cd backend && mvn test`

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
