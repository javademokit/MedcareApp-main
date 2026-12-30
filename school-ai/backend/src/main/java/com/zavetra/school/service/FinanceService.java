package com.zavetra.school.service;

import com.zavetra.school.model.ClassFees;
import com.zavetra.school.model.ClassFees.Head;
import com.zavetra.school.model.Counter;
import com.zavetra.school.model.FeeAccount;
import com.zavetra.school.model.FeePlan;
import com.zavetra.school.model.FeeRecord;
import com.zavetra.school.model.FeeRecord.Line;
import com.zavetra.school.model.Payment;
import com.zavetra.school.model.Payment.Part;
import com.zavetra.school.model.Registration;
import com.zavetra.school.model.Student;
import com.zavetra.school.repo.Repos.ClassFeesRepository;
import com.zavetra.school.repo.Repos.CounterRepository;
import com.zavetra.school.repo.Repos.FeeAccountRepository;
import com.zavetra.school.repo.Repos.FeePlanRepository;
import com.zavetra.school.repo.Repos.FeeRepository;
import com.zavetra.school.repo.Repos.PaymentRepository;
import com.zavetra.school.repo.Repos.RegistrationRepository;
import com.zavetra.school.repo.Repos.StudentRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.stereotype.Service;

/** Fee setup, bills, receipts, refunds and finance reports. */
@Service
public class FinanceService {
    static final Set<String> MODES = Set.of("CASH", "UPI", "CARD", "CHEQUE", "DD", "BANK");
    /** Income-tax rules do not allow cash of two lakh rupees or more from one person in a day. */
    static final long CASH_LIMIT = 200000;

    private final FeePlanRepository plans;
    private final ClassFeesRepository classFees;
    private final FeeAccountRepository accounts;
    private final FeeRepository bills;
    private final PaymentRepository payments;
    private final CounterRepository counters;
    private final StudentRepository students;
    private final RegistrationRepository registrations;
    private final AcademicService academics;
    private final LiveUpdates live;

    public FinanceService(FeePlanRepository plans, ClassFeesRepository classFees, FeeAccountRepository accounts, FeeRepository bills,
                          PaymentRepository payments, CounterRepository counters, StudentRepository students,
                          RegistrationRepository registrations, AcademicService academics, LiveUpdates live) {
        this.plans = plans;
        this.classFees = classFees;
        this.accounts = accounts;
        this.bills = bills;
        this.payments = payments;
        this.counters = counters;
        this.students = students;
        this.registrations = registrations;
        this.academics = academics;
        this.live = live;
    }

    private void changed(String year) { live.changed("fees", year, 0, null, null); }

    static String now() { return LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES).toString(); }

    private static IllegalArgumentException bad(String message) { return new IllegalArgumentException(message); }

    static boolean blank(String s) { return s == null || s.isBlank(); }

    static LocalDate date(String s, String what) {
        try { return LocalDate.parse(s); } catch (RuntimeException e) { throw bad("Enter a valid date for " + what + "."); }
    }

    /** Next number in a series. Callers hold the lock. */
    long next(String series) {
        Counter c = counters.findById(series).orElseGet(() -> { Counter n = new Counter(); n.id = series; return n; });
        c.value++;
        counters.save(c);
        return c.value;
    }

    /** Receipts and bills are numbered by financial year, April to March. */
    static String financialYear(LocalDate d) {
        return AcademicTerms.label(d.getMonthValue() >= 4 ? d.getYear() : d.getYear() - 1);
    }

    String currentYear() { return AcademicTerms.current(LocalDate.now(), academics.settings()); }

    // ---- setup ----

    public FeePlan plan(String year) {
        int start = AcademicTerms.startYear(year);
        return plans.findById(year).orElseGet(() -> {
            FeePlan p = new FeePlan();
            p.id = year;
            p.ageAsOn = start + "-06-01";
            return p;
        });
    }

    public FeePlan savePlan(FeePlan p) {
        synchronized (AcademicService.LOCK) {
            AcademicTerms.startYear(p.id);
            if (p.instalments.isEmpty() || p.instalments.size() > 12) throw bad("Add between 1 and 12 instalments.");
            LocalDate before = null;
            for (FeePlan.Instalment i : p.instalments) {
                i.name = AcademicService.clean(i.name);
                if (i.name.isEmpty()) throw bad("Give every instalment a name.");
                LocalDate d = date(i.dueDate, i.name);
                if (before != null && !d.isAfter(before)) throw bad("Instalment dates must be in order.");
                before = d;
            }
            Set<String> names = new HashSet<>();
            for (FeePlan.Transport t : p.transport) {
                t.name = AcademicService.clean(t.name);
                if (t.name.isEmpty() || !names.add(t.name.toLowerCase())) throw bad("Give every transport option a different name.");
                if (t.amount <= 0) throw bad("Enter the yearly amount for " + t.name + ".");
            }
            for (double v : new double[]{p.siblingPercent, p.staffPercent, p.fullPaymentPercent})
                if (!(v >= 0 && v <= 100)) throw bad("Discounts must be between 0 and 100 percent.");
            if (p.applicationFee < 0 || p.lateFeePerDay < 0 || p.lateFeeMax < 0 || p.lateFeeGraceDays < 0 || p.chequeBounceCharge < 0)
                throw bad("Amounts and days cannot be below zero.");
            if (p.daysToPay < 0 || p.daysToPay > 90) throw bad("Days to pay must be between 0 and 90.");
            date(p.ageAsOn, "the age date");
            FeePlan saved = plans.save(p);
            changed(p.id);
            return saved;
        }
    }

    public ClassFees classFees(String year, String className) {
        AcademicService.check(year, 1, className);
        String cls = AcademicService.clean(className);
        return classFees.findById(ClassFees.id(year, cls)).orElseGet(() -> {
            ClassFees c = new ClassFees();
            c.id = ClassFees.id(year, cls);
            c.year = year;
            c.className = cls;
            return c;
        });
    }

    public List<ClassFees> allClassFees(String year) {
        AcademicTerms.startYear(year);
        List<ClassFees> list = new ArrayList<>(classFees.findByYear(year));
        list.sort((a, b) -> AcademicService.natural(a.className, b.className));
        return list;
    }

    public ClassFees saveClassFees(ClassFees c) {
        synchronized (AcademicService.LOCK) {
            AcademicService.check(c.year, 1, c.className);
            c.className = AcademicService.clean(c.className);
            c.id = ClassFees.id(c.year, c.className);
            if (c.seats < 0 || c.minAge < 0 || c.minAge > 25) throw bad("Check the seats and the minimum age.");
            if (c.heads.isEmpty()) throw bad("Add at least one fee.");
            Set<String> names = new HashSet<>();
            for (Head h : c.heads) {
                h.name = AcademicService.clean(h.name);
                if (h.name.isEmpty() || !names.add(h.name.toLowerCase())) throw bad("Give every fee a different name.");
                if (names.contains("transport") || names.contains("late fee")) throw bad("Transport and Late fee are added automatically. Use another name.");
                if (h.amount <= 0) throw bad("Enter an amount above zero for " + h.name + ".");
                if (!Set.of(ClassFees.ONE_TIME, ClassFees.YEARLY, ClassFees.INSTALMENT).contains(h.type)) throw bad("Choose how " + h.name + " is charged.");
                if (h.refundable && !ClassFees.ONE_TIME.equals(h.type)) throw bad("Only a one-time fee can be a refundable deposit.");
            }
            ClassFees saved = classFees.save(c);
            changed(c.year);
            return saved;
        }
    }

    /** Copies one year's rules and class fees to another year, raising amounts by a percent. Classes already set are kept. */
    public Map<String, Object> copyYear(String from, String to, double increase) {
        synchronized (AcademicService.LOCK) {
            if (!(increase >= 0 && increase <= 100)) throw bad("The increase must be between 0 and 100 percent.");
            FeePlan p = plans.findById(from).orElseThrow(() -> bad("There is no fee setup for " + from + " to copy."));
            int shift = AcademicTerms.startYear(to) - AcademicTerms.startYear(from);
            if (!plans.existsById(to)) {
                p.id = to;
                for (FeePlan.Instalment i : p.instalments) i.dueDate = LocalDate.parse(i.dueDate).plusYears(shift).toString();
                for (FeePlan.Transport t : p.transport) t.amount = raise(t.amount, increase);
                p.ageAsOn = LocalDate.parse(p.ageAsOn).plusYears(shift).toString();
                plans.save(p);
            }
            int copied = 0;
            for (ClassFees c : classFees.findByYear(from)) {
                String id = ClassFees.id(to, c.className);
                if (classFees.existsById(id)) continue;
                c.id = id;
                c.year = to;
                for (Head h : c.heads) h.amount = raise(h.amount, increase);
                classFees.save(c);
                copied++;
            }
            changed(to);
            return Map.of("classes", copied);
        }
    }

    private static long raise(long amount, double percent) { return Math.round(amount * (100 + percent) / 100); }

    // ---- bills ----

    private FeeAccount checked(FeeAccount a) {
        AcademicTerms.startYear(a.year);
        if (!Set.of(FeeAccount.GENERAL, FeeAccount.SIBLING, FeeAccount.STAFF, FeeAccount.RTE).contains(a.category)) throw bad("Choose a fee category.");
        if (!(a.extraPercent >= 0 && a.extraPercent <= 100)) throw bad("The extra concession must be between 0 and 100 percent.");
        if (a.extraPercent > 0 && (blank(a.concessionReason) || blank(a.approvedBy))) throw bad("Enter the reason for the extra concession and who approved it.");
        if (blank(a.transport)) a.transport = null;
        return a;
    }

    public Map<String, Object> preview(FeeAccount a) {
        checked(a);
        List<FeeRecord> list = FeeCalculator.bills(plan(a.year), classFees(a.year, a.className), a, LocalDate.now());
        long total = 0, concession = 0;
        for (FeeRecord b : list) for (Line l : b.lines) { total += l.net(); concession += l.concession; }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bills", list);
        out.put("total", total);
        out.put("concession", concession);
        out.put("concessionPercent", FeeAccount.RTE.equals(a.category) ? 0 : FeeCalculator.concessionPercent(plan(a.year), a));
        out.put("firstBill", list.isEmpty() ? 0 : Math.round(list.get(0).amount));
        return out;
    }

    /**
     * Saves how a student is charged and creates the bills. When run again for the same year, bills without any payment
     * are cancelled and replaced, and bills that already have a payment stay as they are.
     */
    public Map<String, Object> assign(FeeAccount a, LocalDate billedOn) {
        synchronized (AcademicService.LOCK) {
            Student s = student(a.studentId);
            checked(a);
            a.id = FeeAccount.id(a.year, a.studentId);
            List<FeeRecord> wanted = FeeCalculator.bills(plan(a.year), classFees(a.year, a.className), a, billedOn);
            List<FeeRecord> old = new ArrayList<>();
            for (FeeRecord b : billsOf(s.id)) if (a.year.equals(b.year) && b.instalment > 0 && !b.cancelled) old.add(b);
            Set<Integer> kept = new HashSet<>();
            for (FeeRecord b : old) if (b.paid > 0 || b.lateFeeCharged > 0) kept.add(b.instalment);
            boolean paidInFull = old.stream().anyMatch(b -> kept.contains(b.instalment) && "Full year".equals(b.term));
            if (paidInFull || (a.payInFull && !kept.isEmpty()))
                throw bad("A payment is already made on this year's bills, so the instalment plan cannot change now.");
            for (FeeRecord b : old) {
                if (kept.contains(b.instalment)) continue;
                b.cancelled = true;
                b.cancelReason = "Replaced when the fee plan changed";
            }
            accounts.save(a);
            bills.saveAll(old);
            int made = 0;
            for (FeeRecord b : wanted) {
                if (kept.contains(b.instalment)) continue;
                number(b, billedOn);
                bills.save(b);
                made++;
            }
            changed(a.year);
            return Map.of("created", made, "kept", kept.size());
        }
    }

    private void number(FeeRecord b, LocalDate on) {
        String fy = financialYear(on);
        b.id = null;
        b.billedOn = on.toString();
        b.billNo = String.format("BILL/%s/%05d", fy, next("bill " + fy));
    }

    /** Bills every student of a class who has none for the year. They are treated as continuing students with no concession. */
    public Map<String, Object> billClass(String year, String className, LocalDate on) {
        synchronized (AcademicService.LOCK) {
            String cls = AcademicService.clean(className);
            AcademicService.check(year, 1, cls);
            Set<String> have = new HashSet<>();
            for (FeeAccount a : accounts.findByYear(year)) have.add(a.studentId);
            int done = 0, already = 0;
            for (Student s : inClass(year, cls)) {
                if (have.contains(s.id)) { already++; continue; }
                FeeAccount a = new FeeAccount();
                a.year = year;
                a.studentId = s.id;
                a.className = cls;
                // Last year's category and transport carry on. An extra concession needs approval again.
                accounts.findById(FeeAccount.id(AcademicTerms.label(AcademicTerms.startYear(year) - 1), s.id)).ifPresent(p -> {
                    a.category = p.category;
                    if (p.transport != null && plan(year).transport.stream().anyMatch(t -> t.name.equals(p.transport))) a.transport = p.transport;
                });
                assign(a, on);
                done++;
            }
            return Map.of("billed", done, "already", already);
        }
    }

    /** Students registered in a class for a year, plus students now in the class when the year is the current one. */
    List<Student> inClass(String year, String className) {
        Map<String, Student> all = new HashMap<>();
        for (Student s : students.findAll()) if (s.studiesIn(year)) all.put(s.id, s);
        Map<String, Student> out = new LinkedHashMap<>();
        Set<String> registered = new HashSet<>();
        for (Registration r : registrations.findByYear(year)) {
            registered.add(r.studentId);
            if (r.className.equals(className) && all.containsKey(r.studentId)) out.put(r.studentId, all.get(r.studentId));
        }
        if (year.equals(AcademicTerms.current(LocalDate.now(), academics.settings())))
            for (Student s : all.values()) if (!registered.contains(s.id) && className.equals(AcademicService.clean(s.className))) out.put(s.id, s);
        return new ArrayList<>(out.values());
    }

    public FeeRecord addCharge(String studentId, String name, long amount, String dueDate) {
        synchronized (AcademicService.LOCK) {
            Student s = student(studentId);
            if (blank(name)) throw bad("Enter what the charge is for.");
            if (amount <= 0) throw bad("Enter an amount above zero.");
            LocalDate due = date(dueDate, "the due date");
            FeeRecord b = new FeeRecord();
            b.studentId = s.id;
            b.year = AcademicTerms.current(LocalDate.now(), academics.settings());
            b.term = name.trim();
            b.dueDate = due.toString();
            Line l = new Line();
            l.head = name.trim();
            l.amount = amount;
            b.lines.add(l);
            b.total();
            number(b, LocalDate.now());
            bills.save(b);
            changed(b.year);
            return b;
        }
    }

    public void cancelBill(String id, String reason) {
        synchronized (AcademicService.LOCK) {
            FeeRecord b = read(bills.findById(id).orElseThrow(() -> bad("Bill not found.")));
            if (b.cancelled) throw bad("This bill is already cancelled.");
            if (b.paid > 0) throw bad("This bill has a payment. Cancel the receipt first.");
            if (blank(reason)) throw bad("Enter the reason for cancelling this bill.");
            b.cancelled = true;
            b.cancelReason = reason.trim();
            bills.save(b);
            changed(b.year);
        }
    }

    private Student student(String id) {
        return students.findById(id == null ? "" : id).orElseThrow(() -> bad("Student not found."));
    }

    /** Fills in the line that bills from before this module do not have. */
    private static FeeRecord read(FeeRecord b) {
        if (b.lines == null || b.lines.isEmpty()) {
            b.lines = new ArrayList<>();
            Line l = new Line();
            l.head = blank(b.term) ? "Fee" : b.term;
            l.amount = Math.round(b.amount);
            l.paid = Math.round(b.paid);
            b.lines.add(l);
            b.total();
        }
        return b;
    }

    private List<FeeRecord> billsOf(String studentId) {
        List<FeeRecord> list = new ArrayList<>();
        for (FeeRecord b : bills.findByStudentId(studentId)) list.add(read(b));
        list.sort(Comparator.comparing((FeeRecord b) -> b.dueDate == null ? "" : b.dueDate).thenComparing(b -> b.billNo == null ? "" : b.billNo));
        return list;
    }

    // ---- receipts ----

    public static class PaymentRequest {
        /** Made by the screen once per payment, so a repeated click returns the same receipt. */
        public String requestId;
        public String studentId;
        public long amount;
        public String mode;
        public String reference;
        public String bank;
        public String date;
        public String note;
        public boolean waiveLateFee;
        public String waiverReason;
    }

    private void checkMoney(PaymentRequest r, LocalDate on) {
        if (r.amount <= 0) throw bad("Enter an amount above zero.");
        if (r.mode == null || !MODES.contains(r.mode)) throw bad("Choose how the money was paid.");
        if (!"CASH".equals(r.mode) && blank(r.reference)) throw bad("Enter the " + ("CHEQUE".equals(r.mode) || "DD".equals(r.mode) ? "cheque or draft number." : "transaction reference number."));
        if (on.isAfter(LocalDate.now())) throw bad("The payment date cannot be in the future.");
    }

    private Payment payment(PaymentRequest r, LocalDate on, String kind) {
        Payment p = new Payment();
        p.id = blank(r.requestId) ? java.util.UUID.randomUUID().toString() : r.requestId;
        p.kind = kind;
        p.date = on.toString();
        p.createdAt = now();
        p.amount = r.amount;
        p.mode = r.mode;
        p.reference = AcademicService.clean(r.reference);
        p.bank = AcademicService.clean(r.bank);
        p.note = AcademicService.clean(r.note);
        p.clearancePending = "CHEQUE".equals(r.mode) || "DD".equals(r.mode);
        return p;
    }

    private void receiptNumber(Payment p, String series) {
        String fy = financialYear(LocalDate.parse(p.date));
        p.receiptNo = String.format("%s/%s/%06d", series, fy, next(series + " " + fy));
    }

    /** Takes a payment against a student's oldest dues first. */
    public Payment collect(PaymentRequest r) {
        synchronized (AcademicService.LOCK) {
            if (!blank(r.requestId)) {
                Payment same = payments.findById(r.requestId).orElse(null);
                if (same != null) {
                    if (r.amount == same.amount && r.studentId.equals(same.studentId)) return same;
                    throw bad("This payment form was already used. Reload the page.");
                }
            }
            Student s = student(r.studentId);
            LocalDate on = blank(r.date) ? LocalDate.now() : date(r.date, "the payment");
            checkMoney(r, on);
            if (r.waiveLateFee && blank(r.waiverReason)) throw bad("Enter the reason for waiving the late fee.");
            long cashToday = 0;
            for (Payment p : payments.findByStudentId(s.id)) {
                if (!Payment.VALID.equals(p.status) || Payment.REFUND.equals(p.kind)) continue;
                if ("CASH".equals(p.mode) && p.date.equals(on.toString())) cashToday += p.amount;
                if (!"CASH".equals(r.mode) && p.mode.equals(r.mode) && p.reference.equalsIgnoreCase(r.reference.trim()))
                    throw bad("Reference " + p.reference + " is already used on receipt " + p.receiptNo + ".");
            }
            if ("CASH".equals(r.mode) && cashToday + r.amount >= CASH_LIMIT)
                throw bad("Income-tax rules do not allow cash of Rs 2,00,000 or more from one person in a day. Use another payment mode.");

            List<FeeRecord> open = new ArrayList<>();
            for (FeeRecord b : billsOf(s.id)) if (b.balance() > 0) open.add(b);
            Map<String, FeePlan> planOf = new HashMap<>();
            Map<FeeRecord, Long> late = new LinkedHashMap<>();
            long payable = 0;
            for (FeeRecord b : open) {
                long extra = lateFee(planOf, b, on);
                late.put(b, extra);
                payable += b.balance() + (r.waiveLateFee ? 0 : extra);
            }
            if (payable == 0) throw bad("This student has no dues.");
            if (r.amount > payable) throw bad("The amount is more than the total due of Rs " + payable + ".");

            Payment p = payment(r, on, Payment.FEE);
            p.studentId = s.id;
            p.payerName = s.name;
            p.admissionNo = s.admissionNo;
            p.className = (s.className + " " + AcademicService.clean(s.section)).trim();
            long left = r.amount;
            List<FeeRecord> touched = new ArrayList<>();
            for (FeeRecord b : open) {
                if (left == 0) break;
                if (r.waiveLateFee) {
                    b.lateFeeWaived += late.get(b);
                    if (late.get(b) > 0) p.waiverReason = r.waiverReason.trim();
                }
                else FeeCalculator.addLateFee(b, late.get(b));
                for (Line l : b.lines) {
                    long take = Math.min(left, l.balance());
                    if (take <= 0) continue;
                    l.paid += take;
                    left -= take;
                    p.parts.add(new Part(b.id, b.billNo, b.term, l.head, take));
                }
                b.total();
                b.paidOn = on.toString();
                touched.add(b);
            }
            p.balanceAfter = payable - r.amount;
            receiptNumber(p, "RCP");
            payments.save(p);
            bills.saveAll(touched);
            changed(null);
            return p;
        }
    }

    private long lateFee(Map<String, FeePlan> cache, FeeRecord b, LocalDate on) {
        if (b.year == null) return 0;
        return FeeCalculator.lateFeeDue(cache.computeIfAbsent(b.year, this::plan), b, on);
    }

    /** The most a student can pay on a date: every open bill with its late fee up to that date. */
    long payable(String studentId, LocalDate on) {
        Map<String, FeePlan> planOf = new HashMap<>();
        long sum = 0;
        for (FeeRecord b : billsOf(studentId)) if (b.balance() > 0) sum += b.balance() + lateFee(planOf, b, on);
        return sum;
    }

    /** Receipt for the application form fee, before the child is a student. */
    Payment collectApplicationFee(PaymentRequest r, String applicationId, String childName, String className) {
        for (Payment p : payments.findByApplicationId(applicationId))
            if (Payment.APPLICATION.equals(p.kind) && Payment.VALID.equals(p.status)) return p;
        LocalDate on = blank(r.date) ? LocalDate.now() : date(r.date, "the payment");
        checkMoney(r, on);
        if (!blank(r.requestId) && payments.existsById(r.requestId)) throw bad("This payment form was already used. Reload the page.");
        Payment p = payment(r, on, Payment.APPLICATION);
        p.applicationId = applicationId;
        p.payerName = childName;
        p.className = className;
        p.parts.add(new Part(null, null, "Admission", "Application fee", r.amount));
        receiptNumber(p, "RCP");
        payments.save(p);
        changed(null);
        return p;
    }

    /** Checks a payment before other records are written, so a wrong entry stops an admission early. */
    void precheck(PaymentRequest r) {
        checkMoney(r, blank(r.date) ? LocalDate.now() : date(r.date, "the payment"));
        if ("CASH".equals(r.mode) && r.amount >= CASH_LIMIT) throw bad("Income-tax rules do not allow cash of Rs 2,00,000 or more from one person in a day. Use another payment mode.");
        if (!blank(r.requestId) && payments.existsById(r.requestId)) throw bad("This payment form was already used. Reload the page.");
    }

    public Payment clear(String id) {
        synchronized (AcademicService.LOCK) {
            Payment p = payments.findById(id).orElseThrow(() -> bad("Receipt not found."));
            if (!p.clearancePending || !Payment.VALID.equals(p.status)) throw bad("This receipt is not waiting for the bank.");
            p.clearancePending = false;
            payments.save(p);
            changed(null);
            return p;
        }
    }

    /** Cancels a receipt or marks its cheque as bounced. The dues come back on the same bills. */
    public Payment cancel(String id, String reason, boolean bounced) {
        synchronized (AcademicService.LOCK) {
            Payment p = payments.findById(id).orElseThrow(() -> bad("Receipt not found."));
            if (!Payment.VALID.equals(p.status)) throw bad("This receipt is already cancelled.");
            if (blank(reason)) throw bad("Enter the reason.");
            if (bounced && !p.clearancePending) throw bad("Only a cheque or draft waiting for the bank can bounce.");
            if (Payment.FEE.equals(p.kind) && netPaid(p.studentId) - p.amount < 0)
                throw bad("Money from this receipt was already refunded. Cancel the refund first.");
            p.status = bounced ? Payment.BOUNCED : Payment.CANCELLED;
            p.clearancePending = false;
            p.closedAt = now();
            p.closedReason = reason.trim();
            List<FeeRecord> touched = new ArrayList<>();
            if (Payment.FEE.equals(p.kind)) {
                Map<String, FeeRecord> byId = new HashMap<>();
                for (Part part : p.parts) {
                    FeeRecord b = byId.computeIfAbsent(part.billId, k -> bills.findById(k).orElseThrow(() -> bad("The bill of this receipt is missing.")));
                    long left = part.amount;
                    for (Line l : b.lines) {
                        if (!l.head.equals(part.head)) continue;
                        long back = Math.min(left, l.paid);
                        l.paid -= back;
                        left -= back;
                    }
                    b.total();
                }
                for (FeeRecord b : byId.values()) { if (b.paid == 0) b.paidOn = null; touched.add(b); }
            }
            payments.save(p);
            bills.saveAll(touched);
            if (bounced && p.studentId != null) {
                long charge = plan(AcademicTerms.current(LocalDate.now(), academics.settings())).chequeBounceCharge;
                if (charge > 0) addCharge(p.studentId, "Cheque bounce charge", charge, LocalDate.now().toString());
            }
            changed(null);
            return p;
        }
    }

    private long netPaid(String studentId) {
        long n = 0;
        for (Payment p : payments.findByStudentId(studentId)) {
            if (!Payment.VALID.equals(p.status)) continue;
            n += Payment.REFUND.equals(p.kind) ? -p.amount : Payment.FEE.equals(p.kind) ? p.amount : 0;
        }
        return n;
    }

    /** Pays money back, such as the deposit of a student who leaves. Bills are not changed. */
    public Payment refund(PaymentRequest r) {
        synchronized (AcademicService.LOCK) {
            if (!blank(r.requestId)) {
                Payment same = payments.findById(r.requestId).orElse(null);
                if (same != null) return same;
            }
            Student s = student(r.studentId);
            LocalDate on = blank(r.date) ? LocalDate.now() : date(r.date, "the refund");
            checkMoney(r, on);
            if (blank(r.note)) throw bad("Enter the reason for the refund.");
            long paid = netPaid(s.id);
            if (r.amount > paid) throw bad("Only Rs " + paid + " has been received from this student, so the refund cannot be more.");
            Payment p = payment(r, on, Payment.REFUND);
            p.clearancePending = false;
            p.studentId = s.id;
            p.payerName = s.name;
            p.admissionNo = s.admissionNo;
            p.className = (s.className + " " + AcademicService.clean(s.section)).trim();
            p.parts.add(new Part(null, null, "Refund", "Refund", r.amount));
            receiptNumber(p, "RFD");
            payments.save(p);
            changed(null);
            return p;
        }
    }

    public Map<String, Object> receipt(String id) {
        Payment p = payments.findById(id).orElseThrow(() -> bad("Receipt not found."));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("school", academics.settings());
        out.put("payment", p);
        out.put("amountInWords", "Rupees " + FeeCalculator.inWords(p.amount) + " only");
        return out;
    }

    // ---- student ----

    public Map<String, Object> ledger(String studentId) {
        Student s = student(studentId);
        LocalDate today = LocalDate.now();
        Map<String, FeePlan> planOf = new HashMap<>();
        long billed = 0, balance = 0, overdue = 0, late = 0, deposit = 0;
        List<Map<String, Object>> rows = new ArrayList<>();
        for (FeeRecord b : billsOf(studentId)) {
            long extra = b.balance() > 0 ? lateFee(planOf, b, today) : 0;
            if (!b.cancelled) {
                billed += Math.round(b.amount);
                balance += b.balance();
                late += extra;
                if (b.balance() > 0 && b.dueDate != null && b.dueDate.compareTo(today.toString()) < 0) overdue += b.balance() + extra;
                for (Line l : b.lines) if (l.refundable) deposit += l.paid;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("bill", b);
            m.put("balance", b.balance());
            m.put("lateFee", extra);
            rows.add(m);
        }
        List<Payment> list = new ArrayList<>(payments.findByStudentId(studentId));
        list.addAll(payments.findByApplicationId(studentId)); // a student made from an application keeps its id
        list.sort(Comparator.comparing((Payment p) -> p.date).thenComparing(p -> p.receiptNo).reversed());
        List<FeeAccount> acc = new ArrayList<>();
        String current = AcademicTerms.current(today, academics.settings());
        for (String y : List.of(AcademicTerms.next(current), current)) accounts.findById(FeeAccount.id(y, studentId)).ifPresent(acc::add);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("student", s);
        out.put("accounts", acc);
        out.put("billed", billed);
        out.put("balance", balance);
        out.put("lateFee", late);
        out.put("overdue", overdue);
        out.put("netPaid", netPaid(studentId));
        out.put("depositPaid", deposit);
        out.put("bills", rows);
        out.put("payments", list);
        return out;
    }

    /** Marks a student as left and cancels unpaid bills that fall due after the last day. Older dues stay. */
    public Map<String, Object> leave(String studentId, String lastDay, String reason) {
        synchronized (AcademicService.LOCK) {
            Student s = student(studentId);
            if ("LEFT".equals(s.status)) throw bad(s.name + " is already marked as left.");
            LocalDate day = date(lastDay, "the last day");
            if (blank(reason)) throw bad("Enter the reason for leaving.");
            s.status = "LEFT";
            s.leftOn = day.toString();
            s.leftReason = reason.trim();
            int cancelled = 0;
            List<FeeRecord> changed = new ArrayList<>();
            for (FeeRecord b : billsOf(studentId)) {
                if (b.cancelled || b.paid > 0 || b.instalment == 0 || b.dueDate.compareTo(day.toString()) <= 0) continue;
                b.cancelled = true;
                b.cancelReason = "Student left on " + day;
                changed.add(b);
                cancelled++;
            }
            students.save(s);
            bills.saveAll(changed);
            changed(null);
            return Map.of("cancelledBills", cancelled);
        }
    }

    boolean ledgerHasNoBills(String studentId, String year) {
        return billsOf(studentId).stream().noneMatch(b -> year.equals(b.year) && b.instalment > 0 && !b.cancelled);
    }

    // ---- reports ----

    /** Everyone with a fee past its due date, largest first. */
    public Map<String, Object> dues() {
        LocalDate today = LocalDate.now();
        Map<String, FeePlan> planOf = new HashMap<>();
        Map<String, long[]> by = new HashMap<>(); // [overdue, late fee, oldest days]
        for (FeeRecord raw : bills.findAll()) {
            FeeRecord b = read(raw);
            if (b.balance() <= 0 || b.dueDate == null || b.dueDate.compareTo(today.toString()) >= 0) continue;
            long[] v = by.computeIfAbsent(b.studentId, k -> new long[3]);
            v[0] += b.balance();
            v[1] += lateFee(planOf, b, today);
            v[2] = Math.max(v[2], ChronoUnit.DAYS.between(LocalDate.parse(b.dueDate), today));
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        long[] ages = new long[3];
        long total = 0;
        for (Student s : students.findAllById(by.keySet())) {
            long[] v = by.get(s.id);
            long due = v[0] + v[1];
            ages[v[2] <= 30 ? 0 : v[2] <= 60 ? 1 : 2] += due;
            total += due;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("studentId", s.id);
            m.put("name", s.name);
            m.put("admissionNo", s.admissionNo);
            m.put("className", (s.className + " " + AcademicService.clean(s.section)).trim());
            m.put("left", "LEFT".equals(s.status));
            m.put("guardianName", s.guardianName);
            m.put("phone", s.guardianPhone);
            m.put("due", v[0]);
            m.put("lateFee", v[1]);
            m.put("total", due);
            m.put("days", v[2]);
            rows.add(m);
        }
        rows.sort(Comparator.comparing((Map<String, Object> m) -> -(Long) m.get("total")));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("upTo30", ages[0]);
        out.put("upTo60", ages[1]);
        out.put("over60", ages[2]);
        out.put("rows", rows);
        return out;
    }

    /**
     * Money in and out between two dates. A receipt cancelled later still counts on the day it was made and is taken off
     * on the day it was cancelled, so a day that is already closed never changes.
     */
    public Map<String, Object> dayBook(String from, String to) {
        LocalDate a = date(from, "the first day"), b = date(to, "the last day");
        if (b.isBefore(a) || a.plusYears(1).isBefore(b)) throw bad("Choose a period of up to one year.");
        Map<String, Long> modes = new TreeMap<>(), heads = new TreeMap<>();
        List<Payment> list = new ArrayList<>(payments.findBetween(from, to));
        list.sort(Comparator.comparing((Payment p) -> p.date).thenComparing(p -> p.receiptNo));
        long received = 0, refunded = 0, reversed = 0, pending = 0;
        for (Payment p : list) {
            boolean refund = Payment.REFUND.equals(p.kind);
            if (refund) refunded += p.amount; else received += p.amount;
            if (p.clearancePending) pending += p.amount;
            sum(p, refund ? -1 : 1, modes, heads);
        }
        List<Payment> closed = new ArrayList<>(payments.findClosedBetween(from, to + "T99"));
        for (Payment p : closed) {
            boolean refund = Payment.REFUND.equals(p.kind);
            reversed += refund ? -p.amount : p.amount;
            sum(p, refund ? 1 : -1, modes, heads);
        }
        modes.values().removeIf(v -> v == 0);
        heads.values().removeIf(v -> v == 0);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("received", received);
        out.put("refunded", refunded);
        out.put("reversed", reversed);
        out.put("net", received - refunded - reversed);
        out.put("pending", pending);
        out.put("modes", modes);
        out.put("heads", heads);
        out.put("payments", list);
        out.put("closed", closed);
        return out;
    }

    private static void sum(Payment p, int sign, Map<String, Long> modes, Map<String, Long> heads) {
        modes.merge(p.mode, sign * p.amount, Long::sum);
        for (Part part : p.parts) heads.merge(part.head, sign * part.amount, Long::sum);
    }

    public List<Payment> pendingCheques() {
        List<Payment> list = new ArrayList<>(payments.findByClearancePendingTrue());
        list.sort(Comparator.comparing(p -> p.date));
        return list;
    }

    /** Billed, collected and due for each class in a year, and how many students still have no bills. */
    public List<Map<String, Object>> classSummary(String year) {
        AcademicTerms.startYear(year);
        String today = LocalDate.now().toString();
        Map<String, long[]> by = new TreeMap<>(AcademicService::natural); // [billed, concession, paid, balance, overdue, accounts]
        Map<String, String> classOf = new HashMap<>();
        for (FeeAccount a : accounts.findByYear(year)) {
            classOf.put(a.studentId, a.className);
            by.computeIfAbsent(a.className, k -> new long[6])[5]++;
        }
        for (ClassFees c : classFees.findByYear(year)) by.computeIfAbsent(c.className, k -> new long[6]);
        for (FeeRecord raw : bills.findByYear(year)) {
            FeeRecord b = read(raw);
            String cls = classOf.get(b.studentId);
            if (b.cancelled || cls == null) continue;
            long[] v = by.get(cls);
            v[0] += Math.round(b.amount);
            for (Line l : b.lines) v[1] += l.concession;
            v[2] += Math.round(b.paid);
            v[3] += b.balance();
            if (b.dueDate != null && b.dueDate.compareTo(today) < 0) v[4] += b.balance();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, long[]> e : by.entrySet()) {
            long[] v = e.getValue();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("className", e.getKey());
            m.put("students", v[5]);
            m.put("notBilled", inClass(year, e.getKey()).stream().filter(s -> !classOf.containsKey(s.id)).count());
            m.put("billed", v[0]);
            m.put("concession", v[1]);
            m.put("collected", v[2]);
            m.put("balance", v[3]);
            m.put("overdue", v[4]);
            out.add(m);
        }
        return out;
    }

    /** Net fee money received this month, for the dashboard. */
    public long receivedThisMonth() {
        LocalDate t = LocalDate.now();
        return (Long) dayBook(t.withDayOfMonth(1).toString(), t.toString()).get("net");
    }
}
