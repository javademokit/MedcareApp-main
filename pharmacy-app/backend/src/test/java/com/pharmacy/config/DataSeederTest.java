package com.pharmacy.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pharmacy.model.User;
import com.pharmacy.model.Sale;
import com.pharmacy.repo.Repos.BranchRepository;
import com.pharmacy.repo.Repos.SaleRepository;
import com.pharmacy.repo.Repos.UserRepository;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class DataSeederTest {
    @Mock private UserRepository users;
    @Mock private BranchRepository branches;
    @Mock private SaleRepository sales;
    @Mock private PasswordEncoder passwordEncoder;

    @Test
    void seedsConfiguredUsersAndHashesTheirPasswords() {
        when(users.existsByUsernameIgnoreCase(anyString())).thenReturn(false);
        when(passwordEncoder.encode(anyString())).thenAnswer(call -> "hashed-" + call.getArgument(0));
        when(users.save(any(User.class))).thenAnswer(call -> call.getArgument(0));
        BootstrapUsersProperties properties = new BootstrapUsersProperties(List.of(
                new BootstrapUsersProperties.SeedUser("omc", "OMC Admin", "examplepass", List.of("ADMIN"), null, true),
                new BootstrapUsersProperties.SeedUser("pharmacist", "Demo Pharmacist", "examplepass",
                        List.of("PHARMACIST"), "TEST-REG-123", true)));
        DataSeeder seeder = new DataSeeder(users, branches, sales, passwordEncoder, properties);

        seeder.run();

        ArgumentCaptor<User> captured = ArgumentCaptor.forClass(User.class);
        verify(users, times(2)).save(captured.capture());
        List<User> seeded = captured.getAllValues();
        assertEquals("omc", seeded.get(0).getUsername());
        assertEquals(Set.of("ADMIN"), seeded.get(0).getRoles());
        assertEquals("hashed-examplepass", seeded.get(0).getPasswordHash());
        assertEquals("pharmacist", seeded.get(1).getUsername());
        assertEquals("TEST-REG-123", seeded.get(1).getPharmacistRegNo());
        assertEquals(Set.of("PHARMACIST"), seeded.get(1).getRoles());
    }

    @Test
    void defaultSeedCreatesOnlyAdminWithoutInventingPharmacistRegistration() {
        when(users.count()).thenReturn(0L);
        when(users.save(any(User.class))).thenAnswer(call -> call.getArgument(0));
        when(passwordEncoder.encode(anyString())).thenAnswer(call -> "hashed-" + call.getArgument(0));
        DataSeeder seeder = new DataSeeder(users, branches, sales, passwordEncoder,
                new BootstrapUsersProperties(List.of()));
        ReflectionTestUtils.setField(seeder, "defaultAdminPassword", "examplepass");
        ReflectionTestUtils.setField(seeder, "demoDataEnabled", true);

        seeder.run();

        ArgumentCaptor<User> captured = ArgumentCaptor.forClass(User.class);
        verify(users).save(captured.capture());
        assertEquals("admin", captured.getValue().getUsername());
        assertEquals(Set.of("ADMIN"), captured.getValue().getRoles());
    }

    @Test
    void requiresAnExplicitPasswordForDefaultAdmin() {
        when(users.count()).thenReturn(0L);
        DataSeeder seeder = new DataSeeder(users, branches, sales, passwordEncoder,
                new BootstrapUsersProperties(List.of()));
        ReflectionTestUtils.setField(seeder, "demoDataEnabled", true);

        IllegalStateException error = assertThrows(IllegalStateException.class, seeder::run);

        assertEquals("Set pharmacy.default-admin-password to a password between 8 and 100 characters.",
                error.getMessage());
        verify(users, org.mockito.Mockito.never()).save(any(User.class));
    }

    @Test
    void deactivatesOnlyKnownLegacyDemoManagerAndCashierAccounts() {
        User manager = User.builder().username("manager").fullName("Store Manager")
                .roles(Set.of("MANAGER")).active(true).build();
        User cashier = User.builder().username("cashier").fullName("Counter Cashier")
                .roles(Set.of("CASHIER")).active(true).build();
        when(users.findByUsernameIgnoreCase("manager")).thenReturn(Optional.of(manager));
        when(users.findByUsernameIgnoreCase("cashier")).thenReturn(Optional.of(cashier));
        when(users.findByUsernameIgnoreCase("pharmacist")).thenReturn(Optional.empty());
        when(users.count()).thenReturn(2L);
        when(users.save(any(User.class))).thenAnswer(call -> call.getArgument(0));
        DataSeeder seeder = new DataSeeder(users, branches, sales, passwordEncoder,
                new BootstrapUsersProperties(List.of()));
        ReflectionTestUtils.setField(seeder, "demoDataEnabled", true);

        seeder.run();

        assertFalse(manager.isActive());
        assertFalse(cashier.isActive());
        verify(users, times(2)).save(any(User.class));
    }

    @Test
    void bootstrapConfigurationKeepsOnlyAdminAndLicensedPharmacist() {
        when(users.count()).thenReturn(0L);
        when(users.existsByUsernameIgnoreCase(anyString())).thenReturn(false);
        when(users.findByUsernameIgnoreCase(anyString())).thenReturn(Optional.empty());
        when(passwordEncoder.encode(anyString())).thenAnswer(call -> "hashed-" + call.getArgument(0));
        when(users.save(any(User.class))).thenAnswer(call -> call.getArgument(0));
        BootstrapUsersProperties properties = new BootstrapUsersProperties(List.of(
                new BootstrapUsersProperties.SeedUser("admin", "Admin User", "examplepass", List.of("ADMIN"), null, true),
                new BootstrapUsersProperties.SeedUser("cashier", "Counter Cashier", "examplepass", List.of("CASHIER"), null, true),
                new BootstrapUsersProperties.SeedUser("manager", "Store Manager", "examplepass", List.of("MANAGER"), null, true),
                new BootstrapUsersProperties.SeedUser("omc", "OMC Admin", "examplepass", List.of("ADMIN"), null, true),
                new BootstrapUsersProperties.SeedUser("pharmacist", "Demo Pharmacist", "examplepass",
                        List.of("PHARMACIST"), "KA-12345", true)));
        DataSeeder seeder = new DataSeeder(users, branches, sales, passwordEncoder, properties);
        ReflectionTestUtils.setField(seeder, "demoDataEnabled", true);

        seeder.run();

        ArgumentCaptor<User> captured = ArgumentCaptor.forClass(User.class);
        verify(users).save(captured.capture());
        assertEquals("admin", captured.getValue().getUsername());
        assertEquals(Set.of("ADMIN"), captured.getValue().getRoles());
    }

    @Test
    void disablesLegacyDemoPharmacistAndRemovesPlaceholderFromItsInvoices() {
        User legacyUser = User.builder().username("pharmacist").fullName("Demo Pharmacist")
                .pharmacistRegNo("KA-12345").active(true).build();
        Sale legacySale = Sale.builder().createdBy("pharmacist").pharmacistRegNo("KA-12345").build();
        when(users.findByUsernameIgnoreCase("pharmacist")).thenReturn(Optional.of(legacyUser));
        when(sales.findAllByCreatedByAndPharmacistRegNo("pharmacist", "KA-12345"))
                .thenReturn(List.of(legacySale));
        DataSeeder seeder = new DataSeeder(users, branches, sales, passwordEncoder,
                new BootstrapUsersProperties(List.of()));

        seeder.run();

        assertNull(legacyUser.getPharmacistRegNo());
        assertFalse(legacyUser.isActive());
        assertNull(legacySale.getPharmacistRegNo());
        verify(users).save(legacyUser);
        verify(sales).saveAll(List.of(legacySale));
    }

    @Test
    void productionModeDoesNotSeedFallbackAdmin() {
        DataSeeder seeder = new DataSeeder(users, branches, sales, passwordEncoder,
                new BootstrapUsersProperties(List.of()));
        ReflectionTestUtils.setField(seeder, "demoDataEnabled", false);

        seeder.run();

        verify(users, org.mockito.Mockito.never()).save(any(User.class));
    }
}
