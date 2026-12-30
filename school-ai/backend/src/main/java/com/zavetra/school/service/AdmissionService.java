package com.zavetra.school.service;

import com.zavetra.school.model.Application;
import com.zavetra.school.model.ClassFees;
import com.zavetra.school.model.FeeAccount;
import com.zavetra.school.model.FeePlan;
import com.zavetra.school.model.FeeRecord;
import com.zavetra.school.model.Payment;
import com.zavetra.school.model.Student;
import com.zavetra.school.repo.Repos.ApplicationRepository;
import com.zavetra.school.repo.Repos.PaymentRepository;
import com.zavetra.school.repo.Repos.StudentRepository;
import com.zavetra.school.service.FinanceService.PaymentRequest;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Service;

/**
 * Admissions: enquiry, application, documents, test, offer or waitlist, and admission. RTE applicants pay nothing and are
 * not tested, because the Right to Education Act does not allow fees or screening for those seats. Missing documents are
 * shown but do not stop an admission, because the Act does not allow refusing a child for a missing certificate.
 */
@Service
public class AdmissionService {
    private static final Map<String, Set<String>> ALLOWED = Map.of(
            Application.TEST, Set.of(Application.APPLIED, Application.TEST, Application.WAITLISTED),
            Application.OFFERED, Set.of(Application.APPLIED, Application.TEST, Application.WAITLISTED, Application.OFFERED),
            Application.WAITLISTED, Set.of(Application.APPLIED, Application.TEST, Application.OFFERED),
            Application.REJECTED, Set.of(Application.APPLIED, Application.TEST, Application.WAITLISTED, Application.OFFERED),
            Application.WITHDRAWN, Set.of(Application.ENQUIRY, Application.APPLIED, Application.TEST, Application.WAITLISTED, Application.OFFERED),
            Application.APPLIED, Set.of(Application.REJECTED, Application.WITHDRAWN));

    private final ApplicationRepository applications;
    private final StudentRepository students;
    private final PaymentRepository payments;
    private final FinanceService finance;
    private final AcademicService academics;
    private final LiveUpdates live;

    public AdmissionService(ApplicationRepository applications, StudentRepository students, PaymentRepository payments,
                            FinanceService finance, AcademicService academics, LiveUpdates live) {
        this.applications = applications;
        this.students = students;
        this.payments = payments;
        this.finance = finance;
        this.academics = academics;
        this.live = live;
    }

    private static IllegalArgumentException bad(String m) { return new IllegalArgumentException(m); }

    private Application save(Application a, String event) {
        if (event != null) a.events.add(new Application.Event(FinanceService.now(), event));
        Application s = applications.save(a);
        live.changed("admissions", a.year, 0, a.className, null);
        return s;
    }

    private Application find(String id) { return applications.findById(id).orElseThrow(() -> bad("Application not found.")); }

    // ---- enquiry and application ----

    private void check(Application a, boolean full) {
        AcademicService.check(a.year, 1, a.className);
        a.className = AcademicService.clean(a.className);
        a.childName = AcademicService.clean(a.childName);
        a.phone = a.phone == null ? "" : a.phone.replaceAll("[\\s-]", "").replaceFirst("^(\\+91|0)(?=\\d{10}$)", "");
        if (a.childName.isEmpty()) throw bad("Enter the child's name.");
        if (!a.phone.matches("[6-9]\\d{9}")) throw bad("Enter a 10-digit mobile number.");
        if (!Set.of(FeeAccount.GENERAL, FeeAccount.SIBLING, FeeAccount.STAFF, FeeAccount.RTE).contains(a.category)) throw bad("Choose a category.");
        if (!FinanceService.blank(a.dateOfBirth) && !FinanceService.date(a.dateOfBirth, "the date of birth").isBefore(LocalDate.now()))
            throw bad("The date of birth must be in the past.");
        if (FeeAccount.SIBLING.equals(a.category)) {
            String no = AcademicService.clean(a.siblingAdmissionNo);
            if (no.isEmpty()) throw bad("Enter the admission number of the brother or sister.");
            if (students.findAll().stream().noneMatch(s -> no.equalsIgnoreCase(AcademicService.clean(s.admissionNo)) && !"LEFT".equals(s.status)))
                throw bad("No current student has admission number " + no + ".");
        }
        if (full) {
            if (FinanceService.blank(a.dateOfBirth)) throw bad("Enter the date of birth.");
            if (FinanceService.blank(a.guardianName) && FinanceService.blank(a.motherName)) throw bad("Enter the name of a parent or guardian.");
        }
    }

    public Application enquire(Application in) {
        synchronized (AcademicService.LOCK) {
            check(in, false);
            Application a = new Application();
            a.year = in.year;
            a.createdOn = LocalDate.now().toString();
            copy(in, a);
            for (Application x : applications.findByYear(a.year))
                if (x.phone.equals(a.phone) && x.childName.equalsIgnoreCase(a.childName) && !Set.of(Application.REJECTED, Application.WITHDRAWN).contains(x.status))
                    throw bad(a.childName + " is already in the list as " + x.number + ".");
            a.number = String.format("APP/%s/%04d", a.year, finance.next("application " + a.year));
            boolean first = Set.of("nursery", "lkg", "ukg", "1", "i", "pre kg", "prekg").contains(a.className.toLowerCase());
            for (String d : first ? new String[]{"Birth certificate", "Address proof", "Child's photo", "Parents' photos", "Aadhaar copy seen"}
                    : new String[]{"Birth certificate", "Address proof", "Child's photo", "Parents' photos", "Aadhaar copy seen", "Last report card", "Transfer certificate"})
                a.documents.put(d, "PENDING");
            if (FeeAccount.RTE.equals(a.category)) a.documents.put("RTE allotment letter", "PENDING");
            return save(a, "Enquiry added");
        }
    }

    private static void copy(Application from, Application to) {
        to.className = from.className;
        to.childName = from.childName;
        to.dateOfBirth = FinanceService.blank(from.dateOfBirth) ? null : from.dateOfBirth;
        to.gender = from.gender;
        to.guardianName = from.guardianName;
        to.motherName = from.motherName;
        to.phone = from.phone;
        to.email = from.email;
        to.address = from.address;
        to.category = from.category;
        to.siblingAdmissionNo = from.siblingAdmissionNo;
        to.previousSchool = from.previousSchool;
        to.source = from.source;
        to.notes = from.notes;
        to.followUpOn = FinanceService.blank(from.followUpOn) ? null : from.followUpOn;
    }

    public Application update(String id, Application in) {
        synchronized (AcademicService.LOCK) {
            Application a = find(id);
            if (Application.ADMITTED.equals(a.status)) throw bad("This child is already admitted. Change the student record instead.");
            in.year = a.year;
            check(in, !Application.ENQUIRY.equals(a.status));
            if (Application.OFFERED.equals(a.status) && !(in.className.equals(a.className) && in.category.equals(a.category)))
                throw bad("An offer is open. Move the application to the waitlist before changing the class or category.");
            copy(in, a);
            if (FeeAccount.RTE.equals(a.category)) a.documents.putIfAbsent("RTE allotment letter", "PENDING");
            return save(a, null);
        }
    }

    /** Turns an enquiry into an application. The form fee is taken here, except for RTE. */
    public Application apply(String id, PaymentRequest pay) {
        synchronized (AcademicService.LOCK) {
            Application a = find(id);
            if (!Application.ENQUIRY.equals(a.status)) throw bad("This application is already submitted.");
            check(a, true);
            long fee = FeeAccount.RTE.equals(a.category) ? 0 : finance.plan(a.year).applicationFee;
            String text = "Application submitted";
            if (fee > 0) {
                if (pay == null) throw bad("Collect the application fee of Rs " + fee + ".");
                pay.amount = fee;
                Payment p = finance.collectApplicationFee(pay, a.id, a.childName, a.className);
                text += ", fee of Rs " + fee + " received (" + p.receiptNo + ")";
            }
            a.status = Application.APPLIED;
            return save(a, text);
        }
    }

    public Application document(String id, String name, String state) {
        synchronized (AcademicService.LOCK) {
            Application a = find(id);
            if (!a.documents.containsKey(name) || !Set.of("PENDING", "RECEIVED", "VERIFIED").contains(state)) throw bad("Unknown document.");
            a.documents.put(name, state);
            return save(a, name + ": " + state.toLowerCase());
        }
    }

    // ---- decisions ----

    public static class Move {
        public String status;
        public String date;
        public Double score;
        public Double max;
        public String remark;
        public String reason;
    }

    public Application move(String id, Move m) {
        synchronized (AcademicService.LOCK) {
            Application a = find(id);
            if (m.status == null || !ALLOWED.containsKey(m.status) || !ALLOWED.get(m.status).contains(a.status))
                throw bad("This step is not possible while the application is " + a.status.toLowerCase() + ".");
            String reason = AcademicService.clean(m.reason);
            String text;
            switch (m.status) {
                case Application.TEST -> {
                    if (FeeAccount.RTE.equals(a.category)) throw bad("RTE applicants cannot be tested or interviewed.");
                    if (m.score == null) {
                        a.testOn = FinanceService.date(m.date, "the test").toString();
                        a.testScore = null;
                        text = "Test or interaction set for " + a.testOn;
                    } else {
                        if (a.testOn == null) throw bad("Set the test date first.");
                        if (m.max == null || !(m.max > 0) || !(m.score >= 0 && m.score <= m.max)) throw bad("The score must be between 0 and the maximum.");
                        a.testScore = m.score;
                        a.testMax = m.max;
                        a.testRemark = AcademicService.clean(m.remark);
                        text = "Test result entered: " + plain(m.score) + " of " + plain(m.max);
                    }
                }
                case Application.OFFERED -> {
                    FeePlan plan = finance.plan(a.year);
                    ClassFees c = finance.classFees(a.year, a.className);
                    if (!FeeAccount.RTE.equals(a.category) && (c.heads.isEmpty() || plan.instalments.isEmpty()))
                        throw bad("Set the fees of class " + a.className + " for " + a.year + " in Fee setup before making an offer.");
                    int age = FeeCalculator.age(a.dateOfBirth, plan.ageAsOn);
                    if (c.minAge > 0 && age < c.minAge)
                        throw bad(a.childName + " will be " + age + " on " + plan.ageAsOn + ". Class " + a.className + " needs " + c.minAge + " completed years.");
                    if (c.seats > 0 && taken(a.year, a.className, a.id) >= c.seats)
                        throw bad("All " + c.seats + " seats in class " + a.className + " are taken or offered. Add this child to the waitlist.");
                    a.offerValidTill = LocalDate.now().plusDays(plan.daysToPay).toString();
                    text = "Seat offered, valid till " + a.offerValidTill;
                }
                case Application.WAITLISTED -> {
                    a.waitlistedOn = LocalDate.now().toString();
                    a.offerValidTill = null;
                    text = "Added to the waitlist";
                }
                case Application.APPLIED -> {
                    text = "Application opened again";
                    boolean paid = payments.findByApplicationId(a.id).stream().anyMatch(p -> Payment.VALID.equals(p.status));
                    if (!paid && !FeeAccount.RTE.equals(a.category) && finance.plan(a.year).applicationFee > 0) {
                        a.status = Application.ENQUIRY;
                        return save(a, "Enquiry opened again");
                    }
                }
                default -> {
                    if (reason.isEmpty()) throw bad("Enter the reason.");
                    a.offerValidTill = null;
                    text = Application.REJECTED.equals(m.status) ? "Not selected" : "Withdrawn by the family";
                }
            }
            a.status = m.status;
            return save(a, text + (reason.isEmpty() ? "" : ": " + reason));
        }
    }

    private static String plain(double v) { return java.math.BigDecimal.valueOf(v).stripTrailingZeros().toPlainString(); }

    private static boolean offerOpen(Application a) {
        return Application.OFFERED.equals(a.status) && a.offerValidTill != null && a.offerValidTill.compareTo(LocalDate.now().toString()) >= 0;
    }

    /** Students of the class plus open offers, without counting the given application. */
    private int taken(String year, String className, String except) {
        int n = finance.inClass(year, className).size();
        for (Application x : applications.findByYear(year)) if (x.className.equals(className) && !x.id.equals(except) && offerOpen(x)) n++;
        return n;
    }

    // ---- admission ----

    public static class Admit {
        public String section;
        public int semester = 1;
        public boolean payInFull;
        public int fromInstalment = 1;
        public String transport;
        public double extraPercent;
        public String concessionReason;
        public String approvedBy;
        public PaymentRequest payment;
    }

    private static FeeAccount account(Application a, Admit in) {
        FeeAccount f = new FeeAccount();
        f.year = a.year;
        f.studentId = a.id;
        f.className = a.className;
        f.category = a.category;
        f.newAdmission = true;
        f.payInFull = in.payInFull;
        f.fromInstalment = in.fromInstalment;
        f.transport = in.transport;
        f.extraPercent = in.extraPercent;
        f.concessionReason = in.concessionReason;
        f.approvedBy = in.approvedBy;
        return f;
    }

    /** Bills the family would get, and the least it must pay now: the one-time fees in the first bill. */
    public Map<String, Object> quote(String id, Admit in) {
        Application a = find(id);
        Map<String, Object> out = new LinkedHashMap<>(finance.preview(account(a, in)));
        out.put("minimum", minimum(a, in));
        return out;
    }

    @SuppressWarnings("unchecked")
    private long minimum(Application a, Admit in) {
        Set<String> once = new HashSet<>();
        for (ClassFees.Head h : finance.classFees(a.year, a.className).heads) if (ClassFees.ONE_TIME.equals(h.type)) once.add(h.name);
        List<FeeRecord> bills = (List<FeeRecord>) finance.preview(account(a, in)).get("bills");
        long n = 0;
        if (!bills.isEmpty()) for (FeeRecord.Line l : bills.get(0).lines) if (once.contains(l.head)) n += l.net();
        return n;
    }

    /**
     * Completes an admission: student record, admission number, class registration, bills and first receipt. Everything is
     * checked first. The student gets the application's id, so if the server stops half way the step can be run again.
     */
    public Map<String, Object> admit(String id, Admit in) {
        synchronized (AcademicService.LOCK) {
            Application a = find(id);
            boolean again = students.existsById(a.id);
            if (Application.ADMITTED.equals(a.status)) throw bad(a.childName + " is already admitted.");
            if (!Application.OFFERED.equals(a.status)) throw bad("Offer a seat before admitting.");
            if (!offerOpen(a)) throw bad("The offer ended on " + a.offerValidTill + ". Offer the seat again.");
            AcademicTerms.checkSemester(in.semester);
            String section = AcademicService.clean(in.section);
            if (section.contains("|")) throw bad("Check the section.");
            academics.notPublished(a.year, in.semester, a.className, section);
            long minimum = minimum(a, in);
            long total = (Long) finance.preview(account(a, in)).get("total");
            boolean pays = in.payment != null && in.payment.amount > 0;
            if (minimum > 0 && (!pays || in.payment.amount < minimum)) throw bad("Collect at least Rs " + minimum + " (the one-time fees) to confirm the seat.");
            if (pays && in.payment.amount > total) throw bad("The amount is more than the year's fee of Rs " + total + ".");
            if (pays && !again) finance.precheck(in.payment);

            Student s = students.findById(a.id).orElseGet(Student::new);
            if (!again) {
                s.id = a.id;
                s.admissionNo = admissionNumber();
                s.joinedOn = LocalDate.now().toString();
                s.joinYear = a.year;
            }
            s.name = a.childName;
            s.className = a.className;
            s.section = section;
            s.dateOfBirth = a.dateOfBirth;
            s.gender = a.gender;
            s.guardianName = a.guardianName;
            s.motherName = a.motherName;
            s.guardianPhone = a.phone;
            s.email = a.email;
            s.address = a.address;
            students.save(s);

            Map<String, Object> out = new LinkedHashMap<>();
            if (finance.ledgerHasNoBills(s.id, a.year)) finance.assign(account(a, in), LocalDate.now());
            if (pays) {
                in.payment.studentId = s.id;
                Payment p = finance.collect(in.payment);
                out.put("receiptId", p.id);
                out.put("receiptNo", p.receiptNo);
            }
            if (!academics.isRegistered(a.year, in.semester, s.id)) {
                AcademicService.Entry e = new AcademicService.Entry();
                e.studentId = s.id;
                academics.save(a.year, in.semester, a.className, section, List.of(e));
            }
            a.status = Application.ADMITTED;
            a.studentId = s.id;
            save(a, "Admitted to " + (a.className + " " + section).trim() + ", admission no. " + s.admissionNo);
            out.put("studentId", s.id);
            out.put("admissionNo", s.admissionNo);
            return out;
        }
    }

    private String admissionNumber() {
        Set<String> used = new HashSet<>();
        for (Student s : students.findAll()) if (s.admissionNo != null) used.add(s.admissionNo.trim().toUpperCase());
        String no;
        do no = String.format("ADM-%04d", finance.next("admission")); while (used.contains(no));
        return no;
    }

    // ---- lists ----

    public Map<String, Object> list(String year) {
        AcademicTerms.startYear(year);
        List<Application> all = new ArrayList<>(applications.findByYear(year));
        all.sort(Comparator.comparing((Application a) -> a.number).reversed());
        Set<String> names = new TreeSet<>(AcademicService::natural);
        for (ClassFees c : finance.allClassFees(year)) names.add(c.className);
        for (Application a : all) names.add(a.className);
        List<Map<String, Object>> seats = new ArrayList<>();
        for (String cls : names) {
            ClassFees c = finance.classFees(year, cls);
            int current = finance.inClass(year, cls).size(), offered = 0, applied = 0, waiting = 0, rte = 0;
            for (Application a : all) {
                if (!a.className.equals(cls)) continue;
                if (offerOpen(a)) offered++;
                if (Set.of(Application.APPLIED, Application.TEST).contains(a.status)) applied++;
                if (Application.WAITLISTED.equals(a.status)) waiting++;
                if (FeeAccount.RTE.equals(a.category) && Application.ADMITTED.equals(a.status)) rte++;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("className", cls);
            m.put("seats", c.seats);
            m.put("students", current);
            m.put("offered", offered);
            m.put("free", c.seats == 0 ? null : Math.max(0, c.seats - current - offered));
            m.put("applied", applied);
            m.put("waiting", waiting);
            m.put("rte", rte);
            seats.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("applications", all);
        out.put("seats", seats);
        return out;
    }

    public Map<String, Object> detail(String id) {
        Application a = find(id);
        FeePlan plan = finance.plan(a.year);
        ClassFees c = finance.classFees(a.year, a.className);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("application", a);
        out.put("applicationFee", FeeAccount.RTE.equals(a.category) ? 0 : plan.applicationFee);
        out.put("age", a.dateOfBirth == null ? null : FeeCalculator.age(a.dateOfBirth, plan.ageAsOn));
        out.put("ageAsOn", plan.ageAsOn);
        out.put("minAge", c.minAge);
        out.put("seats", c.seats);
        out.put("taken", taken(a.year, a.className, a.id));
        out.put("offerOpen", offerOpen(a));
        out.put("transport", plan.transport);
        out.put("instalments", plan.instalments);
        out.put("feesReady", !c.heads.isEmpty() && !plan.instalments.isEmpty());
        out.put("payments", payments.findByApplicationId(id));
        return out;
    }
}
