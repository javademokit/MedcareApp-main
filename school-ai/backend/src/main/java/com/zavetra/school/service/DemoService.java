package com.zavetra.school.service;

import com.zavetra.school.model.AttendanceRecord;
import com.zavetra.school.model.FeeRecord;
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
import java.util.Random;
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

    public DemoService(StudentRepository students, AttendanceRepository attendance, FeeRepository fees, MarkRepository marks,
                       RegistrationRepository registrations, SubjectPlanRepository plans, ResultSheetRepository sheets,
                       AcademicService academics, ResultService results) {
        this.students = students;
        this.attendance = attendance;
        this.fees = fees;
        this.marks = marks;
        this.registrations = registrations;
        this.plans = plans;
        this.sheets = sheets;
        this.academics = academics;
        this.results = results;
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
        List<FeeRecord> feeList = new ArrayList<>();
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
            FeeRecord f = new FeeRecord();
            f.studentId = s.id;
            f.term = "Term 1";
            f.amount = 12000;
            boolean late = rnd.nextInt(100) < 15;
            f.paid = late ? 0 : 12000;
            f.dueDate = today.minusDays(late ? 45 : 20).toString();
            f.paidOn = late ? null : today.minusDays(rnd.nextInt(10)).toString();
            feeList.add(f);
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
        fees.saveAll(feeList);
        marks.saveAll(markList);
        seedResults(made, classes, today, rnd);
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

    public void clear() {
        attendance.deleteAll();
        fees.deleteAll();
        marks.deleteAll();
        registrations.deleteAll();
        plans.deleteAll();
        sheets.deleteAll();
        students.deleteAll();
    }
}
