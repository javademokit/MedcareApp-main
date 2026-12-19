package com.pharmacy.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import lombok.*;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

/** A physical stock count. Lines hold only the batches that were counted. */
@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("physical_counts")
public class PhysicalCount {
    @Id private String id;
    @Indexed private String branchId;
    @Indexed private LocalDate countDate;
    private String notes;
    private List<Line> lines;
    private String createdBy;
    private LocalDateTime createdAt;

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class Line {
        private String batchId;
        private String medicineId;
        private String medicineName;
        private String batchNo;
        private int countedQty;
    }
}
