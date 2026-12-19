package com.pharmacy.model;

import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** The single licence record of this installation. */
@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("app_license")
public class AppLicense {
    @Id private String id;
    private LocalDate issuedOn;
    private LocalDate expiresOn;
    private LocalDateTime expiresAt; // IST
}
