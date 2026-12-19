package com.zavetra.school.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** One student on one day. The id is date|studentId, so saving again replaces the earlier mark. Dates are yyyy-MM-dd text. */
@Document("attendance")
public class AttendanceRecord {
    @Id public String id;
    public String date;
    public String studentId;
    public String className;
    public String section;
    public boolean present;
}
