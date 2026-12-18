package com.pharmacy.model;

import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.*;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/** One row per SMS the app tried to send (invoice bills, stock availability). Used for the dashboard SMS count. */
@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("smsLogs")
public class SmsLog {
    @Id private String id;
    @Indexed private String branchId;
    private String type;      // INVOICE or STOCK_AVAILABLE
    private String reference; // invoice number or stock request id
    private String status;    // SUBMITTED, FAILED, NOT_CONFIGURED
    @Indexed private LocalDate date;
    private LocalDateTime at;
}
