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
    public String status = "ACTIVE";
}
