package com.pharmacy.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.model.AppLicense;
import jakarta.annotation.PostConstruct;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

/**
 * Software licence. On first start the licence is issued for 30 days from that day.
 * To renew, the vendor sets app.license.expires-on (yyyy-MM-dd) or edits the app_license document.
 */
@Service
@RequiredArgsConstructor
public class LicenseService {
    public static final String ID = "main";
    public static final int TRIAL_DAYS = 30;
    public record Status(LocalDateTime expiresAt, LocalDate expiresOn, long daysLeft, boolean expired) {}

    private final MongoTemplate mongo;
    @Value("${app.license.expires-at:${app.license.expires-on:}}") private String overrideExpiry;
    private volatile Status cached;
    private volatile long cachedAt;

    @PostConstruct
    void init() {
        LocalDate today = LocalDate.now(InventoryService.IST);
        AppLicense lic = mongo.findById(ID, AppLicense.class);
        if (lic == null) {
            mongo.save(AppLicense.builder().id(ID).issuedOn(today).expiresOn(today.plusDays(TRIAL_DAYS)).expiresAt(today.plusDays(TRIAL_DAYS).atTime(23, 59, 59)).build());
        }
    }

    public Status status() {
        long now = System.currentTimeMillis();
        Status c = cached;
        if (c != null && now - cachedAt < 5_000) return c;
        LocalDateTime nowIst = LocalDateTime.now(InventoryService.IST);
        LocalDateTime expires;
        if (overrideExpiry != null && !overrideExpiry.isBlank()) {
            String v = overrideExpiry.trim();
            expires = v.length() <= 10 ? LocalDate.parse(v).atTime(23, 59, 59) : LocalDateTime.parse(v);
        } else {
            AppLicense lic = mongo.findOne(query(where("id").is(ID)), AppLicense.class);
            expires = lic == null ? nowIst.plusDays(TRIAL_DAYS)
                    : lic.getExpiresAt() != null ? lic.getExpiresAt() : lic.getExpiresOn().atTime(23, 59, 59);
        }
        long left = ChronoUnit.DAYS.between(nowIst.toLocalDate(), expires.toLocalDate());
        c = new Status(expires, expires.toLocalDate(), left, !nowIst.isBefore(expires));
        cached = c;
        cachedAt = now;
        return c;
    }

    public boolean isExpired() {
        try { return status().expired(); } catch (RuntimeException e) { return false; }
    }
}
