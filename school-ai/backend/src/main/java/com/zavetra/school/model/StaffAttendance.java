package com.zavetra.school.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** One staff member on one day. The id is date|staffId. */
@Document("staff_attendance")
public class StaffAttendance {
    public static final String PRESENT = "PRESENT", HALF = "HALF", LEAVE = "LEAVE", ABSENT = "ABSENT";

    @Id public String id;
    public String staffId;
    public String date;
    /** LEAVE is paid. ABSENT and half of HALF are not. */
    public String status;
}
