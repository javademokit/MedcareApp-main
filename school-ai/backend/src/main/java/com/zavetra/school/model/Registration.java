package com.zavetra.school.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One student in one semester of one academic year. The id is year|semester|studentId, so a student has at most one
 * registration per semester. Name and admission number are copied here so old marksheets survive later changes.
 */
@Document("registrations")
public class Registration {
    @Id public String id;
    public String year;
    public int semester;
    public String studentId;
    public String studentName;
    public String admissionNo;
    public String className;
    public String section;
    public int rollNo;
    public String registeredOn;
    public String remark;

    public static String id(String year, int semester, String studentId) {
        return year + "|" + semester + "|" + studentId;
    }
}
