package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.PharmacySettings;
import com.pharmacy.repo.Repos.PharmacySettingsRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class DiscountSettingsServiceTest {
    @Mock private PharmacySettingsRepository settings;
    @Mock private AuditService audit;
    private DiscountSettingsService service;

    @BeforeEach
    void setUp() {
        service = new DiscountSettingsService(settings, audit);
        ReflectionTestUtils.setField(service, "defaultPharmacistDiscount", 50);
        ReflectionTestUtils.setField(service, "staffDiscount", 30);
        ReflectionTestUtils.setField(service, "adminDiscount", 50);
    }

    @Test
    void defaultsPharmacistLimitToFiftyPercentUntilAdminSetsAnotherLimit() {
        when(settings.findById("discount-policy")).thenReturn(Optional.empty());

        assertEquals(50, service.get().pharmacistDiscountPercent());
    }

    @Test
    void savesPharmacistLimitAndReturnsItForThePos() {
        when(settings.save(any(PharmacySettings.class))).thenAnswer(call -> call.getArgument(0));

        var result = service.update(45, "admin");

        assertEquals(45, result.pharmacistDiscountPercent());
        assertEquals(30, result.staffDiscountPercent());
        assertEquals("admin", result.updatedBy());
        verify(settings).save(any(PharmacySettings.class));
        verify(audit).log("DISCOUNT_LIMIT_UPDATED", "PharmacySettings", "discount-policy",
                "Pharmacist discount limit set to 45%");
    }

    @Test
    void returnsThePreviouslySavedPharmacistLimit() {
        when(settings.findById("discount-policy")).thenReturn(Optional.of(PharmacySettings.builder()
                .id("discount-policy").pharmacistDiscountPercent(42).updatedBy("admin").build()));

        assertEquals(42, service.get().pharmacistDiscountPercent());
    }

    @Test
    void rejectsPharmacistLimitsOutsideZeroToAdminMaximum() {
        assertThrows(ApiException.class, () -> service.update(-1, "admin"));
        assertThrows(ApiException.class, () -> service.update(51, "admin"));
    }
}
