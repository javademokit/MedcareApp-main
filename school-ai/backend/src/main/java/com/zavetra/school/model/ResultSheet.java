package com.zavetra.school.model;

import java.util.ArrayList;
import java.util.List;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Publish state of one section's semester result. The id is year|semester|class|section. The pass rules are copied at
 * publish time, so changing the school settings later does not change a published result.
 */
@Document("result_sheets")
public class ResultSheet {
    @Id public String id;
    public String year;
    public int semester;
    public String className;
    public String section;
    public boolean published;
    public String publishedOn;
    public double passPercent;
    public int compartmentMax;
    public List<Event> history = new ArrayList<>();

    public static class Event {
        public String action;
        public String at;
        public String reason;

        public Event() {}

        public Event(String action, String at, String reason) {
            this.action = action;
            this.at = at;
            this.reason = reason;
        }
    }

    public static String id(String year, int semester, String className, String section) {
        return year + "|" + semester + "|" + className + "|" + section;
    }
}
