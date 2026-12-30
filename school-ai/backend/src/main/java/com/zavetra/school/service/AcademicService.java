package com.zavetra.school.service;

import com.zavetra.school.model.Mark;
import com.zavetra.school.model.Registration;
import com.zavetra.school.model.ResultSheet;
import com.zavetra.school.model.SchoolSettings;
import com.zavetra.school.model.Student;
import com.zavetra.school.model.SubjectPlan;
import com.zavetra.school.model.SubjectPlan.Subject;
import com.zavetra.school.repo.Repos.MarkRepository;
import com.zavetra.school.repo.Repos.RegistrationRepository;
import com.zavetra.school.repo.Repos.ResultSheetRepository;
import com.zavetra.school.repo.Repos.SettingsRepository;
import com.zavetra.school.repo.Repos.StudentRepository;
import com.zavetra.school.repo.Repos.SubjectPlanRepository;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

/** School settings, registration by year, semester and class, and the subjects of each class. */
@Service
public class AcademicService {
    /** Shared by every change to registrations, subjects and marks, so a publish cannot overlap with an edit. */
    static final Object LOCK = new Object();

    private final StudentRepository students;
    private final RegistrationRepository registrations;
    private final SubjectPlanRepository plans;
    private final ResultSheetRepository sheets;
    private final MarkRepository marks;
    private final SettingsRepository settingsRepo;
    private final MongoTemplate mongo;
    private final LiveUpdates live;

    public AcademicService(StudentRepository students, RegistrationRepository registrations, SubjectPlanRepository plans,
                           ResultSheetRepository sheets, MarkRepository marks, SettingsRepository settingsRepo,
                           MongoTemplate mongo, LiveUpdates live) {
        this.students = students;
        this.registrations = registrations;
        this.plans = plans;
        this.sheets = sheets;
        this.marks = marks;
        this.settingsRepo = settingsRepo;
        this.mongo = mongo;
        this.live = live;
    }

    // ---- settings and years ----

    public SchoolSettings settings() {
        return settingsRepo.findById("school").orElseGet(SchoolSettings::new);
    }

    public SchoolSettings saveSettings(SchoolSettings s) {
        if (s.schoolName == null || s.schoolName.isBlank()) throw new IllegalArgumentException("Enter the school name.");
        if (!(s.passPercent >= 1 && s.passPercent <= 100)) throw new IllegalArgumentException("The pass mark must be between 1 and 100 percent.");
        if (s.compartmentMax < 0 || s.compartmentMax > 10) throw new IllegalArgumentException("Compartment subjects must be between 0 and 10.");
        if (s.yearStartMonth < 1 || s.yearStartMonth > 12 || s.semester2StartMonth < 1 || s.semester2StartMonth > 12
                || s.yearStartMonth == s.semester2StartMonth)
            throw new IllegalArgumentException("Choose two different months for the start of semester 1 and semester 2.");
        s.upiId = clean(s.upiId);
        s.upiName = clean(s.upiName);
        if (!s.upiId.isEmpty() && !s.upiId.matches("[A-Za-z0-9._-]{2,256}@[A-Za-z][A-Za-z0-9.-]{1,63}"))
            throw new IllegalArgumentException("Enter a valid UPI ID, such as school@bank.");
        s.id = "school";
        SchoolSettings saved = settingsRepo.save(s);
        live.changed("settings", null, 0, null, null);
        return saved;
    }

    public Map<String, Object> years() {
        SchoolSettings s = settings();
        LocalDate today = LocalDate.now();
        String current = AcademicTerms.current(today, s);
        Set<String> all = new TreeSet<>(Comparator.reverseOrder());
        all.addAll(mongo.findDistinct(new Query(), "year", Registration.class, String.class));
        all.add(current);
        all.add(AcademicTerms.next(current));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("current", current);
        out.put("currentSemester", today.isBefore(AcademicTerms.range(current, 2, s)[0]) ? 1 : 2);
        out.put("years", all);
        return out;
    }

    // ---- registration ----

    public static class Entry {
        public String studentId;
        public Integer rollNo;
    }

    /** Registered students, plus active students now in this class who are not yet registered anywhere this semester. */
    public Map<String, Object> register(String year, int semester, String className, String section) {
        check(year, semester, className);
        className = clean(className);
        section = clean(section);
        Map<String, Registration> all = new HashMap<>();
        for (Registration r : registrations.findByYearAndSemester(year, semester)) all.put(r.studentId, r);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Registration r : all.values()) {
            if (r.className.equals(className) && r.section.equals(section)) rows.add(row(r.studentId, r.studentName, r.admissionNo, r.rollNo, true));
        }
        for (Student s : students.findAll()) {
            if (all.containsKey(s.id) || !s.studiesIn(year)) continue;
            if (className.equals(clean(s.className)) && section.equals(clean(s.section))) rows.add(row(s.id, s.name, s.admissionNo, null, false));
        }
        rows.sort(Comparator.comparing((Map<String, Object> m) -> m.get("rollNo") == null ? Integer.MAX_VALUE : (Integer) m.get("rollNo"))
                .thenComparing(m -> String.valueOf(m.get("name"))));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("published", published(year, semester, className, section));
        out.put("rows", rows);
        return out;
    }

    private static Map<String, Object> row(String id, String name, String adm, Integer roll, boolean registered) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("studentId", id);
        m.put("name", name);
        m.put("admissionNo", adm);
        m.put("rollNo", roll);
        m.put("registered", registered);
        return m;
    }

    public Map<String, Object> save(String year, int semester, String className, String section, List<Entry> entries) {
        synchronized (LOCK) {
            check(year, semester, className);
            className = clean(className);
            section = clean(section);
            notPublished(year, semester, className, section);
            if (entries == null || entries.isEmpty()) throw new IllegalArgumentException("Choose at least one student.");

            Map<String, Registration> all = new HashMap<>();
            for (Registration r : registrations.findByYearAndSemester(year, semester)) all.put(r.studentId, r);
            List<Registration> changed = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            int created = 0;
            for (Entry e : entries) {
                if (e.studentId == null || !seen.add(e.studentId)) throw new IllegalArgumentException("The same student was sent twice.");
                if (e.rollNo != null && e.rollNo < 1) throw new IllegalArgumentException("Roll numbers start at 1.");
                Registration r = all.get(e.studentId);
                if (r != null && !(r.className.equals(className) && r.section.equals(section)))
                    throw new IllegalArgumentException(r.studentName + " is already registered in " + (r.className + " " + r.section).trim() + " for this semester. Remove that registration first.");
                if (r == null) {
                    Student s = students.findById(e.studentId).orElseThrow(() -> new IllegalArgumentException("Student not found. Reload the page."));
                    r = make(year, semester, className, section, s);
                    all.put(s.id, r);
                    created++;
                }
                r.rollNo = e.rollNo == null ? 0 : e.rollNo;
                changed.add(r);
            }
            List<Registration> inSection = new ArrayList<>();
            for (Registration r : all.values()) if (r.className.equals(className) && r.section.equals(section)) inSection.add(r);
            assignRolls(inSection);
            registrations.saveAll(changed);
            live.changed("registration", year, semester, className, section);
            return Map.of("created", created, "saved", changed.size());
        }
    }

    private static Registration make(String year, int semester, String className, String section, Student s) {
        Registration r = new Registration();
        r.id = Registration.id(year, semester, s.id);
        r.year = year;
        r.semester = semester;
        r.studentId = s.id;
        r.studentName = s.name;
        r.admissionNo = s.admissionNo;
        r.className = className;
        r.section = section;
        r.registeredOn = LocalDate.now().toString();
        return r;
    }

    /** Gives students with roll number 0 the next numbers in name order, and refuses duplicates. */
    private static void assignRolls(List<Registration> section) {
        Map<Integer, String> used = new HashMap<>();
        int max = 0;
        for (Registration r : section) {
            if (r.rollNo == 0) continue;
            String other = used.put(r.rollNo, r.studentName);
            if (other != null) throw new IllegalArgumentException("Roll number " + r.rollNo + " is given to both " + other + " and " + r.studentName + ".");
            max = Math.max(max, r.rollNo);
        }
        List<Registration> open = new ArrayList<>(section);
        open.removeIf(r -> r.rollNo != 0);
        open.sort(Comparator.comparing((Registration r) -> String.valueOf(r.studentName)).thenComparing(r -> r.studentId));
        for (Registration r : open) r.rollNo = ++max;
    }

    public void remove(String year, int semester, String studentId) {
        synchronized (LOCK) {
            Registration r = registrations.findById(Registration.id(year, semester, studentId)).orElseThrow(() -> new IllegalArgumentException("This registration no longer exists."));
            notPublished(year, semester, r.className, r.section);
            if (marks.existsByExamAndStudentId(Mark.semesterExam(year, semester), studentId))
                throw new IllegalArgumentException(r.studentName + " already has marks this semester. Clear those marks before removing the registration.");
            registrations.deleteById(r.id);
            live.changed("registration", year, semester, r.className, r.section);
        }
    }

    /** Registers everyone from semester 1 into semester 2 with the same roll numbers, and copies the subjects if none are set. */
    public Map<String, Object> carryForward(String year, String className, String section) {
        synchronized (LOCK) {
            check(year, 1, className);
            className = clean(className);
            section = clean(section);
            notPublished(year, 2, className, section);
            List<Registration> from = registrations.findByYearAndSemesterAndClassNameAndSection(year, 1, className, section);
            if (from.isEmpty()) throw new IllegalArgumentException("No one is registered in semester 1 for this class.");
            from.sort(Comparator.comparingInt(r -> r.rollNo));
            Set<String> done = new HashSet<>();
            Set<Integer> rolls = new HashSet<>();
            List<Registration> inSection = new ArrayList<>();
            for (Registration r : registrations.findByYearAndSemester(year, 2)) {
                done.add(r.studentId);
                if (r.className.equals(className) && r.section.equals(section)) { rolls.add(r.rollNo); inSection.add(r); }
            }
            List<Registration> made = new ArrayList<>();
            for (Registration r : from) {
                if (done.contains(r.studentId)) continue;
                Student s = students.findById(r.studentId).orElse(null);
                if (s == null || "LEFT".equals(s.status)) continue;
                Registration n = make(year, 2, className, section, s);
                n.rollNo = rolls.add(r.rollNo) ? r.rollNo : 0;
                made.add(n);
                inSection.add(n);
            }
            assignRolls(inSection);
            registrations.saveAll(made);
            if (!plans.existsById(SubjectPlan.id(year, 2, className))) {
                SubjectPlan p = plan(year, 1, className);
                if (!p.subjects.isEmpty()) savePlan(year, 2, className, p.subjects);
            }
            live.changed("registration", year, 2, className, section);
            return Map.of("created", made.size());
        }
    }

    /** Moves students to a class in the next academic year and registers them for its semester 1. */
    public Map<String, Object> promote(String fromYear, List<String> studentIds, String toClass, String toSection) {
        synchronized (LOCK) {
            String toYear = AcademicTerms.next(fromYear);
            check(toYear, 1, toClass);
            toClass = clean(toClass);
            toSection = clean(toSection);
            notPublished(toYear, 1, toClass, toSection);
            if (studentIds == null || studentIds.isEmpty()) throw new IllegalArgumentException("Choose at least one student to promote.");
            Set<String> done = new HashSet<>();
            List<Registration> inSection = new ArrayList<>();
            for (Registration r : registrations.findByYearAndSemester(toYear, 1)) {
                done.add(r.studentId);
                if (r.className.equals(toClass) && r.section.equals(toSection)) inSection.add(r);
            }
            List<Registration> made = new ArrayList<>();
            List<Student> moved = new ArrayList<>();
            for (String id : studentIds) {
                if (!done.add(id)) continue;
                Student s = students.findById(id).orElse(null);
                if (s == null) continue;
                s.className = toClass;
                s.section = toSection;
                moved.add(s);
                Registration n = make(toYear, 1, toClass, toSection, s);
                made.add(n);
                inSection.add(n);
            }
            assignRolls(inSection);
            registrations.saveAll(made);
            students.saveAll(moved);
            live.changed("registration", toYear, 1, toClass, toSection);
            return Map.of("promoted", made.size(), "skipped", studentIds.size() - made.size(), "year", toYear);
        }
    }

    /** One row per class and section for a year: how many are registered and whether each result is out. */
    public List<Map<String, Object>> overview(String year) {
        AcademicTerms.startYear(year);
        Map<String, Map<String, Object>> map = new TreeMap<>(AcademicService::natural);
        for (Student s : students.findAll()) {
            if (!s.studiesIn(year)) continue;
            add(map, clean(s.className), clean(s.section), "students");
        }
        for (Registration r : registrations.findByYear(year)) add(map, r.className, r.section, "semester" + r.semester);
        for (ResultSheet s : sheets.findByYear(year)) {
            Map<String, Object> m = map.get(s.className + " " + s.section);
            if (m != null && s.published) m.put("published" + s.semester, true);
        }
        for (SubjectPlan p : plans.findByYear(year)) {
            for (Map<String, Object> m : map.values()) if (m.get("className").equals(p.className)) m.put("subjects" + p.semester, p.subjects.size());
        }
        return new ArrayList<>(map.values());
    }

    private static void add(Map<String, Map<String, Object>> map, String className, String section, String count) {
        Map<String, Object> m = map.computeIfAbsent(className + " " + section, k -> {
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("className", className);
            n.put("section", section);
            for (String c : new String[]{"students", "semester1", "semester2", "subjects1", "subjects2"}) n.put(c, 0);
            n.put("published1", false);
            n.put("published2", false);
            return n;
        });
        m.put(count, (Integer) m.get(count) + 1);
    }

    /** Sorts 2 before 10. */
    static int natural(String a, String b) {
        String x = a.replaceAll("^\\D+", ""), y = b.replaceAll("^\\D+", "");
        String nx = x.replaceAll("\\D.*$", ""), ny = y.replaceAll("\\D.*$", "");
        boolean startsWithNumber = !a.isEmpty() && Character.isDigit(a.charAt(0)) && !b.isEmpty() && Character.isDigit(b.charAt(0));
        if (startsWithNumber && !nx.equals(ny) && nx.length() < 9 && ny.length() < 9) {
            int c = Integer.compare(Integer.parseInt(nx), Integer.parseInt(ny));
            if (c != 0) return c;
        }
        return a.compareTo(b);
    }

    // ---- subjects ----

    public SubjectPlan plan(String year, int semester, String className) {
        check(year, semester, className);
        String id = SubjectPlan.id(year, semester, clean(className));
        return plans.findById(id).orElseGet(() -> {
            SubjectPlan p = new SubjectPlan();
            p.id = id;
            p.year = year;
            p.semester = semester;
            p.className = clean(className);
            return p;
        });
    }

    public SubjectPlan savePlan(String year, int semester, String className, List<Subject> subjects) {
        synchronized (LOCK) {
            SubjectPlan p = plan(year, semester, className);
            for (ResultSheet s : sheets.findByYearAndSemesterAndClassName(year, semester, p.className))
                if (s.published) throw new IllegalArgumentException("The result of " + (s.className + " " + s.section).trim() + " is published. Reopen it before changing subjects.");
            if (subjects == null || subjects.isEmpty()) throw new IllegalArgumentException("Add at least one subject.");
            Map<String, Subject> byName = new HashMap<>();
            Set<String> lower = new HashSet<>();
            for (Subject s : subjects) {
                s.name = clean(s.name);
                if (s.name.isEmpty() || s.name.length() > 40 || s.name.contains("|")) throw new IllegalArgumentException("Subject names need 1 to 40 letters and cannot contain |.");
                if (!lower.add(s.name.toLowerCase())) throw new IllegalArgumentException(s.name + " is in the list twice.");
                if (!(s.examMax > 0 && s.examMax <= 1000) || !(s.internalMax >= 0 && s.internalMax <= 1000))
                    throw new IllegalArgumentException("Check the maximum marks for " + s.name + ".");
                byName.put(s.name, s);
            }
            // Marks already entered must still fit, and their stored maximum follows the new plan.
            List<String> ids = new ArrayList<>();
            for (Registration r : registrations.findByYearAndSemesterAndClassName(year, semester, p.className)) ids.add(r.studentId);
            List<Mark> existing = ids.isEmpty() ? List.of() : marks.findByExamAndStudentIdIn(Mark.semesterExam(year, semester), ids);
            for (Mark m : existing) {
                Subject s = byName.get(m.subject);
                if (s == null) throw new IllegalArgumentException("Marks are already entered for " + m.subject + ". Clear them before removing or renaming it.");
                if ((m.internal != null && m.internal > s.internalMax) || (m.examScore != null && m.examScore > s.examMax))
                    throw new IllegalArgumentException("Some " + m.subject + " marks are already higher than the new maximum.");
                total(m, s);
            }
            p.subjects = new ArrayList<>(subjects);
            plans.save(p);
            marks.saveAll(existing);
            live.changed("subjects", year, semester, p.className, null);
            return p;
        }
    }

    /** score and max cover only what has been entered, so averages elsewhere are not pulled down by half-filled marks. */
    static void total(Mark m, Subject s) {
        double score = 0, max = 0;
        if (m.internal != null) { score += m.internal; max += s.internalMax; }
        if (m.absent) max += s.examMax;
        else if (m.examScore != null) { score += m.examScore; max += s.examMax; }
        m.score = ResultCalculator.round2(score);
        m.max = max;
    }

    // ---- checks ----

    boolean isRegistered(String year, int semester, String studentId) {
        return registrations.existsById(Registration.id(year, semester, studentId));
    }

    boolean published(String year, int semester, String className, String section) {
        return sheets.findById(ResultSheet.id(year, semester, className, section)).map(s -> s.published).orElse(false);
    }

    void notPublished(String year, int semester, String className, String section) {
        if (published(year, semester, className, section))
            throw new IllegalArgumentException("The semester " + semester + " result of " + (className + " " + section).trim() + " is published and locked. Reopen it first.");
    }

    static void check(String year, int semester, String className) {
        AcademicTerms.startYear(year);
        AcademicTerms.checkSemester(semester);
        if (clean(className).isEmpty() || className.contains("|")) throw new IllegalArgumentException("Enter the class.");
    }

    static String clean(String s) {
        return s == null ? "" : s.trim();
    }
}
