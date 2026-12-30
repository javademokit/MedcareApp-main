package com.zavetra.school.model;

import java.util.ArrayList;
import java.util.List;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** A teacher or another member of staff, with the monthly salary now in force. */
@Document("staff")
public class Staff {
    public static final String TEACHER = "TEACHER", STAFF = "STAFF";

    @Id public String id;
    public String staffNo;
    public String name;
    /** TEACHER or STAFF. */
    public String kind = TEACHER;
    /** Such as Maths teacher, Accountant or Driver. */
    public String designation;
    public String subjects;
    /** Such as 8 A, for a class teacher. */
    public String classTeacherOf;
    public String qualification;
    public String phone;
    public String email;
    public String address;
    public String joinedOn;
    public String leftOn;
    public String leftReason;
    public String bankName;
    public String accountNo;
    public String ifsc;
    public String pan;
    /** Monthly amounts in whole rupees. */
    public List<Line> earnings = new ArrayList<>();
    public List<Line> deductions = new ArrayList<>();
    public List<Change> salaryHistory = new ArrayList<>();

    public static class Line {
        public String name;
        public long amount;

        public Line() {}
        public Line(String name, long amount) { this.name = name; this.amount = amount; }
    }

    /** One change of salary, so it is known what was agreed and when. */
    public static class Change {
        public String at;
        public long gross;
        public long deductions;

        public Change() {}
        public Change(String at, long gross, long deductions) { this.at = at; this.gross = gross; this.deductions = deductions; }
    }

    public static long sum(List<Line> lines) { return lines.stream().mapToLong(l -> l.amount).sum(); }
}
