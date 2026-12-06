package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.PharmacySettings;
import com.pharmacy.repo.Repos.PharmacySettingsRepository;
import com.pharmacy.web.Dto.DiscountSettingsResponse;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class DiscountSettingsService {
    private static final String SETTINGS_ID = "discount-policy";

    private final PharmacySettingsRepository settings;
    private final AuditService audit;

    @Value("${pharmacy.default-pharmacist-discount-percent:50}")
    private int defaultPharmacistDiscount;
    @Value("${pharmacy.max-discount-percent:30}")
    private int staffDiscount;
    @Value("${pharmacy.admin-max-discount-percent:50}")
    private int adminDiscount;

    public DiscountSettingsResponse get() {
        PharmacySettings current = settings.findById(SETTINGS_ID).orElse(null);
        return response(current == null ? defaultPharmacistDiscount : current.getPharmacistDiscountPercent(),
                current == null ? null : current.getUpdatedBy(),
                current == null ? null : current.getUpdatedAt());
    }

    public DiscountSettingsResponse update(int pharmacistDiscountPercent, String admin) {
        if (pharmacistDiscountPercent < 0 || pharmacistDiscountPercent > adminDiscount)
            throw ApiException.bad("Pharmacist discount limit must be between 0% and "
                    + adminDiscount + "%.");

        PharmacySettings saved = settings.save(PharmacySettings.builder().id(SETTINGS_ID)
                .pharmacistDiscountPercent(pharmacistDiscountPercent).updatedBy(admin)
                .updatedAt(LocalDateTime.now(InventoryService.IST)).build());
        audit.log("DISCOUNT_LIMIT_UPDATED", "PharmacySettings", SETTINGS_ID,
                "Pharmacist discount limit set to " + pharmacistDiscountPercent + "%");
        return response(saved.getPharmacistDiscountPercent(), saved.getUpdatedBy(), saved.getUpdatedAt());
    }

    private DiscountSettingsResponse response(int pharmacistDiscountPercent, String updatedBy,
                                               LocalDateTime updatedAt) {
        return new DiscountSettingsResponse(pharmacistDiscountPercent, staffDiscount, adminDiscount,
                updatedBy, updatedAt);
    }
}
