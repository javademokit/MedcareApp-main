package com.zavetra.school.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document("fees")
public class FeeRecord {
    @Id public String id;
    public String studentId;
    public String term;
    public double amount;
    public double paid;
    public String dueDate;
    public String paidOn;
}
