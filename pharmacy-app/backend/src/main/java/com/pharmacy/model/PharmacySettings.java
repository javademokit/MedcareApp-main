package com.pharmacy.model;

import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("pharmacy_settings")
public class PharmacySettings {
    @Id private String id;
    private int pharmacistDiscountPercent;
    private String pharmacyName;
    private String pharmacyAddress;
    private String drugLicenceNo;
    private String gstin;
    private Boolean billSmsEnabled;
    private Boolean loyaltyEnabled;
    private Integer pointsPerBill;
    private Integer redeemPoints;
    private java.math.BigDecimal redeemValue;
    private String openaiKeyEnc;
    private String openaiModel;
    private String smtpHost;
    private Integer smtpPort;
    private String smtpUsername;
    private String smtpPasswordEnc;
    private String smtpFromName;
    private Boolean smtpStarttls;
    private String updatedBy;
    private LocalDateTime updatedAt;
}
