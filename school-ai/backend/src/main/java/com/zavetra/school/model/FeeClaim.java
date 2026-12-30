package com.zavetra.school.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** A student says a UPI payment was made. It changes no bill until staff find the money in the bank and approve it. */
@Document("fee_claims")
public class FeeClaim {
    public static final String PENDING = "PENDING", APPROVED = "APPROVED", REJECTED = "REJECTED";

    @Id public String id;
    public String studentId;
    public String studentName;
    public String admissionNo;
    public String className;
    public long amount;
    /** The 12-digit UPI reference number (UTR). */
    public String reference;
    public String paidOn;
    public String status = PENDING;
    public String createdAt;
    public String closedAt;
    public String reason;
    public String receiptId;
}
