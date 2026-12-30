package com.zavetra.school.model;

import java.util.ArrayList;
import java.util.List;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Fee rules for one academic year, for all classes. The id is the year. */
@Document("fee_plans")
public class FeePlan {
    @Id public String id;
    public long applicationFee;
    public List<Instalment> instalments = new ArrayList<>();
    public List<Transport> transport = new ArrayList<>();
    public double siblingPercent = 5;
    public double staffPercent = 50;
    public double fullPaymentPercent = 5;
    public long lateFeePerDay;
    public int lateFeeGraceDays = 7;
    /** 0 means no upper limit. */
    public long lateFeeMax;
    public long chequeBounceCharge;
    /** A new bill is never due sooner than this many days, and an admission offer stays open this long. */
    public int daysToPay = 7;
    /** Age is counted on this date, for example 2027-06-01. */
    public String ageAsOn;

    public static class Instalment {
        public String name;
        public String dueDate;
        public Instalment() {}
        public Instalment(String name, String dueDate) { this.name = name; this.dueDate = dueDate; }
    }

    /** Yearly amount for one distance slab or route. */
    public static class Transport {
        public String name;
        public long amount;
        public Transport() {}
        public Transport(String name, long amount) { this.name = name; this.amount = amount; }
    }
}
