package com.zavetra.school.service;

import com.zavetra.school.model.FeeClaim;
import com.zavetra.school.model.FeeRecord;
import com.zavetra.school.model.Payment;
import com.zavetra.school.model.PortalAccess;
import com.zavetra.school.model.PortalSession;
import com.zavetra.school.model.SchoolSettings;
import com.zavetra.school.model.Student;
import com.zavetra.school.repo.Repos.PortalAccessRepository;
import com.zavetra.school.repo.Repos.PortalSessionRepository;
import com.zavetra.school.repo.Repos.StudentRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/** Student sign-in, and what a signed-in student may see. Every read takes the student from the session, never from the request. */
@Service
public class PortalService {
    public static final Duration SESSION = Duration.ofHours(8);
    static final int MAX_TRIES = 5;
    static final Duration LOCK_TIME = Duration.ofMinutes(15);
    private static final String WRONG = "The admission number or PIN is not correct.";

    /** Not signed in, or the sign-in was refused. */
    public static class Denied extends RuntimeException {
        public Denied(String message) { super(message); }
    }

    private final PortalAccessRepository access;
    private final PortalSessionRepository sessions;
    private final StudentRepository students;
    private final AcademicService academics;
    private final ResultService results;
    private final FinanceService finance;
    private final ClaimService claims;

    public PortalService(PortalAccessRepository access, PortalSessionRepository sessions, StudentRepository students,
                         AcademicService academics, ResultService results, FinanceService finance, ClaimService claims) {
        this.access = access;
        this.sessions = sessions;
        this.students = students;
        this.academics = academics;
        this.results = results;
        this.finance = finance;
        this.claims = claims;
    }

    // ---- staff ----

    /** Makes a new PIN and signs the student out everywhere. The PIN is returned once and cannot be read again. */
    public Map<String, Object> newPin(String studentId) {
        Student s = students.findById(studentId).orElseThrow(() -> new IllegalArgumentException("Student not found."));
        if (FinanceService.blank(s.admissionNo)) throw new IllegalArgumentException("This student has no admission number, which is needed to sign in.");
        if (students.findByAdmissionNoIgnoreCase(s.admissionNo).size() > 1)
            throw new IllegalArgumentException("Admission number " + s.admissionNo + " is used by more than one student. Correct it first.");
        String pin = String.format("%06d", Secrets.RANDOM.nextInt(1_000_000));
        PortalAccess a = new PortalAccess();
        a.id = s.id;
        a.salt = Secrets.salt();
        a.hash = Secrets.hash(pin, a.salt);
        a.createdAt = FinanceService.now();
        synchronized (this) {
            access.save(a);
            sessions.deleteByStudentId(s.id);
        }
        return Map.of("name", s.name, "admissionNo", s.admissionNo, "pin", pin);
    }

    /** Which students can sign in, without any PIN data. */
    public List<Map<String, Object>> list() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (PortalAccess a : access.findAll()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("studentId", a.id);
            m.put("lastLogin", a.lastLogin);
            out.add(m);
        }
        return out;
    }

    public synchronized void remove(String studentId) {
        access.deleteById(studentId);
        sessions.deleteByStudentId(studentId);
    }

    // ---- sign-in ----

    /** Returns the value for the session cookie. Tries are counted under one lock, so parallel guesses cannot pass the limit. */
    public synchronized String login(String admissionNo, String pin) {
        if (FinanceService.blank(admissionNo) || FinanceService.blank(pin)) throw new IllegalArgumentException("Enter the admission number and PIN.");
        List<Student> found = students.findByAdmissionNoIgnoreCase(admissionNo.trim());
        PortalAccess a = found.size() == 1 ? access.findById(found.get(0).id).orElse(null) : null;
        if (a == null) throw new Denied(WRONG);
        Instant now = Instant.now();
        if (a.lockedUntil != null && now.isBefore(a.lockedUntil)) throw new Denied("Too many wrong tries. Try again after 15 minutes, or ask the school office for a new PIN.");
        String given = pin.trim();
        boolean ok = given.length() <= 12 && Secrets.matches(given, a.salt, a.hash);
        if (!ok) {
            a.failed++;
            if (a.failed >= MAX_TRIES) { a.failed = 0; a.lockedUntil = now.plus(LOCK_TIME); }
            access.save(a);
            throw new Denied(WRONG);
        }
        a.failed = 0;
        a.lockedUntil = null;
        a.lastLogin = FinanceService.now();
        access.save(a);
        sessions.deleteByExpiresAtBefore(now);
        String token = Secrets.token();
        PortalSession s = new PortalSession();
        s.id = Secrets.sha(token);
        s.studentId = a.id;
        s.expiresAt = now.plus(SESSION);
        sessions.save(s);
        return token;
    }

    public void logout(String token) { if (!FinanceService.blank(token)) sessions.deleteById(Secrets.sha(token)); }

    /** The signed-in student, or Denied. */
    public Student require(String token) {
        PortalSession s = FinanceService.blank(token) ? null : sessions.findById(Secrets.sha(token)).orElse(null);
        if (s == null || !Instant.now().isBefore(s.expiresAt)) throw new Denied("Sign in to continue.");
        return students.findById(s.studentId).orElseThrow(() -> new Denied("Sign in to continue."));
    }

    // ---- what a student sees ----

    public Map<String, Object> me(Student s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", s.name);
        m.put("admissionNo", s.admissionNo);
        m.put("className", (s.className + " " + AcademicService.clean(s.section)).trim());
        m.put("schoolName", academics.settings().schoolName);
        return m;
    }

    /** Published results only. */
    public List<Map<String, Object>> results(Student s) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : results.history(s.id)) {
            if (!Boolean.TRUE.equals(r.get("published"))) continue;
            boolean year = Integer.valueOf(2).equals(r.get("semester"))
                    && Boolean.TRUE.equals(results.marksheets((String) r.get("year"), 0, "", "", s.id).get("published"));
            r.put("fullYear", year);
            out.add(r);
        }
        return out;
    }

    public Map<String, Object> marksheet(Student s, String year, int semester) {
        Map<String, Object> m = results.marksheets(year, semester, "", "", s.id);
        if (!Boolean.TRUE.equals(m.get("published"))) throw new IllegalArgumentException("This result is not published yet.");
        return m;
    }

    /** The fee account without staff notes, approvals or cancelled bills. */
    public Map<String, Object> fees(Student s) {
        Map<String, Object> all = finance.ledger(s.id);
        List<Map<String, Object>> bills = new ArrayList<>();
        for (Object o : (List<?>) all.get("bills")) {
            Map<?, ?> row = (Map<?, ?>) o;
            FeeRecord b = (FeeRecord) row.get("bill");
            if (b.cancelled) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", b.id);
            m.put("term", b.term);
            m.put("year", b.year);
            m.put("dueDate", b.dueDate);
            m.put("lines", b.lines.stream().map(l -> Map.of("head", l.head, "amount", l.net())).toList());
            m.put("amount", b.amount);
            m.put("paid", b.paid);
            m.put("balance", row.get("balance"));
            m.put("lateFee", row.get("lateFee"));
            bills.add(m);
        }
        List<Map<String, Object>> receipts = new ArrayList<>();
        for (Object o : (List<?>) all.get("payments")) {
            Payment p = (Payment) o;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.id);
            m.put("receiptNo", p.receiptNo);
            m.put("date", p.date);
            m.put("kind", p.kind);
            m.put("mode", p.mode);
            m.put("amount", p.amount);
            m.put("status", p.status);
            m.put("clearancePending", p.clearancePending);
            receipts.add(m);
        }
        SchoolSettings set = academics.settings();
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : List.of("balance", "lateFee", "overdue", "netPaid")) out.put(k, all.get(k));
        out.put("bills", bills);
        out.put("payments", receipts);
        out.put("claims", claims.of(s.id));
        out.put("upiId", set.upiId);
        out.put("upiName", FinanceService.blank(set.upiName) ? set.schoolName : set.upiName);
        return out;
    }

    public FeeClaim claim(Student s, ClaimService.Request r) { return claims.submit(s, r); }

    public Map<String, Object> receipt(Student s, String id) {
        Map<String, Object> m = finance.receipt(id);
        Payment p = (Payment) m.get("payment");
        // A student made from an application keeps the application's id.
        if (!s.id.equals(p.studentId) && !s.id.equals(p.applicationId)) throw new IllegalArgumentException("Receipt not found.");
        if (!Payment.REFUND.equals(p.kind)) p.note = null;
        return m;
    }
}
