package com.zavetra.school.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.zavetra.school.model.SalarySlip;
import com.zavetra.school.model.Staff;
import com.zavetra.school.model.Staff.Line;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.Test;

class SalaryCalculatorTest {
    private static final YearMonth JUNE = YearMonth.of(2026, 6); // 30 days

    private static Staff staff(String joined, String left) {
        Staff s = new Staff();
        s.joinedOn = joined;
        s.leftOn = left;
        s.earnings = List.of(new Line("Basic", 24000), new Line("HRA", 6000));
        s.deductions = List.of(new Line("PF", 1800));
        return s;
    }

    private static SalarySlip fill(Staff s, SalarySlip p, double unpaid) { SalaryCalculator.fill(p, s, JUNE, unpaid); return p; }

    @Test void fullMonth() {
        SalarySlip p = fill(staff("2020-04-01", null), new SalarySlip(), 0);
        assertEquals(30000, p.gross);
        assertEquals(0, p.lossOfPay);
        assertEquals(28200, p.net);
    }

    @Test void unpaidDaysAndHalfDays() {
        assertEquals(2500, fill(staff("2020-04-01", null), new SalarySlip(), 2.5).lossOfPay);
    }

    @Test void typedDaysReplaceAttendance() {
        SalarySlip p = new SalarySlip();
        p.lopOverride = 0.0;
        assertEquals(0, fill(staff("2020-04-01", null), p, 5).lossOfPay);
    }

    @Test void joinsAndLeavesInsideTheMonth() {
        SalarySlip p = fill(staff("2026-06-16", null), new SalarySlip(), 0);
        assertEquals(15, p.daysNotEmployed);
        assertEquals(13200, p.net);
        assertEquals(10, SalaryCalculator.employedDays(staff("2020-04-01", "2026-06-10"), JUNE));
        assertEquals(0, SalaryCalculator.employedDays(staff("2026-07-01", null), JUNE));
        assertEquals(0, SalaryCalculator.employedDays(staff("2020-04-01", "2026-05-31"), JUNE));
    }

    @Test void nothingEarnedMeansNoDeductions() {
        assertEquals(0, fill(staff("2020-04-01", null), new SalarySlip(), 30).net);
    }

    @Test void bonusAndOtherDeduction() {
        SalarySlip p = new SalarySlip();
        p.bonus = 5000;
        p.otherDeduction = 1000;
        assertEquals(32200, fill(staff("2020-04-01", null), p, 0).net);
    }
}
