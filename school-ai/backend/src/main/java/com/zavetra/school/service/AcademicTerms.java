package com.zavetra.school.service;

import com.zavetra.school.model.SchoolSettings;
import java.time.LocalDate;

/** Academic years are written like 2026-27. */
public final class AcademicTerms {
    private AcademicTerms() {}

    public static String label(int startYear) {
        return startYear + "-" + String.format("%02d", (startYear + 1) % 100);
    }

    public static String current(LocalDate today, SchoolSettings s) {
        return label(today.getMonthValue() >= s.yearStartMonth ? today.getYear() : today.getYear() - 1);
    }

    public static String next(String year) {
        return label(startYear(year) + 1);
    }

    public static int startYear(String year) {
        if (year == null || !year.matches("20\\d{2}-\\d{2}") || !label(Integer.parseInt(year.substring(0, 4))).equals(year))
            throw new IllegalArgumentException("Write the academic year like 2026-27.");
        return Integer.parseInt(year.substring(0, 4));
    }

    public static void checkSemester(int semester) {
        if (semester != 1 && semester != 2) throw new IllegalArgumentException("Choose semester 1 or 2.");
    }

    /** First and last day of a semester. Semester 0 means the full year. */
    public static LocalDate[] range(String year, int semester, SchoolSettings s) {
        int y = startYear(year);
        LocalDate start = LocalDate.of(y, s.yearStartMonth, 1);
        LocalDate middle = LocalDate.of(s.semester2StartMonth > s.yearStartMonth ? y : y + 1, s.semester2StartMonth, 1);
        LocalDate end = start.plusYears(1).minusDays(1);
        if (semester == 1) return new LocalDate[]{start, middle.minusDays(1)};
        if (semester == 2) return new LocalDate[]{middle, end};
        return new LocalDate[]{start, end};
    }
}
