package com.pharmacy.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class BootstrapUsersPropertiesTest {
    @Test
    void bindsDefaultUserDetailsFromIndexedProperties() {
        var source = new MapConfigurationPropertySource(Map.of(
                "app.default-users[0].username", "pharmacist",
                "app.default-users[0].full-name", "Demo Pharmacist",
                "app.default-users[0].password", "example-password",
                "app.default-users[0].roles[0]", "PHARMACIST",
                "app.default-users[0].pharmacist-reg-no", "KA-12345",
                "app.default-users[0].active", "true"));

        BootstrapUsersProperties properties = new Binder(source)
                .bind("app", Bindable.of(BootstrapUsersProperties.class))
                .orElseThrow(() -> new IllegalStateException("Default user properties did not bind"));

        assertEquals(1, properties.defaultUsers().size());
        var pharmacist = properties.defaultUsers().get(0);
        assertEquals("pharmacist", pharmacist.username());
        assertEquals("Demo Pharmacist", pharmacist.fullName());
        assertEquals("PHARMACIST", pharmacist.roles().get(0));
        assertEquals("KA-12345", pharmacist.pharmacistRegNo());
        assertTrue(pharmacist.active());
    }
}
