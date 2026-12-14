package com.pharmacy.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pharmacy.model.User;
import com.pharmacy.repo.Repos.BranchRepository;
import com.pharmacy.repo.Repos.UserRepository;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class DataSeederTest {
    @Mock private UserRepository users;
    @Mock private BranchRepository branches;
    @Mock private PasswordEncoder passwordEncoder;

    @Test
    void createsOnlyTheConfiguredAdminAndHashesPassword() {
        when(users.existsByUsernameIgnoreCase("admin")).thenReturn(false);
        when(passwordEncoder.encode("Arthur_1")).thenReturn("hashed-password");
        when(users.save(any(User.class))).thenAnswer(call -> call.getArgument(0));
        DataSeeder seeder = new DataSeeder(users, branches, passwordEncoder, new BootstrapUsersProperties(List.of(
                new BootstrapUsersProperties.SeedUser("admin", "Admin User", "Arthur_1",
                        List.of("ADMIN"), null, true),
                new BootstrapUsersProperties.SeedUser("pharmacist", "Pharmacist", "another-password",
                        List.of("PHARMACIST"), "REG-123", true))));

        seeder.run();

        ArgumentCaptor<User> captured = ArgumentCaptor.forClass(User.class);
        verify(users).save(captured.capture());
        assertEquals("admin", captured.getValue().getUsername());
        assertEquals("hashed-password", captured.getValue().getPasswordHash());
        assertEquals(Set.of("ADMIN"), captured.getValue().getRoles());
    }

    @Test
    void doesNotOverwriteAnExistingAdmin() {
        when(users.existsByUsernameIgnoreCase("admin")).thenReturn(true);
        DataSeeder seeder = new DataSeeder(users, branches, passwordEncoder, new BootstrapUsersProperties(List.of(
                new BootstrapUsersProperties.SeedUser("admin", "Admin User", "Arthur_1",
                        List.of("ADMIN"), null, true))));

        seeder.run();

        verify(users, never()).save(any(User.class));
        verify(passwordEncoder, never()).encode(anyString());
    }

    @Test
    void rejectsDuplicateConfiguredAdminAccounts() {
        DataSeeder seeder = new DataSeeder(users, branches, passwordEncoder, new BootstrapUsersProperties(List.of(
                new BootstrapUsersProperties.SeedUser("admin", "Admin User", "Arthur_1",
                        List.of("ADMIN"), null, true),
                new BootstrapUsersProperties.SeedUser("owner", "Second Admin", "another-password",
                        List.of("ADMIN"), null, true))));

        assertThrows(IllegalStateException.class, seeder::run);
    }
}
