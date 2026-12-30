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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Service;

@Service
public class DashboardService {
    private final StudentRepository students;
    private final AttendanceRepository attendance;
    private final FeeRepository fees;
    private final MarkRepository marks;
    private final FinanceService finance;

    public DashboardService(StudentRepository students, AttendanceRepository attendance, FeeRepository fees, MarkRepository marks, FinanceService finance) {
        this.students = students;
        this.attendance = attendance;
        this.fees = fees;
        this.marks = marks;
        this.finance = finance;
    }

    /** Attendance percent per student over the last 30 days: studentId -> [present, total]. */
    public Map<String, int[]> attendanceByStudent(int days) {
        String from = LocalDate.now().minusDays(days).toString();
        Map<String, int[]> map = new HashMap<>();
        for (AttendanceRecord r : attendance.findByDateGreaterThanEqual(from)) {
            int[] c = map.computeIfAbsent(r.studentId, k -> new int[2]);
            if (r.present) c[0]++;
            c[1]++;
        }
        return map;
    }

    /** Average mark percent per student: studentId -> [sumPercent, count]. */
    public Map<String, double[]> marksByStudent() {
        Map<String, double[]> map = new HashMap<>();
        for (Mark m : marks.findAll()) {
            if (m.max <= 0) continue;
            double[] c = map.computeIfAbsent(m.studentId, k -> new double[2]);
            c[0] += m.score * 100.0 / m.max;
            c[1]++;
        }
        return map;
    }

    private static double pct(int[] c) {
        return c == null || c[1] == 0 ? -1 : c[0] * 100.0 / c[1];
    }

    private static double avg(double[] c) {
        return c == null || c[1] == 0 ? -1 : c[0] / c[1];
    }

    public Map<String, Object> summary() {
        List<Student> all = students.findAll();
        List<Student> active = new ArrayList<>();
        LocalDate today = LocalDate.now();
        String year = finance.currentYear();
        for (Student s : all) if (s.studiesIn(year)) active.add(s);

        List<Map<String, Object>> trend = new ArrayList<>();
        for (int i = 6; i >= 0; i--) {
            String d = today.minusDays(i).toString();
            int present = 0, total = 0;
            for (AttendanceRecord r : attendance.findByDate(d)) {
                total++;
                if (r.present) present++;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("date", d);
            row.put("marked", total);
            row.put("percent", total == 0 ? 0 : Math.round(present * 1000.0 / total) / 10.0);
            trend.add(row);
        }

        Map<String, int[]> att = attendanceByStudent(30);
        Map<String, double[]> mk = marksByStudent();

        List<Map<String, Object>> insights = new ArrayList<>();
        Map<String, double[]> classes = new TreeMap<>(); // class -> [students, attPresent, attTotal, markSum, markCount]
        for (Student s : active) {
            String key = s.className + " " + s.section;
            double[] c = classes.computeIfAbsent(key, k -> new double[5]);
            c[0]++;
            int[] a = att.get(s.id);
            if (a != null) { c[1] += a[0]; c[2] += a[1]; }
            double[] m = mk.get(s.id);
            if (m != null) { c[3] += m[0]; c[4] += m[1]; }
            if (a != null && a[1] >= 5 && pct(a) < 75)
                insights.add(insight("attendance", s, "Attendance is " + Math.round(pct(a)) + "% over the last 30 days."));
            if (m != null && m[1] >= 2 && avg(m) < 40)
                insights.add(insight("marks", s, "Average marks are " + Math.round(avg(m)) + "%."));
        }

        double collected = finance.receivedThisMonth(), outstanding = 0;
        String month = today.toString().substring(0, 7);
        String overdueBefore = today.minusDays(30).toString();
        Map<String, Double> late = new LinkedHashMap<>();
        for (FeeRecord f : fees.findAll()) {
            if (f.cancelled) continue;
            // Payments recorded before receipts existed.
            if (f.billNo == null && f.paidOn != null && f.paidOn.startsWith(month)) collected += f.paid;
            double due = f.amount - f.paid;
            if (due <= 0 || f.dueDate == null || f.dueDate.compareTo(today.toString()) >= 0) continue;
            outstanding += due;
            if (f.dueDate.compareTo(overdueBefore) < 0) late.merge(f.studentId, due, Double::sum);
        }
        for (Student s : active)
            if (late.containsKey(s.id)) insights.add(insight("fees", s, "Fees of Rs " + Math.round(late.get(s.id)) + " are over 30 days late."));

        List<Map<String, Object>> classRows = new ArrayList<>();
        for (Map.Entry<String, double[]> e : classes.entrySet()) {
            double[] c = e.getValue();
            double a = c[2] == 0 ? -1 : c[1] * 100.0 / c[2];
            double m = c[4] == 0 ? -1 : c[3] / c[4];
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("class", e.getKey());
            row.put("students", (int) c[0]);
            row.put("attendance", a < 0 ? null : Math.round(a * 10) / 10.0);
            row.put("marks", m < 0 ? null : Math.round(m * 10) / 10.0);
            row.put("status", (a >= 0 && a < 85) || (m >= 0 && m < 50) ? "Needs attention" : "On track");
            classRows.add(row);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("students", active.size());
        out.put("presentToday", trend.get(trend.size() - 1).get("percent"));
        out.put("presentTodayMarked", trend.get(trend.size() - 1).get("marked"));
        out.put("feesCollectedThisMonth", Math.round(collected));
        out.put("feesOutstanding", Math.round(outstanding));
        out.put("alerts", insights.size());
        out.put("attendanceTrend", trend);
        out.put("insights", insights.size() > 12 ? insights.subList(0, 12) : insights);
        out.put("classes", classRows);
        return out;
    }

    private static Map<String, Object> insight(String kind, Student s, String text) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", kind);
        m.put("studentId", s.id);
        m.put("student", s.name);
        m.put("class", s.className + " " + s.section);
        m.put("text", text);
        return m;
    }
}
