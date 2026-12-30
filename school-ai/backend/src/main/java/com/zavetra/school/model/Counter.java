package com.zavetra.school.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Last number used in a series such as receipts of one financial year. */
@Document("counters")
public class Counter {
    @Id public String id;
    public long value;
}
