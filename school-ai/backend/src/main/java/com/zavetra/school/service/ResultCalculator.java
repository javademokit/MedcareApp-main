package com.zavetra.school.service;

import com.zavetra.school.model.Mark;
import com.zavetra.school.model.SubjectPlan.Subject;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Result rules with no database access, so they can be tested on their own. */
public final class ResultCalculator {
    private ResultCalculator() {}

    public static final String PASS = "PASS", COMPARTMENT = "COMPARTMENT", FAIL = "FAIL", INCOMPLETE = "INCOMPLETE";

    /** One subject row on a marksheet. In a full-year result, sem1 and sem2 hold the two semester totals. */
    public static class Line {
        public String subject;
        public Double internal;
        public Double exam;
        public double internalMax;
        public double examMax;
        public Double sem1;
        public Double sem2;
        public double total;
        public double max;
        public double percent;
        public String grade;
        public boolean absent;
        public boolean missing;
        public boolean pass;
    }

    public static class Outcome {
        public List<Line> lines = new ArrayList<>();
        public double total;
        public double max;
        public double percent;
        public String grade;
        public String result;
        public List<String> failedSubjects = new ArrayList<>();
        public List<String> missingSubjects = new ArrayList<>();
    }

    public static double round2(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private static double percent(double total, double max) {
        return max <= 0 ? 0 : round2(total * 100.0 / max);
    }

    /** The exact total is compared, not the rounded percent, so 32.996% is not a pass at 33%. */
    private static boolean reaches(double total, double max, double passPercent) {
        return max > 0 && total * 100.0 >= passPercent * max - 1e-9;
    }

    /** Eight-step scale used by many Indian schools. Below the pass mark is always E. */
    public static String grade(double percent, boolean reachedPass) {
        if (!reachedPass) return "E";
        if (percent > 90) return "A1";
        if (percent > 80) return "A2";
        if (percent > 70) return "B1";
        if (percent > 60) return "B2";
        if (percent > 50) return "C1";
        if (percent > 40) return "C2";
        return "D";
    }

    public static Outcome semester(List<Subject> subjects, Map<String, Mark> bySubject, double passPercent, int compartmentMax) {
        Outcome o = new Outcome();
        for (Subject s : subjects) {
            Mark m = bySubject.get(s.name);
            Line l = new Line();
            l.subject = s.name;
            l.internalMax = s.internalMax;
            l.examMax = s.examMax;
            l.max = s.internalMax + s.examMax;
            if (m != null) {
                l.internal = m.internal;
                l.exam = m.examScore;
                l.absent = m.absent;
            }
            l.missing = (s.internalMax > 0 && l.internal == null) || (l.exam == null && !l.absent);
            l.total = round2((l.internal == null ? 0 : l.internal) + (l.exam == null || l.absent ? 0 : l.exam));
            o.lines.add(l);
        }
        return finish(o, passPercent, compartmentMax);
    }

    /** Adds the two semesters subject by subject. Either may be null when the student was not registered in it. */
    public static Outcome fullYear(Outcome first, Outcome second, double passPercent, int compartmentMax) {
        Map<String, Line> map = new LinkedHashMap<>();
        for (int sem = 1; sem <= 2; sem++) {
            Outcome part = sem == 1 ? first : second;
            if (part == null) continue;
            for (Line p : part.lines) {
                Line l = map.computeIfAbsent(p.subject, k -> new Line());
                l.subject = p.subject;
                l.total = round2(l.total + p.total);
                l.max += p.max;
                l.missing |= p.missing;
                l.absent |= p.absent;
                if (!p.missing) {
                    if (sem == 1) l.sem1 = p.total; else l.sem2 = p.total;
                }
            }
        }
        Outcome o = new Outcome();
        o.lines.addAll(map.values());
        // Missing one semester's exam does not fail the year by itself: the year is judged on the combined marks.
        for (Line l : o.lines) l.absent = false;
        return finish(o, passPercent, compartmentMax);
    }

    private static Outcome finish(Outcome o, double passPercent, int compartmentMax) {
        for (Line l : o.lines) {
            l.percent = percent(l.total, l.max);
            boolean reached = reaches(l.total, l.max, passPercent);
            l.pass = !l.missing && !l.absent && reached;
            l.grade = l.missing ? "" : grade(l.percent, l.pass);
            o.total = round2(o.total + l.total);
            o.max += l.max;
            if (l.missing) o.missingSubjects.add(l.subject);
            else if (!l.pass) o.failedSubjects.add(l.subject);
        }
        o.percent = percent(o.total, o.max);
        if (o.lines.isEmpty() || !o.missingSubjects.isEmpty()) {
            o.result = INCOMPLETE;
            o.grade = "";
            return o;
        }
        o.grade = grade(o.percent, reaches(o.total, o.max, passPercent));
        int failed = o.failedSubjects.size();
        o.result = failed == 0 ? PASS : failed <= compartmentMax ? COMPARTMENT : FAIL;
        return o;
    }

    /** Ranks passed students by percent. Equal percents share a rank and the next rank is skipped. Others get null. */
    public static List<Integer> ranks(List<Outcome> outcomes) {
        List<Integer> out = new ArrayList<>();
        for (Outcome o : outcomes) {
            if (!PASS.equals(o.result)) { out.add(null); continue; }
            int better = 0;
            for (Outcome x : outcomes) if (PASS.equals(x.result) && x.percent > o.percent) better++;
            out.add(better + 1);
        }
        return out;
    }
}
