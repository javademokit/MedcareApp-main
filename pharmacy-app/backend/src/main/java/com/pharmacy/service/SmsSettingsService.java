package com.pharmacy.service;

import com.pharmacy.model.PharmacySettings;
import com.pharmacy.repo.Repos.PharmacySettingsRepository;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SmsSettingsService {
    private static final String SETTINGS_ID = "sms-policy";

    public record SmsSettings(boolean billSmsEnabled, String updatedBy, LocalDateTime updatedAt) {}

    private final PharmacySettingsRepository settings;
    private final AuditService audit;

    public SmsSettings get() {
        return settings.findById(SETTINGS_ID)
                .map(s -> new SmsSettings(s.getBillSmsEnabled() == null || s.getBillSmsEnabled(), s.getUpdatedBy(), s.getUpdatedAt()))
                .orElse(new SmsSettings(true, null, null));
    }

    public boolean isBillSmsEnabled() {
        try { return get().billSmsEnabled(); } catch (RuntimeException e) { return true; }
    }

    public SmsSettings update(boolean enabled, String admin) {
        PharmacySettings saved = settings.save(PharmacySettings.builder().id(SETTINGS_ID)
                .billSmsEnabled(enabled).updatedBy(admin)
                .updatedAt(LocalDateTime.now(InventoryService.IST)).build());
        audit.log("SMS_SETTING_UPDATED", "PharmacySettings", SETTINGS_ID,
                "Bill SMS " + (enabled ? "enabled" : "disabled"));
        return new SmsSettings(enabled, saved.getUpdatedBy(), saved.getUpdatedAt());
    }
}
