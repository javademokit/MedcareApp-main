package com.pharmacy.model;

import java.time.LocalDateTime;
import lombok.*;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("patients")
@CompoundIndex(name = "branch_patient_phone", def = "{'branchId':1,'phone':1}", unique = true)
@CompoundIndex(name = "branch_patient_reg_no", def = "{'branchId':1,'patientRegNo':1}", unique = true)
public class Patient {
    @Id private String id;
    private String branchId;
    private String patientRegNo;
    private String phone;
    private String name;
    private String address;
    private PatientType patientType;
    private Integer patientAge;
    private Integer loyaltyPoints;
    private LocalDateTime createdAt;
    private String createdBy;
}
