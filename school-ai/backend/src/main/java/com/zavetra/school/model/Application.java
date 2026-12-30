package com.zavetra.school.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** One child's journey from enquiry to admission. No Aadhaar number is kept, only whether a copy was seen. */
@Document("applications")
public class Application {
    public static final String ENQUIRY = "ENQUIRY", APPLIED = "APPLIED", TEST = "TEST", OFFERED = "OFFERED", WAITLISTED = "WAITLISTED",
            ADMITTED = "ADMITTED", REJECTED = "REJECTED", WITHDRAWN = "WITHDRAWN";

    @Id public String id;
    public String number;
    public String year;
    public String className;
    public String status = ENQUIRY;
    public String childName;
    public String dateOfBirth;
    public String gender;
    public String guardianName;
    public String motherName;
    public String phone;
    public String email;
    public String address;
    /** GENERAL, SIBLING, STAFF or RTE, as in FeeAccount. */
    public String category = FeeAccount.GENERAL;
    /** Admission number of a brother or sister already in the school. */
    public String siblingAdmissionNo;
    public String previousSchool;
    public String source;
    public String notes;
    public String followUpOn;
    public String createdOn;
    /** Document name to PENDING, RECEIVED or VERIFIED. */
    public Map<String, String> documents = new LinkedHashMap<>();
    public String testOn;
    public Double testScore;
    public Double testMax;
    public String testRemark;
    public String offerValidTill;
    public String waitlistedOn;
    public String studentId;
    public List<Event> events = new ArrayList<>();

    public static class Event {
        public String at;
        public String text;
        public Event() {}
        public Event(String at, String text) { this.at = at; this.text = text; }
    }
}
