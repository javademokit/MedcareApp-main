package com.pharmacy.model;

import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("branches")
public class Branch {
    @Id private String id;
    @Indexed private String branchName;
    private String pharmacyName;
    private String email;
    private String pharmacyAddress;
    private String drugLicenceNo;
    private String pharmacistRegNo;
    private String gstin;
    private String panCardNo;
    private boolean active;
    private String createdBy;
    private LocalDateTime createdAt;
    private String updatedBy;
    private LocalDateTime updatedAt;
}
