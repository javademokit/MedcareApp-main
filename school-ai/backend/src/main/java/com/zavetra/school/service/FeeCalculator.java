package com.zavetra.school.service;

import com.zavetra.school.model.ClassFees;
import com.zavetra.school.model.ClassFees.Head;
import com.zavetra.school.model.FeeAccount;
import com.zavetra.school.model.FeePlan;
import com.zavetra.school.model.FeeRecord;
import com.zavetra.school.model.FeeRecord.Line;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/** Money rules with no database access, so they can be tested on their own. All amounts are whole rupees. */
public final class FeeCalculator {
    private FeeCalculator() {}

    public static double concessionPercent(FeePlan plan, FeeAccount a) {
        double p = a.extraPercent;
        if (FeeAccount.SIBLING.equals(a.category)) p += plan.siblingPercent;
        if (FeeAccount.STAFF.equals(a.category)) p += plan.staffPercent;
        if (a.payInFull) p += plan.fullPaymentPercent;
        return Math.min(100, p);
    }

    /** Share number i (from 1) of an amount split into n parts. Leftover rupees go into the first part. */
    static long share(long amount, int n, int i) {
        return amount / n + (i == 1 ? amount % n : 0);
    }

    /**
     * Bills for one student for one year. The first bill also carries one-time and yearly fees. No bill is due before
     * billedOn + daysToPay, so a family is never late for a bill it has just received. RTE students have no bills.
     */
    public static List<FeeRecord> bills(FeePlan plan, ClassFees fees, FeeAccount a, LocalDate billedOn) {
        List<FeeRecord> out = new ArrayList<>();
        if (FeeAccount.RTE.equals(a.category)) return out;
        int n = plan.instalments.size();
        if (n == 0) throw new IllegalArgumentException("Set the instalment dates for " + a.year + " in Fee setup first.");
        if (fees.heads.isEmpty()) throw new IllegalArgumentException("Set the fees of class " + a.className + " for " + a.year + " in Fee setup first.");
        int from = a.fromInstalment;
        if (from < 1 || from > n) throw new IllegalArgumentException("Choose an instalment between 1 and " + n + ".");
        long transport = 0;
        if (a.transport != null && !a.transport.isBlank()) {
            transport = plan.transport.stream().filter(t -> t.name.equals(a.transport)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Transport option " + a.transport + " is not in the fee setup of " + a.year + ".")).amount;
        }
        double percent = concessionPercent(plan, a);
        int billCount = a.payInFull ? 1 : n - from + 1;
        for (int b = 0; b < billCount; b++) {
            int first = from + b, last = a.payInFull ? n : first;
            FeeRecord bill = new FeeRecord();
            bill.year = a.year;
            bill.studentId = a.studentId;
            bill.instalment = first;
            bill.term = a.payInFull ? "Full year" : plan.instalments.get(first - 1).name;
            LocalDate due = LocalDate.parse(plan.instalments.get(first - 1).dueDate), soonest = billedOn.plusDays(plan.daysToPay);
            bill.dueDate = (due.isBefore(soonest) ? soonest : due).toString();
            for (Head h : fees.heads) {
                long amount = 0;
                if (ClassFees.INSTALMENT.equals(h.type)) for (int i = first; i <= last; i++) amount += share(h.amount, n, i);
                else if (b == 0 && (ClassFees.YEARLY.equals(h.type) || a.newAdmission)) amount = h.amount;
                add(bill, h.name, amount, h.discount ? percent : 0, h.refundable);
            }
            long bus = 0;
            for (int i = first; i <= last; i++) bus += share(transport, n, i);
            add(bill, "Transport", bus, 0, false);
            bill.total();
            if (!bill.lines.isEmpty()) out.add(bill);
        }
        return out;
    }

    private static void add(FeeRecord bill, String head, long amount, double percent, boolean refundable) {
        if (amount <= 0) return;
        Line l = new Line();
        l.head = head;
        l.amount = amount;
        l.concession = Math.round(amount * percent / 100);
        l.refundable = refundable;
        bill.lines.add(l);
    }

    /** Late fee that has built up by a date and is not yet on the bill. It grows only while the fee itself is unpaid. */
    public static long lateFeeDue(FeePlan plan, FeeRecord bill, LocalDate on) {
        if (plan == null || plan.lateFeePerDay <= 0 || bill.cancelled || bill.instalment == 0 || bill.dueDate == null) return 0;
        long unpaid = 0;
        for (Line l : bill.lines) if (!l.lateFee) unpaid += l.balance();
        if (unpaid <= 0) return 0;
        long days = ChronoUnit.DAYS.between(LocalDate.parse(bill.dueDate), on) - plan.lateFeeGraceDays;
        if (days <= 0) return 0;
        long total = days * plan.lateFeePerDay;
        if (plan.lateFeeMax > 0) total = Math.min(total, plan.lateFeeMax);
        return Math.max(0, total - bill.lateFeeCharged - bill.lateFeeWaived);
    }

    public static void addLateFee(FeeRecord bill, long amount) {
        if (amount <= 0) return;
        bill.lateFeeCharged += amount;
        for (Line l : bill.lines) if (l.lateFee) { l.amount += amount; bill.total(); return; }
        Line l = new Line();
        l.head = "Late fee";
        l.lateFee = true;
        l.amount = amount;
        bill.lines.add(l);
        bill.total();
    }

    /** Completed years on a date. */
    public static int age(String dateOfBirth, String on) {
        return (int) ChronoUnit.YEARS.between(LocalDate.parse(dateOfBirth), LocalDate.parse(on));
    }

    private static final String[] ONES = {"", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten", "Eleven",
            "Twelve", "Thirteen", "Fourteen", "Fifteen", "Sixteen", "Seventeen", "Eighteen", "Nineteen"};
    private static final String[] TENS = {"", "", "Twenty", "Thirty", "Forty", "Fifty", "Sixty", "Seventy", "Eighty", "Ninety"};

    /** Indian counting: 123456 is One Lakh Twenty Three Thousand Four Hundred Fifty Six. */
    public static String inWords(long n) {
        if (n == 0) return "Zero";
        StringBuilder s = new StringBuilder();
        if (n >= 10000000) { s.append(inWords(n / 10000000)).append(" Crore "); n %= 10000000; }
        if (n >= 100000) { s.append(below100(n / 100000)).append(" Lakh "); n %= 100000; }
        if (n >= 1000) { s.append(below100(n / 1000)).append(" Thousand "); n %= 1000; }
        if (n >= 100) { s.append(ONES[(int) (n / 100)]).append(" Hundred "); n %= 100; }
        s.append(below100(n));
        return s.toString().trim();
    }

    private static String below100(long n) {
        return n < 20 ? ONES[(int) n] : (TENS[(int) (n / 10)] + " " + ONES[(int) (n % 10)]).trim();
    }
}
