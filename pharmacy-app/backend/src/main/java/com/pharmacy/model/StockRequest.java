package com.pharmacy.model;

import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("stock_requests")
public class StockRequest {
    @Id private String id;
    private String branchId;
    private String medicineId;
    private String medicineName;
    private String mobileNo;
    private int requestedUnits;
    private PatientGroup patientGroup;
    private Integer minAgeYears;
    private Integer maxAgeYears;
    private String notes;
    private String status;
    private String requestedBy;
    private LocalDateTime requestedAt;
    private String updatedBy;
    private LocalDateTime updatedAt;
    private String adminNote;
    private String smsNotificationStatus;
    private LocalDateTime smsNotificationUpdatedAt;
}
