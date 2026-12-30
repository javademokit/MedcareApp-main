package com.zavetra.school.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document("students")
public class Student {
    @Id public String id;
    public String admissionNo;
    public String name;
    public String className;
    public String section;
    public String dateOfBirth;
    public String motherName;
    public String guardianName;
    public String guardianPhone;
    public String gender;
    public String email;
    public String address;
    public String joinedOn;
    /** First academic year of a child admitted through Admissions, such as 2027-28. Empty for older records. */
    public String joinYear;
    public String leftOn;
    public String leftReason;
    /** ACTIVE or LEFT. */
    public String status = "ACTIVE";

    /** Studying in this year: not left, and not admitted for a later year. */
    public boolean studiesIn(String year) {
        return !"LEFT".equals(status) && (joinYear == null || joinYear.compareTo(year) <= 0);
    }
}
