package com.zavetra.school.model;

import java.util.ArrayList;
import java.util.List;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One bill for a student: an instalment of the yearly fee, or a single extra charge. amount and paid are the totals of
 * the lines. Older records have no lines; FinanceService adds one when it reads them. Amounts are whole rupees.
 */
@Document("fees")
public class FeeRecord {
    @Id public String id;
    public String studentId;
    public String term;
    public double amount;
    public double paid;
    public String dueDate;
    public String paidOn;

    public String billNo;
    public String year;
    /** 1, 2, 3... for instalments of the yearly fee, 0 for extra charges. */
    public int instalment;
    public String billedOn;
    public List<Line> lines = new ArrayList<>();
    public long lateFeeCharged;
    public long lateFeeWaived;
    public boolean cancelled;
    public String cancelReason;

    public static class Line {
        public String head;
        /** Before concession. */
        public long amount;
        public long concession;
        public long paid;
        public boolean refundable;
        public boolean lateFee;

        public long net() { return amount - concession; }
        public long balance() { return net() - paid; }
    }

    public void total() {
        long a = 0, p = 0;
        for (Line l : lines) { a += l.net(); p += l.paid; }
        amount = a;
        paid = p;
    }

    public long balance() { return cancelled ? 0 : Math.round(amount - paid); }
}
