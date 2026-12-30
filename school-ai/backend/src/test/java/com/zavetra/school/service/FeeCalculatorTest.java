package com.zavetra.school.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zavetra.school.model.ClassFees;
import com.zavetra.school.model.ClassFees.Head;
import com.zavetra.school.model.FeeAccount;
import com.zavetra.school.model.FeePlan;
import com.zavetra.school.model.FeeRecord;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class FeeCalculatorTest {
    private static final LocalDate APRIL = LocalDate.of(2026, 4, 1);

    private static FeePlan plan() {
        FeePlan p = new FeePlan();
        p.id = "2026-27";
        p.instalments = List.of(new FeePlan.Instalment("Q1", "2026-04-10"), new FeePlan.Instalment("Q2", "2026-07-10"),
                new FeePlan.Instalment("Q3", "2026-10-10"), new FeePlan.Instalment("Q4", "2027-01-10"));
        p.transport = List.of(new FeePlan.Transport("Near", 10001));
        p.lateFeePerDay = 50;
        p.lateFeeGraceDays = 7;
        p.lateFeeMax = 1000;
        return p;
    }

    private static ClassFees fees() {
        ClassFees c = new ClassFees();
        c.heads = List.of(new Head("Admission", ClassFees.ONE_TIME, 40000, false, false), new Head("Annual", ClassFees.YEARLY, 30000, false, false),
                new Head("Tuition", ClassFees.INSTALMENT, 110003, true, false));
        return c;
    }

    private static FeeAccount account(boolean isNew) {
        FeeAccount a = new FeeAccount();
        a.year = "2026-27";
        a.className = "1";
        a.newAdmission = isNew;
        return a;
    }

    private static long sum(List<FeeRecord> bills) { return bills.stream().mapToLong(b -> Math.round(b.amount)).sum(); }

    @Test void instalmentsAddUpToTheRupee() {
        List<FeeRecord> b = FeeCalculator.bills(plan(), fees(), account(true), APRIL);
        assertEquals(4, b.size());
        assertEquals(40000 + 30000 + 27503, b.get(0).amount);
        assertEquals(27500, b.get(1).amount);
        assertEquals(180003, sum(b));
        assertEquals(140003, sum(FeeCalculator.bills(plan(), fees(), account(false), APRIL)));
    }

    @Test void discountsApplyToTuitionOnly() {
        FeeAccount a = account(true);
        a.category = FeeAccount.SIBLING;
        a.payInFull = true;
        List<FeeRecord> b = FeeCalculator.bills(plan(), fees(), a, APRIL);
        assertEquals(1, b.size());
        assertEquals(180003 - 11000, b.get(0).amount); // 5% + 5% of 110003 is 11000.3
        a.extraPercent = 100;
        assertEquals(70000, sum(FeeCalculator.bills(plan(), fees(), a, APRIL)));
    }

    @Test void transportAndLateJoining() {
        FeeAccount a = account(true);
        a.transport = "Near";
        a.fromInstalment = 3;
        List<FeeRecord> b = FeeCalculator.bills(plan(), fees(), a, LocalDate.of(2026, 10, 20));
        assertEquals(2, b.size());
        assertEquals(40000 + 30000 + 27500 + 2500, b.get(0).amount);
        assertEquals("2026-10-27", b.get(0).dueDate); // never due before 7 days from billing
        assertEquals("2027-01-10", b.get(1).dueDate);
        a.transport = "Far";
        assertThrows(IllegalArgumentException.class, () -> FeeCalculator.bills(plan(), fees(), a, APRIL));
    }

    @Test void rteHasNoBills() {
        FeeAccount a = account(true);
        a.category = FeeAccount.RTE;
        assertTrue(FeeCalculator.bills(plan(), fees(), a, APRIL).isEmpty());
    }

    @Test void lateFeeGrowsStopsAndIsNotChargedTwice() {
        FeeRecord b = FeeCalculator.bills(plan(), fees(), account(false), APRIL).get(1);
        assertEquals(0, FeeCalculator.lateFeeDue(plan(), b, LocalDate.of(2026, 7, 17)));
        assertEquals(50, FeeCalculator.lateFeeDue(plan(), b, LocalDate.of(2026, 7, 18)));
        assertEquals(1000, FeeCalculator.lateFeeDue(plan(), b, LocalDate.of(2026, 12, 1)));
        FeeCalculator.addLateFee(b, 50);
        assertEquals(27550, b.amount);
        assertEquals(50, FeeCalculator.lateFeeDue(plan(), b, LocalDate.of(2026, 7, 19)));
        b.lines.get(0).paid = 27500; // tuition is paid, only the late fee is open
        assertEquals(0, FeeCalculator.lateFeeDue(plan(), b, LocalDate.of(2026, 12, 1)));
    }

    @Test void ageOnADate() {
        assertEquals(5, FeeCalculator.age("2020-06-02", "2026-06-01"));
        assertEquals(6, FeeCalculator.age("2020-06-01", "2026-06-01"));
    }

    @Test void indianNumberWords() {
        assertEquals("One Lakh Twenty Three Thousand Four Hundred Fifty Six", FeeCalculator.inWords(123456));
        assertEquals("Two Crore Ten", FeeCalculator.inWords(20000010));
        assertEquals("Nineteen Thousand Ninety", FeeCalculator.inWords(19090));
    }
}
