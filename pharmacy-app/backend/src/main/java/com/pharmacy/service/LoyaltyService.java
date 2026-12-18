package com.pharmacy.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Patient;
import com.pharmacy.model.PharmacySettings;
import com.pharmacy.repo.Repos.PatientRepository;
import com.pharmacy.repo.Repos.PharmacySettingsRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class LoyaltyService {
    private static final String SETTINGS_ID = "loyalty-policy";

    public record Policy(boolean enabled, int pointsPerBill, int redeemPoints, BigDecimal redeemValue,
                         String updatedBy, LocalDateTime updatedAt) {}
    public record UpdateRequest(boolean enabled, int pointsPerBill, int redeemPoints, BigDecimal redeemValue) {}
    public record PointsInfo(boolean registered, String patientRegNo, String name, String phone, int points,
                             boolean enabled, int pointsPerBill, int redeemPoints, BigDecimal redeemValue,
                             int redeemableBlocks, BigDecimal redeemableValue) {}

    private final PharmacySettingsRepository settings;
    private final PatientRepository patients;
    private final MongoTemplate mongo;
    private final AuditService audit;

    public Policy policy() {
        PharmacySettings s = settings.findById(SETTINGS_ID).orElse(null);
        if (s == null) return new Policy(true, 3, 100, BigDecimal.TEN, null, null);
        return new Policy(s.getLoyaltyEnabled() == null || s.getLoyaltyEnabled(),
                s.getPointsPerBill() == null ? 3 : s.getPointsPerBill(),
                s.getRedeemPoints() == null || s.getRedeemPoints() < 1 ? 100 : s.getRedeemPoints(),
                s.getRedeemValue() == null ? BigDecimal.TEN : s.getRedeemValue(),
                s.getUpdatedBy(), s.getUpdatedAt());
    }

    public Policy update(UpdateRequest r, String admin) {
        if (r.pointsPerBill() < 0 || r.pointsPerBill() > 1000) throw ApiException.bad("Points per bill must be between 0 and 1000.");
        if (r.redeemPoints() < 1 || r.redeemPoints() > 100000) throw ApiException.bad("Points needed to redeem must be at least 1.");
        if (r.redeemValue() == null || r.redeemValue().signum() <= 0) throw ApiException.bad("Rupee value must be more than 0.");
        PharmacySettings saved = settings.save(PharmacySettings.builder().id(SETTINGS_ID)
                .loyaltyEnabled(r.enabled()).pointsPerBill(r.pointsPerBill()).redeemPoints(r.redeemPoints())
                .redeemValue(r.redeemValue()).updatedBy(admin)
                .updatedAt(LocalDateTime.now(InventoryService.IST)).build());
        audit.log("LOYALTY_POLICY_UPDATED", "PharmacySettings", SETTINGS_ID,
                (r.enabled() ? "on" : "off") + ", " + r.pointsPerBill() + " pts/bill, " + r.redeemPoints() + " pts = Rs." + r.redeemValue());
        return policy();
    }

    public PointsInfo lookup(String phone) {
        Policy p = policy();
        Patient pt = patients.findByBranchIdAndPhone(BranchContext.requireBranchId(), PatientService.normalizePhone(phone)).orElse(null);
        if (pt == null) return new PointsInfo(false, null, null, null, 0, p.enabled(), p.pointsPerBill(), p.redeemPoints(), p.redeemValue(), 0, BigDecimal.ZERO);
        int pts = pt.getLoyaltyPoints() == null ? 0 : Math.max(0, pt.getLoyaltyPoints());
        int blocks = pts / p.redeemPoints();
        return new PointsInfo(true, pt.getPatientRegNo(), pt.getName(), pt.getPhone(), pts, p.enabled(),
                p.pointsPerBill(), p.redeemPoints(), p.redeemValue(), blocks, p.redeemValue().multiply(BigDecimal.valueOf(blocks)));
    }

    /** Validates a redemption request and returns the rupee discount (0 when nothing is redeemed). */
    public BigDecimal discountFor(Patient patient, Integer redeemPoints, BigDecimal billTotal) {
        if (redeemPoints == null || redeemPoints <= 0) return BigDecimal.ZERO;
        Policy p = policy();
        if (!p.enabled()) throw ApiException.bad("Reward points are turned off.");
        if (patient == null) throw ApiException.bad("Reward points need a registered customer.");
        int have = patient.getLoyaltyPoints() == null ? 0 : patient.getLoyaltyPoints();
        if (redeemPoints % p.redeemPoints() != 0) throw ApiException.bad("Points can be used in blocks of " + p.redeemPoints() + ".");
        if (redeemPoints > have) throw ApiException.bad("Customer has only " + have + " points.");
        BigDecimal discount = p.redeemValue().multiply(BigDecimal.valueOf(redeemPoints / p.redeemPoints()));
        if (discount.compareTo(billTotal) > 0) throw ApiException.bad("Points discount cannot be more than the bill total.");
        return discount;
    }

    public int pointsForNewBill() {
        Policy p = policy();
        return p.enabled() ? p.pointsPerBill() : 0;
    }

    public void adjust(String patientId, int delta) {
        if (patientId == null || delta == 0) return;
        mongo.updateFirst(query(where("id").is(patientId)), new Update().inc("loyaltyPoints", delta), Patient.class);
    }
}
