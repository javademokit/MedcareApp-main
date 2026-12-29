package com.zavetra.school.model;

import java.util.ArrayList;
import java.util.List;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Subjects a class studies in one semester, with maximum marks. The id is year|semester|class. */
@Document("subject_plans")
public class SubjectPlan {
    @Id public String id;
    public String year;
    public int semester;
    public String className;
    public List<Subject> subjects = new ArrayList<>();

    public static class Subject {
        public String name;
        public double internalMax;
        public double examMax;

        public Subject() {}

        public Subject(String name, double internalMax, double examMax) {
            this.name = name;
            this.internalMax = internalMax;
            this.examMax = examMax;
        }
    }

    public static String id(String year, int semester, String className) {
        return year + "|" + semester + "|" + className;
    }
}
