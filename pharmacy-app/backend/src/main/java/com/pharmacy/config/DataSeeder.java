package com.pharmacy.config;

import com.pharmacy.model.*;
import com.pharmacy.repo.Repos.*;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** Creates the single configured initial Admin without overwriting existing records. */
@Component
@RequiredArgsConstructor
public class DataSeeder implements CommandLineRunner {
    private final UserRepository users;
    private final BranchRepository branches;
    private final PasswordEncoder enc;
    private final BootstrapUsersProperties bootstrapUsers;

    @Override
    public void run(String... args) {
        Set<String> seededUsernames = new HashSet<>();
        Set<String> seededRoles = new HashSet<>();
        for (BootstrapUsersProperties.SeedUser configuredUser : bootstrapUsers.defaultUsers())
            seedConfiguredAdmin(configuredUser, seededUsernames, seededRoles);
    }

    private void seedConfiguredAdmin(BootstrapUsersProperties.SeedUser configured, Set<String> seededUsernames,
                                     Set<String> seededRoles) {
        String username = configured.username() == null ? "" : configured.username().trim().toLowerCase(Locale.ROOT);
        String fullName = configured.fullName() == null ? "" : configured.fullName().trim();
        String password = configured.password();
        List<String> configuredRoles = configured.roles() == null ? List.of() : configured.roles();
        Set<String> roles = configuredRoles.stream().map(role -> role.toUpperCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());

        if (!roles.equals(Set.of("ADMIN"))) return;
        if (!seededRoles.add("ADMIN")) throw new IllegalStateException("Only one initial Admin may be configured");
        if (!username.matches("[a-z0-9._-]{3,50}") || fullName.isBlank() || password == null
                || password.length() < 8 || password.length() > 100)
            throw new IllegalStateException("Configured initial Admin account is invalid");
        if (!seededUsernames.add(username))
            throw new IllegalStateException("Duplicate username in default Admin configuration");
        if (users.existsByUsernameIgnoreCase(username)) return;

        users.save(User.builder().username(username).fullName(fullName).passwordHash(enc.encode(password))
                .roles(Set.of("ADMIN"))
                .branchId(defaultBranchId()).active(configured.active()).build());
    }

    private String defaultBranchId() {
        return branches.findAll().stream()
                .min(java.util.Comparator.comparing(Branch::getCreatedAt,
                        java.util.Comparator.nullsLast(java.time.LocalDateTime::compareTo)))
                .map(Branch::getId).orElse(null);
    }
}
