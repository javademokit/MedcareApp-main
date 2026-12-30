package com.zavetra.school.model;

import java.util.ArrayList;
import java.util.List;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One receipt or refund. It is never edited or deleted: a wrong receipt is cancelled with a reason and keeps its number.
 * The id comes from the screen, so pressing the button twice cannot take the money twice.
 */
@Document("payments")
public class Payment {
    public static final String FEE = "FEE", APPLICATION = "APPLICATION", REFUND = "REFUND";
    public static final String VALID = "VALID", CANCELLED = "CANCELLED", BOUNCED = "BOUNCED";

    @Id public String id;
    public String receiptNo;
    public String kind;
    public String status = VALID;
    /** The day the money was received. */
    public String date;
    public String createdAt;
    public String studentId;
    public String applicationId;
    public String payerName;
    public String admissionNo;
    public String className;
    public String mode;
    public String reference;
    public String bank;
    /** Cheques and demand drafts wait here until the bank clears them. */
    public boolean clearancePending;
    public long amount;
    public long balanceAfter;
    public String waiverReason;
    public String note;
    public String closedAt;
    public String closedReason;
    public List<Part> parts = new ArrayList<>();

    /** Money put against one line of one bill. */
    public static class Part {
        public String billId;
        public String billNo;
        public String term;
        public String head;
        public long amount;

        public Part() {}

        public Part(String billId, String billNo, String term, String head, long amount) {
            this.billId = billId;
            this.billNo = billNo;
            this.term = term;
            this.head = head;
            this.amount = amount;
        }
    }
}
