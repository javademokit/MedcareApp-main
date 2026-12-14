package com.pharmacy.model;

import java.time.LocalDateTime;
import java.util.List;
import lombok.*;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Transient;
import org.springframework.data.mongodb.core.mapping.Document;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("suppliers")
public class Supplier {
    @Id private String id;
    private String name;
    private String nameNormalized;
    private String gstin;
    private String stateCode;
    private String drugLicenceNo;
    private String panCardNo;
    private String email;
    private String phone;
    private String address;
    private Boolean active;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    @Transient private List<String> invalidDetails;
}
