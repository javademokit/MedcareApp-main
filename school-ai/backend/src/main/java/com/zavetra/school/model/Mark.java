package com.zavetra.school.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * The id is exam|subject|studentId, so entering a mark again replaces the earlier one. Semester marks use the exam name
 * from semesterExam() and also fill internal, examScore and absent; score and max then hold the total entered so far.
 */
@Document("marks")
public class Mark {
    @Id public String id;
    public String studentId;
    public String exam;
    public String subject;
    public double score;
    public double max = 100;
    public Double internal;
    public Double examScore;
    public boolean absent;

    public static String semesterExam(String year, int semester) {
        return year + " Semester " + semester;
    }
}
