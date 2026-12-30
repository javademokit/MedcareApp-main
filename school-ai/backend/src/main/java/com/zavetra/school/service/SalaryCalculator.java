package com.zavetra.school.service;

import com.zavetra.school.model.SalarySlip;
import com.zavetra.school.model.Staff;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;

/** Works out one month's salary. One day's pay is the monthly gross divided by the days in that month. */
final class SalaryCalculator {
    private SalaryCalculator() {}

    /** Days of the month in which the person was on the staff. */
    static int employedDays(Staff s, YearMonth m) {
        LocalDate from = m.atDay(1), to = m.atEndOfMonth();
        LocalDate joined = LocalDate.parse(s.joinedOn);
        if (joined.isAfter(from)) from = joined;
        if (s.leftOn != null && LocalDate.parse(s.leftOn).isBefore(to)) to = LocalDate.parse(s.leftOn);
        return (int) Math.max(0, ChronoUnit.DAYS.between(from, to) + 1);
    }

    /** Fills in the amounts. The slip already holds the bonus, other deduction and typed unpaid days. */
    static void fill(SalarySlip p, Staff s, YearMonth m, double daysFromAttendance) {
        int days = m.lengthOfMonth(), employed = employedDays(s, m);
        p.staffNo = s.staffNo;
        p.staffName = s.name;
        p.kind = s.kind;
        p.designation = s.designation;
        p.bankName = s.bankName;
        p.account = s.accountNo == null || s.accountNo.length() < 4 ? null : s.accountNo.substring(s.accountNo.length() - 4);
        p.pan = s.pan;
        p.monthDays = days;
        p.daysNotEmployed = days - employed;
        p.unpaidDays = Math.min(employed, p.lopOverride != null ? p.lopOverride : daysFromAttendance);
        p.earnings = new ArrayList<>(s.earnings);
        p.gross = Staff.sum(s.earnings);
        double away = p.daysNotEmployed + p.unpaidDays;
        p.lossOfPay = Math.round(p.gross * away / days);
        // Someone who earned nothing this month has no monthly deductions either.
        p.deductions = away >= days ? new ArrayList<>() : new ArrayList<>(s.deductions);
        p.totalDeductions = p.lossOfPay + Staff.sum(p.deductions) + p.otherDeduction;
        p.net = p.gross + p.bonus - p.totalDeductions;
    }
}
