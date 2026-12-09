package com.pharmacy.model;

import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("medicine_orders")
public class MedicineOrder {
    @Id private String id;
    private String branchId;
    private String medicineName;
    private String strength;
    private int quantity;
    private String unit;
    private String priority;
    private String note;
    private boolean reviewed;
    private String createdBy;
    private LocalDateTime createdAt;
    private String updatedBy;
    private LocalDateTime updatedAt;
}
