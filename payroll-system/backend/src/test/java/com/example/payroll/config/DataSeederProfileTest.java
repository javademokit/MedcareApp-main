package com.example.payroll.config;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.junit.jupiter.api.Assertions.assertFalse;

class DataSeederProfileTest {
    @Test
    void doesNotRegisterDemoDataSeederInDefaultOrProductionProfiles() {
        assertSeederAbsentInProfiles();
        assertSeederAbsentInProfiles("prod");
        assertSeederAbsentInProfiles("dev", "prod");
    }

    private void assertSeederAbsentInProfiles(String... profiles) {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().setActiveProfiles(profiles);
            context.register(DataSeeder.class);
            context.refresh();

            assertFalse(context.containsBean("dataSeeder"));
        }
    }
}
