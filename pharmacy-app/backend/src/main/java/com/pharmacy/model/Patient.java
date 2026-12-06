package com.pharmacy.model;

import java.time.LocalDateTime;
import lombok.*;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("patients")
public class Patient {
    @Id private String id;
    @Indexed(unique = true) private String patientRegNo;
    @Indexed(unique = true) private String phone;
    private String name;
    private PatientType patientType;
    private Integer patientAge;
    private LocalDateTime createdAt;
    private String createdBy;
}
