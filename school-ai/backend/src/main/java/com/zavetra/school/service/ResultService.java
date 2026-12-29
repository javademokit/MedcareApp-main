package com.zavetra.school.service;

import com.zavetra.school.model.AttendanceRecord;
import com.zavetra.school.model.Mark;
import com.zavetra.school.model.Registration;
import com.zavetra.school.model.ResultSheet;
import com.zavetra.school.model.SchoolSettings;
import com.zavetra.school.model.Student;
import com.zavetra.school.model.SubjectPlan;
import com.zavetra.school.model.SubjectPlan.Subject;
import com.zavetra.school.repo.Repos.AttendanceRepository;
import com.zavetra.school.repo.Repos.MarkRepository;
import com.zavetra.school.repo.Repos.RegistrationRepository;
import com.zavetra.school.repo.Repos.ResultSheetRepository;
import com.zavetra.school.repo.Repos.StudentRepository;
import com.zavetra.school.service.ResultCalculator.Outcome;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Semester marks, class results, publishing and marksheets. Semester 0 means the full-year result. */
@Service
public class ResultService {
    private final AcademicService academics;
    private final RegistrationRepository registrations;
    private final MarkRepository marks;
    private final ResultSheetRepository sheets;
    private final StudentRepository students;
    private final AttendanceRepository attendance;
    private final AiService ai;
    private final LiveUpdates live;

    public ResultService(AcademicService academics, RegistrationRepository registrations, MarkRepository marks,
                         ResultSheetRepository sheets, StudentRepository students, AttendanceRepository attendance,
                         AiService ai, LiveUpdates live) {
        this.academics = academics;
        this.registrations = registrations;
        this.marks = marks;
        this.sheets = sheets;
        this.students = students;
        this.attendance = attendance;
        this.ai = ai;
        this.live = live;
    }

    // ---- marks ----

    public static class MarkEntry {
        public String studentId;
        public String subject;
        public Double internal;
        public Double exam;
        public boolean absent;
    }

    public Map<String, Object> saveMarks(String year, int semester, String className, String section, List<MarkEntry> entries) {
        synchronized (AcademicService.LOCK) {
            SubjectPlan plan = academics.plan(year, semester, className);
            String cls = plan.className, sec = AcademicService.clean(section);
            academics.notPublished(year, semester, cls, sec);
            if (entries == null || entries.isEmpty()) throw new IllegalArgumentException("There are no marks to save.");
            Map<String, Registration> regs = new HashMap<>();
            for (Registration r : section(year, semester, cls, sec)) regs.put(r.studentId, r);
            Map<String, Subject> subjects = new HashMap<>();
            for (Subject s : plan.subjects) subjects.put(s.name, s);

            String exam = Mark.semesterExam(year, semester);
            List<Mark> save = new ArrayList<>();
            List<String> clear = new ArrayList<>();
            // Everything is checked before anything is written.
            for (MarkEntry e : entries) {
                Registration r = regs.get(e.studentId);
                if (r == null) throw new IllegalArgumentException("A student in this list is not registered in this class. Reload the page.");
                Subject s = subjects.get(e.subject);
                if (s == null) throw new IllegalArgumentException(e.subject + " is not a subject of class " + cls + ". Reload the page.");
                String where = r.studentName + ", " + s.name + ": ";
                range(e.internal, s.internalMax, where + "internal marks");
                if (e.absent) e.exam = null;
                range(e.exam, s.examMax, where + "exam marks");
                String id = exam + "|" + s.name + "|" + r.studentId;
                if (e.internal == null && e.exam == null && !e.absent) { clear.add(id); continue; }
                Mark m = new Mark();
                m.id = id;
                m.studentId = r.studentId;
                m.exam = exam;
                m.subject = s.name;
                m.internal = e.internal;
                m.examScore = e.exam;
                m.absent = e.absent;
                AcademicService.total(m, s);
                save.add(m);
            }
            marks.saveAll(save);
            if (!clear.isEmpty()) marks.deleteAllById(clear);
            live.changed("marks", year, semester, cls, sec);
            return Map.of("saved", save.size(), "cleared", clear.size());
        }
    }

    private static void range(Double v, double max, String what) {
        if (v == null) return;
        if (!Double.isFinite(v) || v < 0 || v > max)
            throw new IllegalArgumentException(what + " must be between 0 and " + (max == Math.rint(max) ? String.valueOf((long) max) : String.valueOf(max)) + ".");
    }

    // ---- results ----

    private List<Registration> section(String year, int semester, String className, String section) {
        List<Registration> list = new ArrayList<>(registrations.findByYearAndSemesterAndClassNameAndSection(year, semester, className, section));
        list.sort(Comparator.comparingInt(r -> r.rollNo));
        return list;
    }

    private Map<String, Outcome> outcomes(String year, int semester, Collection<Registration> regs, double pass, int compartment) {
        Map<String, Outcome> out = new HashMap<>();
        if (regs.isEmpty()) return out;
        Map<String, Map<String, Mark>> byStudent = new HashMap<>();
        for (Mark m : marks.findByExamAndStudentIdIn(Mark.semesterExam(year, semester), regs.stream().map(r -> r.studentId).toList()))
            byStudent.computeIfAbsent(m.studentId, k -> new HashMap<>()).put(m.subject, m);
        Map<String, SubjectPlan> plans = new HashMap<>();
        for (Registration r : regs) {
            SubjectPlan p = plans.computeIfAbsent(r.className, c -> academics.plan(year, semester, c));
            out.put(r.studentId, ResultCalculator.semester(p.subjects, byStudent.getOrDefault(r.studentId, Map.of()), pass, compartment));
        }
        return out;
    }

    /** A section's result with everything a screen or a marksheet needs. */
    private static class Computed {
        List<Registration> regs = new ArrayList<>();
        List<Outcome> outcomes = new ArrayList<>();
        List<Integer> ranks = new ArrayList<>();
        ResultSheet sheet;
        boolean published;
        String publishedOn;
        double passPercent;
        String notReady;
    }

    private Computed compute(String year, int semester, String className, String section) {
        AcademicService.check(year, semester == 0 ? 1 : semester, className);
        String cls = AcademicService.clean(className), sec = AcademicService.clean(section);
        SchoolSettings set = academics.settings();
        Computed c = new Computed();
        int last = semester == 0 ? 2 : semester;
        c.sheet = sheets.findById(ResultSheet.id(year, last, cls, sec)).orElse(null);
        boolean lastPublished = c.sheet != null && c.sheet.published;
        c.passPercent = lastPublished ? c.sheet.passPercent : set.passPercent;
        int compartment = lastPublished ? c.sheet.compartmentMax : set.compartmentMax;
        c.regs = section(year, last, cls, sec);
        c.published = lastPublished;
        c.publishedOn = lastPublished ? c.sheet.publishedOn : null;

        Map<String, Outcome> main = outcomes(year, last, c.regs, c.passPercent, compartment);
        if (semester == 0) {
            if (c.regs.isEmpty()) c.notReady = "No one is registered in semester 2 for this class yet.";
            else if (!lastPublished) c.notReady = "Semester 2 is not published yet, so this full-year result can still change.";
            List<Registration> first = new ArrayList<>();
            Set<String> ids = c.regs.stream().map(r -> r.studentId).collect(Collectors.toSet());
            for (Registration r : registrations.findByYearAndSemester(year, 1)) if (ids.contains(r.studentId)) first.add(r);
            Set<String> open = new TreeSet<>();
            for (Registration r : first) if (!academics.published(year, 1, r.className, r.section)) open.add((r.className + " " + r.section).trim());
            if (!open.isEmpty()) {
                c.published = false;
                if (c.notReady == null) c.notReady = "Semester 1 of " + String.join(", ", open) + " is not published yet, so this full-year result can still change.";
            }
            Map<String, Outcome> one = outcomes(year, 1, first, c.passPercent, compartment);
            for (Registration r : c.regs) c.outcomes.add(ResultCalculator.fullYear(one.get(r.studentId), main.get(r.studentId), c.passPercent, compartment));
        } else {
            for (Registration r : c.regs) c.outcomes.add(main.get(r.studentId));
        }
        c.ranks = ResultCalculator.ranks(c.outcomes);
        return c;
    }

    public Map<String, Object> classResult(String year, int semester, String className, String section) {
        Computed c = compute(year, semester, className, section);
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, Integer> counts = new HashMap<>();
        double sum = 0;
        int done = 0;
        String topper = null;
        for (int i = 0; i < c.regs.size(); i++) {
            Registration r = c.regs.get(i);
            Outcome o = c.outcomes.get(i);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("studentId", r.studentId);
            m.put("rollNo", r.rollNo);
            m.put("name", r.studentName);
            m.put("admissionNo", r.admissionNo);
            m.put("remark", r.remark);
            m.put("rank", c.ranks.get(i));
            m.put("outcome", o);
            rows.add(m);
            counts.merge(o.result, 1, Integer::sum);
            if (!ResultCalculator.INCOMPLETE.equals(o.result)) { sum += o.percent; done++; }
            if (Integer.valueOf(1).equals(c.ranks.get(i))) topper = (topper == null ? "" : topper + ", ") + r.studentName + " (" + java.math.BigDecimal.valueOf(o.percent).stripTrailingZeros().toPlainString() + "%)";
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        int passed = counts.getOrDefault(ResultCalculator.PASS, 0);
        summary.put("registered", c.regs.size());
        summary.put("pass", passed);
        summary.put("compartment", counts.getOrDefault(ResultCalculator.COMPARTMENT, 0));
        summary.put("fail", counts.getOrDefault(ResultCalculator.FAIL, 0));
        summary.put("incomplete", counts.getOrDefault(ResultCalculator.INCOMPLETE, 0));
        summary.put("passRate", done == 0 ? null : Math.round(passed * 1000.0 / done) / 10.0);
        summary.put("average", done == 0 ? null : ResultCalculator.round2(sum / done));
        summary.put("topper", topper);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("published", c.published);
        out.put("publishedOn", c.publishedOn);
        out.put("notReady", c.notReady);
        if (semester != 0) {
            out.put("subjects", academics.plan(year, semester, className).subjects);
            out.put("history", c.sheet == null ? List.of() : c.sheet.history);
        }
        out.put("summary", summary);
        out.put("rows", rows);
        return out;
    }

    public Map<String, Object> publish(String year, int semester, String className, String section) {
        synchronized (AcademicService.LOCK) {
            AcademicTerms.checkSemester(semester);
            String cls = AcademicService.clean(className), sec = AcademicService.clean(section);
            Computed c = compute(year, semester, cls, sec);
            if (c.published) throw new IllegalArgumentException("This result is already published.");
            if (c.regs.isEmpty()) throw new IllegalArgumentException("No one is registered in this class for this semester.");
            if (c.outcomes.get(0).lines.isEmpty()) throw new IllegalArgumentException("Set the subjects for this class first.");
            List<String> missing = new ArrayList<>();
            int count = 0;
            for (int i = 0; i < c.regs.size(); i++) {
                Outcome o = c.outcomes.get(i);
                if (o.missingSubjects.isEmpty()) continue;
                count++;
                if (missing.size() < 3) missing.add(c.regs.get(i).studentName + " (" + String.join(", ", o.missingSubjects) + ")");
            }
            if (count > 0) throw new IllegalArgumentException("Marks are missing for " + count + (count == 1 ? " student: " : " students: ")
                    + String.join("; ", missing) + (count > 3 ? " and others" : "") + ". Enter the marks or tick absent.");
            SchoolSettings set = academics.settings();
            ResultSheet s = c.sheet == null ? new ResultSheet() : c.sheet;
            s.id = ResultSheet.id(year, semester, cls, sec);
            s.year = year;
            s.semester = semester;
            s.className = cls;
            s.section = sec;
            s.published = true;
            s.publishedOn = LocalDate.now().toString();
            s.passPercent = set.passPercent;
            s.compartmentMax = set.compartmentMax;
            s.history.add(new ResultSheet.Event("Published", now(), null));
            sheets.save(s);
            live.changed("published", year, semester, cls, sec);
            return Map.of("published", true, "students", c.regs.size());
        }
    }

    public Map<String, Object> reopen(String year, int semester, String className, String section, String reason) {
        synchronized (AcademicService.LOCK) {
            if (reason == null || reason.isBlank()) throw new IllegalArgumentException("Enter the reason for reopening this result.");
            String cls = AcademicService.clean(className), sec = AcademicService.clean(section);
            ResultSheet s = sheets.findById(ResultSheet.id(year, semester, cls, sec)).orElse(null);
            if (s == null || !s.published) throw new IllegalArgumentException("This result is not published.");
            s.published = false;
            s.publishedOn = null;
            s.history.add(new ResultSheet.Event("Reopened", now(), reason.trim()));
            sheets.save(s);
            live.changed("reopened", year, semester, cls, sec);
            return Map.of("published", false);
        }
    }

    private static String now() {
        return LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES).toString();
    }

    /** Promotion uses the full-year result, so both semesters must be published first. */
    public Map<String, Object> promote(String year, String className, String section, List<String> studentIds, String toClass, String toSection) {
        synchronized (AcademicService.LOCK) {
            Computed c = compute(year, 0, className, section);
            if (!c.published) throw new IllegalArgumentException(c.notReady == null ? "Publish both semesters before promoting." : c.notReady);
            Set<String> inClass = c.regs.stream().map(r -> r.studentId).collect(Collectors.toSet());
            if (studentIds != null && !inClass.containsAll(studentIds)) throw new IllegalArgumentException("A chosen student is not in this class. Reload the page.");
            return academics.promote(year, studentIds, toClass, toSection);
        }
    }

    // ---- remarks ----

    private Registration registration(String year, int semester, String studentId) {
        return registrations.findById(Registration.id(year, semester == 0 ? 2 : semester, studentId))
                .orElseThrow(() -> new IllegalArgumentException("This student is not registered for this semester."));
    }

    public void saveRemark(String year, int semester, String studentId, String remark) {
        synchronized (AcademicService.LOCK) {
            Registration r = registration(year, semester, studentId);
            academics.notPublished(year, r.semester, r.className, r.section);
            String text = AcademicService.clean(remark);
            if (text.length() > 400) throw new IllegalArgumentException("Keep the remark under 400 letters so it fits on the marksheet.");
            r.remark = text;
            registrations.save(r);
            live.changed("remark", year, r.semester, r.className, r.section);
        }
    }

    public Map<String, Object> draftRemark(String year, int semester, String studentId) {
        Registration r = registration(year, semester, studentId);
        SchoolSettings set = academics.settings();
        Outcome o = outcomes(year, r.semester, List.of(r), set.passPercent, set.compartmentMax).get(studentId);
        if (ResultCalculator.INCOMPLETE.equals(o.result)) throw new IllegalArgumentException("Enter all marks for " + r.studentName + " first.");
        int[] a = attendanceCounts(year, r.semester, List.of(studentId), set).get(studentId);
        ResultCalculator.Line best = o.lines.stream().max(Comparator.comparingDouble(l -> l.percent)).orElseThrow();
        StringBuilder extra = new StringBuilder("Best subject: " + best.subject + " (" + Math.round(best.percent) + "%).");
        if (!o.failedSubjects.isEmpty()) extra.append(" Below the pass mark in: ").append(String.join(", ", o.failedSubjects)).append(".");
        return ai.semesterRemark(r.studentName, r.className + " " + r.section, o.percent, a == null ? -1 : a[0] * 100.0 / a[1], extra.toString());
    }

    // ---- marksheets ----

    private Map<String, int[]> attendanceCounts(String year, int semester, List<String> ids, SchoolSettings set) {
        LocalDate[] range = AcademicTerms.range(year, semester, set);
        Map<String, int[]> map = new HashMap<>();
        for (AttendanceRecord a : attendance.findForStudents(ids, range[0].toString(), range[1].toString())) {
            int[] n = map.computeIfAbsent(a.studentId, k -> new int[2]);
            if (a.present) n[0]++;
            n[1]++;
        }
        return map;
    }

    /** Marksheets for a whole section, or for one student when studentId is given. */
    public Map<String, Object> marksheets(String year, int semester, String className, String section, String studentId) {
        if (studentId != null && !studentId.isBlank()) {
            Registration r = registration(year, semester, studentId);
            className = r.className;
            section = r.section;
        }
        Computed c = compute(year, semester, className, section);
        SchoolSettings set = academics.settings();
        List<String> ids = c.regs.stream().map(r -> r.studentId).toList();
        Map<String, int[]> att = ids.isEmpty() ? Map.of() : attendanceCounts(year, semester, ids, set);
        Map<String, Student> people = new HashMap<>();
        for (Student s : students.findAllById(ids)) people.put(s.id, s);
        List<Map<String, Object>> list = new ArrayList<>();
        for (int i = 0; i < c.regs.size(); i++) {
            Registration r = c.regs.get(i);
            if (studentId != null && !studentId.isBlank() && !r.studentId.equals(studentId)) continue;
            Student s = people.get(r.studentId);
            int[] a = att.get(r.studentId);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("number", "MS/" + year + "/" + (semester == 0 ? "Y" : "S" + semester) + "/" + (r.className + r.section).replace(" ", "") + "/" + String.format("%03d", r.rollNo));
            m.put("studentId", r.studentId);
            m.put("name", r.studentName);
            m.put("admissionNo", r.admissionNo);
            m.put("rollNo", r.rollNo);
            m.put("dateOfBirth", s == null ? null : s.dateOfBirth);
            m.put("motherName", s == null ? null : s.motherName);
            m.put("guardianName", s == null ? null : s.guardianName);
            m.put("outcome", c.outcomes.get(i));
            m.put("rank", c.ranks.get(i));
            m.put("present", a == null ? null : a[0]);
            m.put("workingDays", a == null ? null : a[1]);
            m.put("remark", r.remark);
            list.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("school", set);
        out.put("year", year);
        out.put("semester", semester);
        out.put("className", AcademicService.clean(className));
        out.put("section", AcademicService.clean(section));
        out.put("classSize", c.regs.size());
        out.put("passPercent", c.passPercent);
        out.put("published", c.published);
        out.put("publishedOn", c.publishedOn);
        out.put("marksheets", list);
        return out;
    }

    /** Every semester a student has been registered in, newest first. */
    public List<Map<String, Object>> history(String studentId) {
        List<Registration> regs = new ArrayList<>(registrations.findByStudentId(studentId));
        regs.sort(Comparator.comparing((Registration r) -> r.year).thenComparing(r -> r.semester).reversed());
        List<Map<String, Object>> out = new ArrayList<>();
        for (Registration r : regs) {
            Computed c = compute(r.year, r.semester, r.className, r.section);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("year", r.year);
            m.put("semester", r.semester);
            m.put("className", r.className);
            m.put("section", r.section);
            m.put("rollNo", r.rollNo);
            m.put("published", c.published);
            for (int i = 0; i < c.regs.size(); i++) {
                if (!c.regs.get(i).studentId.equals(studentId)) continue;
                Outcome o = c.outcomes.get(i);
                m.put("percent", ResultCalculator.INCOMPLETE.equals(o.result) ? null : o.percent);
                m.put("grade", o.grade);
                m.put("result", o.result);
                m.put("rank", c.ranks.get(i));
            }
            out.add(m);
        }
        return out;
    }
}
