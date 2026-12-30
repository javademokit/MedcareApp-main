package com.zavetra.school.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** School details printed on marksheets, and the result rules. There is one record, with id "school". */
@Document("school_settings")
public class SchoolSettings {
    @Id public String id = "school";
    public String schoolName = "Your School Name";
    public String address = "";
    public String affiliation = "";
    public String phone = "";
    /** Where students pay fees by UPI. Empty turns online payment off. */
    public String upiId = "";
    /** Account name shown in the UPI app. Empty uses the school name. */
    public String upiName = "";
    /** A subject is passed at or above this percent. */
    public double passPercent = 33;
    /** Failing 1 to this many subjects gives COMPARTMENT instead of FAIL. 0 turns it off. */
    public int compartmentMax = 2;
    /** Month numbers. They decide which attendance days count for each semester. */
    public int yearStartMonth = 4;
    public int semester2StartMonth = 10;
}
