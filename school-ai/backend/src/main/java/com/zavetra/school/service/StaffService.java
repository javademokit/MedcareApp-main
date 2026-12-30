package com.zavetra.school.service;

import com.zavetra.school.model.SalarySlip;
import com.zavetra.school.model.Staff;
import com.zavetra.school.model.Staff.Line;
import com.zavetra.school.model.StaffAttendance;
import com.zavetra.school.repo.Repos.SalarySlipRepository;
import com.zavetra.school.repo.Repos.StaffAttendanceRepository;
import com.zavetra.school.repo.Repos.StaffRepository;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/** Teachers and other staff: records, daily attendance and monthly salary. It records salary paid; it does not move money. */
@Service
public class StaffService {
    static final Set<String> STATUSES = Set.of(StaffAttendance.PRESENT, StaffAttendance.HALF, StaffAttendance.LEAVE, StaffAttendance.ABSENT);
    static final Set<String> MODES = Set.of("BANK", "UPI", "CASH", "CHEQUE");

    private final StaffRepository staff;
    private final StaffAttendanceRepository attendance;
    private final SalarySlipRepository slips;
    private final FinanceService finance;
    private final AcademicService academics;
    private final LiveUpdates live;

    public StaffService(StaffRepository staff, StaffAttendanceRepository attendance, SalarySlipRepository slips, FinanceService finance,
                        AcademicService academics, LiveUpdates live) {
        this.staff = staff;
        this.attendance = attendance;
        this.slips = slips;
        this.finance = finance;
        this.academics = academics;
        this.live = live;
    }

    private static IllegalArgumentException bad(String m) { return new IllegalArgumentException(m); }

    private void changed() { live.changed("staff", null, 0, null, null); }

    // ---- records ----

    public List<Staff> list() {
        List<Staff> all = new ArrayList<>(staff.findAll());
        all.sort(Comparator.comparing((Staff s) -> s.leftOn != null).thenComparing(s -> s.name, String.CASE_INSENSITIVE_ORDER));
        return all;
    }

    public Staff get(String id) { return staff.findById(id == null ? "" : id).orElseThrow(() -> bad("Staff member not found.")); }

    private static String upper(String s) { return AcademicService.clean(s).replaceAll("\\s", "").toUpperCase(); }

    private static List<Line> lines(List<Line> list, String what) {
        List<Line> out = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Line l : list == null ? List.<Line>of() : list) {
            String name = AcademicService.clean(l.name);
            if (name.isEmpty() && l.amount == 0) continue;
            if (name.isEmpty() || !names.add(name.toLowerCase())) throw bad("Give every " + what + " a different name.");
            if (l.amount <= 0 || l.amount > 10_000_000) throw bad("Enter an amount above zero for " + name + ".");
            out.add(new Line(name, l.amount));
        }
        return out;
    }

    /** Adds a person when id is null, otherwise saves changes. Leaving and salary history are kept from the stored record. */
    public Staff save(String id, Staff s) {
        synchronized (AcademicService.LOCK) {
            Staff old = id == null ? null : get(id);
            s.id = id;
            s.name = AcademicService.clean(s.name);
            if (s.name.isEmpty()) throw bad("Enter the name.");
            if (!Staff.TEACHER.equals(s.kind) && !Staff.STAFF.equals(s.kind)) throw bad("Choose teacher or other staff.");
            s.designation = AcademicService.clean(s.designation);
            if (s.designation.isEmpty()) throw bad("Enter the job title.");
            s.joinedOn = FinanceService.date(s.joinedOn, "joining").toString();
            s.accountNo = upper(s.accountNo);
            s.ifsc = upper(s.ifsc);
            s.pan = upper(s.pan);
            if (!s.accountNo.isEmpty() && !s.accountNo.matches("[0-9]{6,20}")) throw bad("The bank account number should have 6 to 20 digits.");
            if (!s.ifsc.isEmpty() && !s.ifsc.matches("[A-Z]{4}0[A-Z0-9]{6}")) throw bad("The IFSC should have 11 characters, such as ABCD0123456.");
            if (!s.pan.isEmpty() && !s.pan.matches("[A-Z]{5}[0-9]{4}[A-Z]")) throw bad("The PAN should look like ABCDE1234F.");
            s.earnings = lines(s.earnings, "salary item");
            s.deductions = lines(s.deductions, "deduction");
            long gross = Staff.sum(s.earnings), cut = Staff.sum(s.deductions);
            if (cut > gross) throw bad("The monthly deductions are more than the salary.");
            s.leftOn = old == null ? null : old.leftOn;
            s.leftReason = old == null ? null : old.leftReason;
            if (s.leftOn != null && s.leftOn.compareTo(s.joinedOn) < 0) throw bad("The joining date is after the last day.");
            s.salaryHistory = old == null ? new ArrayList<>() : old.salaryHistory;
            if (gross > 0 || !s.salaryHistory.isEmpty()) {
                Staff.Change last = s.salaryHistory.isEmpty() ? null : s.salaryHistory.get(s.salaryHistory.size() - 1);
                if (last == null || last.gross != gross || last.deductions != cut) s.salaryHistory.add(new Staff.Change(LocalDate.now().toString(), gross, cut));
            }
            s.staffNo = AcademicService.clean(s.staffNo);
            if (s.staffNo.isEmpty()) {
                if (old != null) s.staffNo = old.staffNo;
                else do { s.staffNo = String.format("EMP-%04d", finance.next("staff")); } while (!staff.findByStaffNoIgnoreCase(s.staffNo).isEmpty());
            }
            for (Staff x : staff.findByStaffNoIgnoreCase(s.staffNo)) if (!x.id.equals(id)) throw bad("Staff number " + s.staffNo + " belongs to " + x.name + ".");
            Staff saved = staff.save(s);
            changed();
            return saved;
        }
    }

    public Staff leave(String id, String lastDay, String reason) {
        synchronized (AcademicService.LOCK) {
            Staff s = get(id);
            if (s.leftOn != null) throw bad(s.name + " is already marked as left.");
            LocalDate day = FinanceService.date(lastDay, "the last day");
            if (day.isBefore(LocalDate.parse(s.joinedOn))) throw bad("The last day is before the joining date.");
            if (FinanceService.blank(reason)) throw bad("Enter the reason for leaving.");
            s.leftOn = day.toString();
            s.leftReason = reason.trim();
            staff.save(s);
            changed();
            return s;
        }
    }

    /** Takes back a leaving date that was entered by mistake. */
    public Staff undoLeave(String id) {
        synchronized (AcademicService.LOCK) {
            Staff s = get(id);
            s.leftOn = null;
            s.leftReason = null;
            staff.save(s);
            changed();
            return s;
        }
    }

    public void delete(String id) {
        synchronized (AcademicService.LOCK) {
            Staff s = get(id);
            // A cancelled payment also leaves a record that must stay.
            if (slips.findByStaffId(id).stream().anyMatch(p -> p.paid || !p.history.isEmpty()))
                throw bad(s.name + " has salary records, so the record must stay. Mark them as left instead.");
            slips.deleteByStaffId(id);
            attendance.deleteByStaffId(id);
            staff.deleteById(id);
            changed();
        }
    }

    // ---- attendance ----

    private static boolean onStaff(Staff s, String date) { return s.joinedOn.compareTo(date) <= 0 && (s.leftOn == null || s.leftOn.compareTo(date) >= 0); }

    public List<Map<String, Object>> day(String date) {
        String d = FinanceService.date(date, "attendance").toString();
        Map<String, String> marks = new HashMap<>();
        for (StaffAttendance a : attendance.findByDate(d)) marks.put(a.staffId, a.status);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Staff s : list()) {
            if (!onStaff(s, d)) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("staffId", s.id);
            m.put("staffNo", s.staffNo);
            m.put("name", s.name);
            m.put("kind", s.kind);
            m.put("designation", s.designation);
            m.put("status", marks.get(s.id));
            out.add(m);
        }
        return out;
    }

    public Map<String, Object> saveDay(String date, Map<String, String> marks) {
        synchronized (AcademicService.LOCK) {
            LocalDate d = FinanceService.date(date, "attendance");
            if (d.isAfter(LocalDate.now())) throw bad("Attendance cannot be marked for a future date.");
            if (marks == null || marks.isEmpty()) throw bad("Mark at least one person.");
            List<StaffAttendance> save = new ArrayList<>();
            for (Map.Entry<String, String> e : marks.entrySet()) {
                Staff s = get(e.getKey());
                if (!onStaff(s, d.toString())) throw bad(s.name + " was not on the staff on this day.");
                if (e.getValue() == null || !STATUSES.contains(e.getValue())) throw bad("Choose a valid mark for " + s.name + ".");
                StaffAttendance a = new StaffAttendance();
                a.id = d + "|" + s.id;
                a.staffId = s.id;
                a.date = d.toString();
                a.status = e.getValue();
                save.add(a);
            }
            attendance.saveAll(save);
            changed();
            return Map.of("saved", save.size());
        }
    }

    // ---- salary ----

    private static YearMonth month(String m) {
        try { return YearMonth.parse(m); } catch (RuntimeException e) { throw bad("Choose a month."); }
    }

    private Map<String, double[]> attendanceOf(YearMonth m) { // [unpaid days, marked days]
        Map<String, double[]> out = new HashMap<>();
        for (StaffAttendance a : attendance.findBetween(m.atDay(1).toString(), m.atEndOfMonth().toString())) {
            double[] v = out.computeIfAbsent(a.staffId, k -> new double[2]);
            v[0] += StaffAttendance.ABSENT.equals(a.status) ? 1 : StaffAttendance.HALF.equals(a.status) ? 0.5 : 0;
            v[1]++;
        }
        return out;
    }

    /** The stored slip if it is paid, otherwise one worked out from today's records. */
    private SalarySlip slip(Staff s, YearMonth m, SalarySlip stored, double[] att) {
        if (stored != null && stored.paid) return stored;
        SalarySlip p = stored == null ? new SalarySlip() : stored;
        p.id = SalarySlip.id(m.toString(), s.id);
        p.month = m.toString();
        p.staffId = s.id;
        SalaryCalculator.fill(p, s, m, att == null ? 0 : att[0]);
        return p;
    }

    private SalarySlip slip(Staff s, YearMonth m) {
        return slip(s, m, slips.findById(SalarySlip.id(m.toString(), s.id)).orElse(null), attendanceOf(m).get(s.id));
    }

    public Map<String, Object> salaries(String month) {
        YearMonth m = month(month);
        Map<String, SalarySlip> stored = new HashMap<>();
        for (SalarySlip p : slips.findByMonth(m.toString())) stored.put(p.staffId, p);
        Map<String, double[]> att = attendanceOf(m);
        List<Map<String, Object>> rows = new ArrayList<>();
        long net = 0, paid = 0;
        int waiting = 0;
        for (Staff s : list()) {
            SalarySlip old = stored.get(s.id);
            if (SalaryCalculator.employedDays(s, m) == 0 && (old == null || !old.paid)) continue;
            SalarySlip p = slip(s, m, old, att.get(s.id));
            net += Math.max(0, p.net);
            if (p.paid) paid += p.net; else if (p.gross > 0) waiting++;
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("slip", p);
            r.put("markedDays", att.containsKey(s.id) ? (int) att.get(s.id)[1] : 0);
            r.put("attendanceUnpaid", att.containsKey(s.id) ? att.get(s.id)[0] : 0);
            rows.add(r);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rows", rows);
        out.put("net", net);
        out.put("paid", paid);
        out.put("left", net - paid);
        out.put("waiting", waiting);
        return out;
    }

    public static class Adjust {
        public String month;
        public String staffId;
        public Double unpaidDays;
        public long bonus;
        public long otherDeduction;
        public String note;
    }

    public SalarySlip adjust(Adjust a) {
        synchronized (AcademicService.LOCK) {
            YearMonth m = month(a.month);
            Staff s = get(a.staffId);
            SalarySlip p = slip(s, m);
            if (p.paid) throw bad("This salary is already paid. Cancel the payment first.");
            if (a.unpaidDays != null && !(a.unpaidDays >= 0 && a.unpaidDays <= SalaryCalculator.employedDays(s, m) && a.unpaidDays * 2 == Math.rint(a.unpaidDays * 2)))
                throw bad("Unpaid days must be whole or half days within the month.");
            if (a.bonus < 0 || a.otherDeduction < 0 || a.bonus > 10_000_000) throw bad("Amounts cannot be below zero.");
            if ((a.bonus > 0 || a.otherDeduction > 0) && FinanceService.blank(a.note)) throw bad("Enter a note for the bonus or deduction. It is printed on the payslip.");
            p.lopOverride = a.unpaidDays;
            p.bonus = a.bonus;
            p.otherDeduction = a.otherDeduction;
            p.note = AcademicService.clean(a.note);
            p = slip(s, m, p, attendanceOf(m).get(s.id));
            if (p.net < 0) throw bad("The deductions are more than the salary for this month.");
            slips.save(p);
            changed();
            return p;
        }
    }

    public static class Pay {
        public String month;
        public List<String> staffIds;
        public String date;
        public String mode;
        public String reference;
        /** The total shown on the screen. If records changed since, the payment is stopped. */
        public long expected;
    }

    /** Records salaries as paid. Everyone is checked first, so either all are recorded or none. */
    public Map<String, Object> pay(Pay r) {
        synchronized (AcademicService.LOCK) {
            YearMonth m = month(r.month);
            if (m.isAfter(YearMonth.now())) throw bad("Salary for a future month cannot be paid yet.");
            LocalDate on = FinanceService.date(r.date, "the payment");
            if (on.isAfter(LocalDate.now())) throw bad("The payment date cannot be in the future.");
            if (r.mode == null || !MODES.contains(r.mode)) throw bad("Choose how the salary was paid.");
            if (!"CASH".equals(r.mode) && FinanceService.blank(r.reference)) throw bad("Enter the transaction or cheque number.");
            if (r.staffIds == null || r.staffIds.isEmpty()) throw bad("Choose at least one person.");
            Map<String, double[]> att = attendanceOf(m);
            List<SalarySlip> list = new ArrayList<>();
            long total = 0;
            for (String id : new LinkedHashSet<>(r.staffIds)) {
                Staff s = get(id);
                SalarySlip p = slip(s, m, slips.findById(SalarySlip.id(m.toString(), id)).orElse(null), att.get(id));
                if (p.paid) throw bad("The salary of " + s.name + " is already paid.");
                if (p.gross == 0) throw bad("Set the salary of " + s.name + " first.");
                if (p.net <= 0) throw bad("There is nothing to pay " + s.name + " for this month.");
                total += p.net;
                list.add(p);
            }
            if (total != r.expected) throw bad("The amounts changed while this page was open. Check them and try again.");
            String fy = FinanceService.financialYear(on);
            for (SalarySlip p : list) {
                p.paid = true;
                p.paidOn = on.toString();
                p.mode = r.mode;
                p.reference = AcademicService.clean(r.reference);
                p.slipNo = String.format("SAL/%s/%05d", fy, finance.next("salary " + fy));
                p.history.add(new SalarySlip.Event("Paid " + p.slipNo + ", Rs " + p.net, FinanceService.now(), null));
            }
            slips.saveAll(list);
            changed();
            return Map.of("count", list.size(), "total", total);
        }
    }

    /** Opens a paid salary again. The old number and the reason stay in its history. */
    public void cancel(String month, String staffId, String reason) {
        synchronized (AcademicService.LOCK) {
            SalarySlip p = slips.findById(SalarySlip.id(month(month).toString(), staffId)).orElse(null);
            if (p == null || !p.paid) throw bad("This salary is not paid.");
            if (FinanceService.blank(reason)) throw bad("Enter the reason.");
            p.history.add(new SalarySlip.Event("Cancelled " + p.slipNo, FinanceService.now(), reason.trim()));
            p.paid = false;
            p.slipNo = null;
            p.paidOn = null;
            p.mode = null;
            p.reference = null;
            slips.save(p);
            changed();
        }
    }

    public Map<String, Object> payslip(String month, String staffId) {
        SalarySlip p = slip(get(staffId), month(month));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("school", academics.settings());
        out.put("slip", p);
        out.put("amountInWords", "Rupees " + FeeCalculator.inWords(Math.max(0, p.net)) + " only");
        return out;
    }

    /** Paid months of one person, newest first. */
    public List<SalarySlip> paidTo(String staffId) {
        List<SalarySlip> list = new ArrayList<>(slips.findByStaffId(staffId));
        list.removeIf(p -> !p.paid);
        list.sort(Comparator.comparing((SalarySlip p) -> p.month).reversed());
        return list;
    }
}
