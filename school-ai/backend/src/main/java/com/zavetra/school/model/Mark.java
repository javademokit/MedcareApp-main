package com.zavetra.school.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** The id is exam|subject|studentId, so entering a mark again replaces the earlier one. */
@Document("marks")
public class Mark {
    @Id public String id;
    public String studentId;
    public String exam;
    public String subject;
    public double score;
    public double max = 100;
}
