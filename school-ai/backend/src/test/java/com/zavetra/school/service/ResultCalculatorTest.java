package com.zavetra.school.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zavetra.school.model.Mark;
import com.zavetra.school.model.SchoolSettings;
import com.zavetra.school.model.SubjectPlan.Subject;
import com.zavetra.school.service.ResultCalculator.Outcome;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ResultCalculatorTest {
    private static final List<Subject> THREE = List.of(new Subject("Maths", 20, 80), new Subject("Science", 20, 80), new Subject("Art", 0, 50));

    private static Mark mark(Double internal, Double exam, boolean absent) {
        Mark m = new Mark();
        m.internal = internal;
        m.examScore = exam;
        m.absent = absent;
        return m;
    }

    private static Outcome three(Mark maths, Mark science, Mark art, int compartment) {
        Map<String, Mark> m = new HashMap<>();
        m.put("Maths", maths);
        m.put("Science", science);
        m.put("Art", art);
        return ResultCalculator.semester(THREE, m, 33, compartment);
    }

    @Test void addsMarksAndGrades() {
        Outcome o = three(mark(18.0, 73.0, false), mark(15.0, 60.5, false), mark(null, 40.0, false), 2);
        assertEquals(206.5, o.total);
        assertEquals(250, o.max);
        assertEquals(82.6, o.percent);
        assertEquals("A2", o.grade);
        assertEquals("A1", o.lines.get(0).grade);
        assertEquals("PASS", o.result);
    }

    @Test void passMarkIsExact() {
        assertTrue(three(mark(13.0, 20.0, false), mark(20.0, 80.0, false), mark(null, 50.0, false), 2).lines.get(0).pass);
        assertFalse(three(mark(12.99, 20.0, false), mark(20.0, 80.0, false), mark(null, 50.0, false), 2).lines.get(0).pass);
    }

    @Test void absentFailsTheSubjectEvenWithGoodInternalMarks() {
        List<Subject> s = List.of(new Subject("Project", 80, 20));
        Outcome o = ResultCalculator.semester(s, Map.of("Project", mark(70.0, null, true)), 33, 0);
        assertEquals(70, o.total);
        assertEquals("E", o.lines.get(0).grade);
        assertEquals("FAIL", o.result);
    }

    @Test void compartmentThenFail() {
        Mark low = mark(1.0, 5.0, false), ok = mark(15.0, 60.0, false);
        assertEquals("COMPARTMENT", three(low, ok, mark(null, 40.0, false), 2).result);
        assertEquals("COMPARTMENT", three(low, low, mark(null, 40.0, false), 2).result);
        assertEquals("FAIL", three(low, low, mark(null, 4.0, false), 2).result);
        assertEquals("FAIL", three(low, ok, mark(null, 40.0, false), 0).result);
    }

    @Test void missingInternalOrExamIsIncomplete() {
        Mark ok = mark(15.0, 60.0, false), art = mark(null, 40.0, false);
        assertEquals("INCOMPLETE", three(ok, null, art, 2).result);
        assertEquals("INCOMPLETE", three(ok, mark(null, 60.0, false), art, 2).result);
        assertEquals("INCOMPLETE", three(ok, mark(12.0, null, false), art, 2).result);
        assertEquals("INCOMPLETE", ResultCalculator.semester(List.of(), Map.of(), 33, 2).result);
    }

    @Test void fullYearAddsBothSemesters() {
        Mark art = mark(null, 40.0, false);
        Outcome a = three(mark(5.0, 15.0, false), mark(15.0, 60.0, false), art, 2);
        Outcome b = three(mark(15.0, 45.0, false), mark(15.0, 60.0, false), art, 2);
        Outcome y = ResultCalculator.fullYear(a, b, 33, 2);
        assertEquals(80, y.lines.get(0).total);
        assertEquals(200, y.lines.get(0).max);
        assertEquals(20.0, y.lines.get(0).sem1);
        assertEquals("PASS", y.result); // 20% then 60% is 40% over the year
        assertEquals("PASS", ResultCalculator.fullYear(null, b, 33, 2).result); // joined in semester 2
        assertEquals("INCOMPLETE", ResultCalculator.fullYear(a, three(null, null, null, 2), 33, 2).result);
    }

    @Test void equalPercentSharesRankAndFailedGetsNone() {
        Outcome top = three(mark(20.0, 70.0, false), mark(20.0, 70.0, false), mark(null, 45.0, false), 2);
        Outcome low = three(mark(10.0, 40.0, false), mark(10.0, 40.0, false), mark(null, 25.0, false), 2);
        Outcome fail = three(mark(20.0, 80.0, false), mark(20.0, 80.0, false), mark(null, 1.0, false), 2);
        assertEquals(Arrays.asList(1, 3, 1, null), ResultCalculator.ranks(List.of(top, low, top, fail)));
        assertNull(ResultCalculator.ranks(List.of(fail)).get(0));
    }

    @Test void academicYears() {
        SchoolSettings s = new SchoolSettings();
        assertEquals("2026-27", AcademicTerms.current(LocalDate.of(2027, 3, 31), s));
        assertEquals("2027-28", AcademicTerms.current(LocalDate.of(2027, 4, 1), s));
        assertEquals("2100-01", AcademicTerms.label(2100));
        assertEquals(LocalDate.of(2026, 9, 30), AcademicTerms.range("2026-27", 1, s)[1]);
        assertEquals(LocalDate.of(2027, 3, 31), AcademicTerms.range("2026-27", 2, s)[1]);
        assertThrows(IllegalArgumentException.class, () -> AcademicTerms.startYear("2026-28"));
        assertThrows(IllegalArgumentException.class, () -> AcademicTerms.startYear("2026"));
    }

    @Test void classesSortByNumber() {
        assertTrue(AcademicService.natural("9 A", "10 A") < 0);
        assertTrue(AcademicService.natural("10 A", "10 B") < 0);
        assertTrue(AcademicService.natural("8 B", "8 A") > 0);
    }
}
