package com.zavetra.school.model;

import java.util.ArrayList;
import java.util.List;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Fees, seats and minimum age of one class in one year. The id is year|class. */
@Document("class_fees")
public class ClassFees {
    public static final String ONE_TIME = "ONE_TIME", YEARLY = "YEARLY", INSTALMENT = "INSTALMENT";

    @Id public String id;
    public String year;
    public String className;
    /** 0 means no limit is set. */
    public int seats;
    /** Completed years on the plan's age date. 0 means not checked. */
    public int minAge;
    public List<Head> heads = new ArrayList<>();

    public static class Head {
        public String name;
        /** ONE_TIME: new admissions only. YEARLY: in the first bill. INSTALMENT: split over the instalments. */
        public String type;
        public long amount;
        /** Discounts apply to this head, usually tuition only. */
        public boolean discount;
        /** A deposit that is returned when the student leaves. */
        public boolean refundable;

        public Head() {}

        public Head(String name, String type, long amount, boolean discount, boolean refundable) {
            this.name = name;
            this.type = type;
            this.amount = amount;
            this.discount = discount;
            this.refundable = refundable;
        }
    }

    public static String id(String year, String className) { return year + "|" + className; }
}
