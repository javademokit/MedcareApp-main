package com.zavetra.school.service;

import com.zavetra.school.model.AttendanceRecord;
import com.zavetra.school.model.FeeRecord;
import com.zavetra.school.model.Mark;
import com.zavetra.school.model.Student;
import com.zavetra.school.repo.Repos.AttendanceRepository;
import com.zavetra.school.repo.Repos.FeeRepository;
import com.zavetra.school.repo.Repos.MarkRepository;
import com.zavetra.school.repo.Repos.StudentRepository;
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

    public DemoService(StudentRepository students, AttendanceRepository attendance, FeeRepository fees, MarkRepository marks) {
        this.students = students;
        this.attendance = attendance;
        this.fees = fees;
        this.marks = marks;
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
        return made.size();
    }

    public void clear() {
        attendance.deleteAll();
        fees.deleteAll();
        marks.deleteAll();
        students.deleteAll();
    }
}
