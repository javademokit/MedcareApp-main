package com.zavetra.school.model;

import com.zavetra.school.model.Staff.Line;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One person's salary for one month. The id is month|staffId. Until it is paid, only the adjustments count and the rest is
 * worked out again each time. When it is paid, everything is stored, so a later change of salary never alters it.
 */
@Document("salary_slips")
public class SalarySlip {
    @Id public String id;
    /** Such as 2026-12. */
    public String month;
    public String staffId;

    /** Unpaid days typed by the office. Null uses the attendance. */
    public Double lopOverride;
    public long bonus;
    public long otherDeduction;
    public String note;

    public String staffNo;
    public String staffName;
    public String kind;
    public String designation;
    public String bankName;
    /** Last four digits only. */
    public String account;
    public String pan;
    public List<Line> earnings = new ArrayList<>();
    public List<Line> deductions = new ArrayList<>();
    public int monthDays;
    /** Days of the month before joining or after leaving. */
    public int daysNotEmployed;
    public double unpaidDays;
    public long gross;
    public long lossOfPay;
    public long totalDeductions;
    public long net;

    public boolean paid;
    public String slipNo;
    public String paidOn;
    public String mode;
    public String reference;
    public List<Event> history = new ArrayList<>();

    public static class Event {
        public String what;
        public String at;
        public String note;

        public Event() {}
        public Event(String what, String at, String note) { this.what = what; this.at = at; this.note = note; }
    }

    public static String id(String month, String staffId) { return month + "|" + staffId; }
}
