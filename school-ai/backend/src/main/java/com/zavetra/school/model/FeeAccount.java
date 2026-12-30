package com.zavetra.school.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** How one student is charged in one year. The id is year|studentId. */
@Document("fee_accounts")
public class FeeAccount {
    public static final String GENERAL = "GENERAL", SIBLING = "SIBLING", STAFF = "STAFF", RTE = "RTE";

    @Id public String id;
    public String year;
    public String studentId;
    public String className;
    public String category = GENERAL;
    public boolean newAdmission;
    /** One bill for the whole year, with the full-payment discount. */
    public boolean payInFull;
    /** A student who joins late is not charged for the instalments before this one. */
    public int fromInstalment = 1;
    /** Name of the transport slab, or null. */
    public String transport;
    /** Extra concession on top of the category, such as merit or hardship. */
    public double extraPercent;
    public String concessionReason;
    public String approvedBy;

    public static String id(String year, String studentId) { return year + "|" + studentId; }
}
