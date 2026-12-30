package com.zavetra.school.service;

import com.zavetra.school.model.AttendanceRecord;
import com.zavetra.school.model.Application;
import com.zavetra.school.model.ClassFees;
import com.zavetra.school.model.ClassFees.Head;
import com.zavetra.school.model.FeeAccount;
import com.zavetra.school.model.FeePlan;
import com.zavetra.school.model.Mark;
import com.zavetra.school.model.Student;
import com.zavetra.school.repo.Repos.AttendanceRepository;
import com.zavetra.school.repo.Repos.FeeRepository;
import com.zavetra.school.repo.Repos.MarkRepository;
import com.zavetra.school.repo.Repos.RegistrationRepository;
import com.zavetra.school.repo.Repos.ResultSheetRepository;
import com.zavetra.school.repo.Repos.StudentRepository;
import com.zavetra.school.repo.Repos.SubjectPlanRepository;
import com.zavetra.school.model.SubjectPlan.Subject;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/** Fills the database with made-up students so the dashboard can be shown. Names and numbers are not real. */
@Service
public class DemoService {
    private final StudentRepository students;
    private final AttendanceRepository attendance;
    private final FeeRepository fees;
    private final MarkRepository marks;
    private final RegistrationRepository registrations;
    private final SubjectPlanRepository plans;
    private final ResultSheetRepository sheets;
    private final AcademicService academics;
    private final ResultService results;
    private final FinanceService finance;
    private final AdmissionService admissions;
    private final MongoTemplate mongo;

    public DemoService(StudentRepository students, AttendanceRepository attendance, FeeRepository fees, MarkRepository marks,
                       RegistrationRepository registrations, SubjectPlanRepository plans, ResultSheetRepository sheets,
                       AcademicService academics, ResultService results, FinanceService finance, AdmissionService admissions, MongoTemplate mongo) {
        this.students = students;
        this.attendance = attendance;
        this.fees = fees;
        this.marks = marks;
        this.registrations = registrations;
        this.plans = plans;
        this.sheets = sheets;
        this.academics = academics;
        this.results = results;
        this.finance = finance;
        this.admissions = admissions;
        this.mongo = mongo;
    }

    public int seed() {
        if (students.count() > 0) return 0;
        String[] first = {"Aarav", "Diya", "Vihaan", "Anaya", "Aditya", "Ishita", "Arjun", "Meera", "Kabir", "Saanvi", "Rohan", "Kavya", "Dev", "Riya", "Neel"};
        String[] last = {"Sharma", "Reddy", "Nair", "Gupta", "Iyer", "Patel", "Khan", "Rao", "Das", "Menon"};
        String[][] classes = {{"6", "A"}, {"6", "B"}, {"7", "A"}, {"8", "A"}, {"8", "B"}, {"9", "A"}};
        String[] subjects = {"Maths", "Science", "English"};
        Random rnd = new Random(42);
        LocalDate today = LocalDate.now();
        List<Student> made = new ArrayList<>();
        int n = 0;
        for (String[] c : classes) {
            for (int i = 0; i < 10; i++) {
                Student s = new Student();
                n++;
                s.admissionNo = String.format("ADM-%04d", n);
                s.name = first[rnd.nextInt(first.length)] + " " + last[rnd.nextInt(last.length)];
                s.className = c[0];
                s.section = c[1];
                s.guardianName = "Parent of " + s.name.split(" ")[0];
                s.guardianPhone = "90000" + String.format("%05d", n);
                made.add(students.save(s));
            }
        }
        List<AttendanceRecord> att = new ArrayList<>();
        List<Mark> markList = new ArrayList<>();
        for (Student s : made) {
            boolean weak = "8".equals(s.className) && "B".equals(s.section);
            for (int d = 13; d >= 0; d--) {
                LocalDate day = today.minusDays(d);
                if (day.getDayOfWeek().getValue() == 7) continue;
                AttendanceRecord r = new AttendanceRecord();
                r.date = day.toString();
                r.id = r.date + "|" + s.id;
                r.studentId = s.id;
                r.className = s.className;
                r.section = s.section;
                r.present = rnd.nextInt(100) < (weak ? 70 : 94);
                att.add(r);
            }
            for (String sub : subjects) {
                Mark m = new Mark();
                m.exam = "Term 1";
                m.subject = sub;
                m.studentId = s.id;
                m.id = m.exam + "|" + sub + "|" + s.id;
                m.max = 100;
                m.score = Math.max(10, Math.min(98, Math.round((weak ? 45 : 68) + rnd.nextGaussian() * 14)));
                markList.add(m);
            }
        }
        attendance.saveAll(att);
        marks.saveAll(markList);
        seedResults(made, classes, today, rnd);
        seedFees(made, today, rnd);
        seedAdmissions(today);
        return made.size();
    }

    /**
     * Semester 1 for every class: published, except 8 B which is waiting to be published and 9 A which has marks missing.
     * Class 6 A also has a published semester 2, so the full-year result and promotion can be tried.
     */
    private void seedResults(List<Student> made, String[][] classes, LocalDate today, Random rnd) {
        String year = AcademicTerms.current(today, academics.settings());
        for (String[] c : classes) {
            List<Student> group = made.stream().filter(s -> s.className.equals(c[0]) && s.section.equals(c[1])).toList();
            boolean full = "6".equals(c[0]) && "A".equals(c[1]);
            for (int sem = 1; sem <= (full ? 2 : 1); sem++) {
                if (academics.plan(year, sem, c[0]).subjects.isEmpty()) academics.savePlan(year, sem, c[0], List.of(new Subject("English", 20, 80), new Subject("Hindi", 20, 80),
                        new Subject("Maths", 20, 80), new Subject("Science", 20, 80), new Subject("Social Science", 20, 80)));
                if (sem == 2) academics.carryForward(year, c[0], c[1]);
                else academics.save(year, 1, c[0], c[1], group.stream().map(s -> {
                    AcademicService.Entry e = new AcademicService.Entry();
                    e.studentId = s.id;
                    return e;
                }).toList());
                boolean weak = "8".equals(c[0]) && "B".equals(c[1]), gaps = "9".equals(c[0]);
                List<ResultService.MarkEntry> entries = new ArrayList<>();
                for (Student s : group) {
                    double level = (weak ? 42 : 68) + rnd.nextGaussian() * 12;
                    for (String sub : new String[]{"English", "Hindi", "Maths", "Science", "Social Science"}) {
                        if (gaps && "Science".equals(sub)) continue;
                        double p = Math.max(12, Math.min(97, level + rnd.nextGaussian() * 8)) / 100;
                        ResultService.MarkEntry e = new ResultService.MarkEntry();
                        e.studentId = s.id;
                        e.subject = sub;
                        e.internal = (double) Math.round(Math.min(1, p + 0.08) * 20);
                        e.exam = (double) Math.round(p * 80);
                        entries.add(e);
                    }
                }
                results.saveMarks(year, sem, c[0], c[1], entries);
                if (!weak && !gaps) results.publish(year, sem, c[0], c[1]);
            }
        }
    }

    /** Quarterly fees for the current year. Most families are up to date, some are behind. The amounts are made up. */
    private void seedFees(List<Student> made, LocalDate today, Random rnd) {
        String year = AcademicTerms.current(today, academics.settings());
        int y = AcademicTerms.startYear(year);
        FeePlan p = finance.plan(year);
        p.applicationFee = 750;
        p.instalments = List.of(new FeePlan.Instalment("Quarter 1", y + "-04-10"), new FeePlan.Instalment("Quarter 2", y + "-07-10"),
                new FeePlan.Instalment("Quarter 3", y + "-10-10"), new FeePlan.Instalment("Quarter 4", (y + 1) + "-01-10"));
        p.transport = List.of(new FeePlan.Transport("0 to 5 km", 24000), new FeePlan.Transport("5 to 10 km", 32000));
        p.lateFeePerDay = 20;
        p.lateFeeMax = 1000;
        p.chequeBounceCharge = 500;
        finance.savePlan(p);
        for (int cls = 6; cls <= 9; cls++) {
            ClassFees c = finance.classFees(year, String.valueOf(cls));
            c.seats = cls == 6 || cls == 8 ? 24 : 12;
            c.minAge = cls + 5;
            c.heads = List.of(new Head("Admission fee", ClassFees.ONE_TIME, 25000, false, false), new Head("Caution deposit", ClassFees.ONE_TIME, 10000, false, true),
                    new Head("Annual fee", ClassFees.YEARLY, 12000, false, false), new Head("Exam and lab fee", ClassFees.YEARLY, 4000, false, false),
                    new Head("Tuition fee", ClassFees.INSTALMENT, 72000 + (cls - 6) * 4000L, true, false));
            finance.saveClassFees(c);
        }
        finance.copyYear(year, AcademicTerms.next(year), 8);
        LocalDate billed = LocalDate.of(y, 4, 1);
        for (Student s : made) {
            FeeAccount a = new FeeAccount();
            a.year = year;
            a.studentId = s.id;
            a.className = s.className;
            int k = rnd.nextInt(10);
            if (k == 0) a.category = FeeAccount.SIBLING;
            if (k == 1) a.category = FeeAccount.RTE;
            if (k > 5) a.transport = "0 to 5 km";
            finance.assign(a, billed);
        }
        String[] modes = {"UPI", "UPI", "CASH", "CARD", "BANK"};
        int n = 0;
        for (int q = 0; q < 3; q++) {
            LocalDate due = LocalDate.parse(p.instalments.get(q).dueDate);
            if (due.isAfter(today)) break;
            for (Student s : made) {
                n++;
                if (rnd.nextInt(100) < 4 + q * 6) continue; // skips this quarter
                @SuppressWarnings("unchecked")
                long unpaid = ((List<Map<String, Object>>) finance.ledger(s.id).get("bills")).stream()
                        .filter(m -> ((com.zavetra.school.model.FeeRecord) m.get("bill")).dueDate.compareTo(due.toString()) <= 0).mapToLong(m -> (Long) m.get("balance")).sum();
                if (unpaid <= 0) continue;
                FinanceService.PaymentRequest r = new FinanceService.PaymentRequest();
                r.studentId = s.id;
                r.amount = rnd.nextInt(12) == 0 ? Math.max(1, unpaid / 2) : unpaid;
                r.mode = modes[rnd.nextInt(modes.length)];
                r.reference = "CASH".equals(r.mode) ? "" : "SAMPLE" + (100000 + n);
                r.date = due.minusDays(1).toString();
                r.waiveLateFee = true;
                r.waiverReason = "Sample data";
                finance.collect(r);
            }
        }
    }

    /** Applications for next year at every stage. */
    private void seedAdmissions(LocalDate today) {
        String year = AcademicTerms.next(AcademicTerms.current(today, academics.settings()));
        int y = AcademicTerms.startYear(year);
        String[][] kids = {{"Aditi Joshi", "6", "GENERAL"}, {"Farhan Ali", "6", "GENERAL"}, {"Tanvi Shetty", "7", "GENERAL"}, {"Yash Verma", "8", "GENERAL"},
                {"Pooja Naidu", "6", "RTE"}, {"Nikhil Bose", "9", "GENERAL"}, {"Sneha Pillai", "7", "SIBLING"}, {"Imran Shaikh", "8", "STAFF"}};
        for (int i = 0; i < kids.length; i++) {
            Application in = new Application();
            in.year = year;
            in.childName = kids[i][0];
            in.className = kids[i][1];
            in.category = kids[i][2];
            in.dateOfBirth = LocalDate.of(y - Integer.parseInt(kids[i][1]) - 5, 1 + i % 5, 10 + i).toString();
            in.guardianName = "Parent of " + kids[i][0].split(" ")[0];
            in.phone = "90000990" + String.format("%02d", i);
            in.source = new String[]{"Walk-in", "Website", "Parent referral"}[i % 3];
            if ("SIBLING".equals(in.category)) in.siblingAdmissionNo = "ADM-0001";
            if (i < 2) in.followUpOn = today.plusDays(i).toString();
            Application a = admissions.enquire(in);
            if (i == 0) continue;
            FinanceService.PaymentRequest r = new FinanceService.PaymentRequest();
            r.mode = "UPI";
            r.reference = "SAMPLE" + (900000 + i);
            admissions.apply(a.id, r);
            if (i == 2 || i == 3 || i == 6) step(a.id, Application.TEST, today.plusDays(i == 2 ? 3 : 0), i == 2 ? null : 60.0 + i);
            if (i == 3 || i == 4 || i == 6) step(a.id, Application.OFFERED, null, null);
            if (i == 5) step(a.id, Application.WAITLISTED, null, null);
        }
    }

    private void step(String id, String status, LocalDate day, Double score) {
        AdmissionService.Move m = new AdmissionService.Move();
        m.status = status;
        if (day != null) m.date = day.toString();
        admissions.move(id, m);
        if (score != null) {
            m.score = score;
            m.max = 100.0;
            admissions.move(id, m);
        }
    }

    public void clear() {
        attendance.deleteAll();
        fees.deleteAll();
        marks.deleteAll();
        registrations.deleteAll();
        plans.deleteAll();
        sheets.deleteAll();
        for (String c : new String[]{"fee_plans", "class_fees", "fee_accounts", "payments", "applications", "portal_access", "portal_sessions", "fee_claims"}) mongo.dropCollection(c);
        // Staff and salaries are never sample data, so they stay, and so do their number series.
        mongo.remove(new Query(Criteria.where("_id").not().regex("^(staff|salary)")), "counters");
        students.deleteAll();
    }
}
