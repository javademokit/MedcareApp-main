package com.pharmacy.config;

import com.pharmacy.model.*;
import com.pharmacy.repo.Repos.*;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** Seeds configured default users without overwriting existing records. */
@Component
@RequiredArgsConstructor
public class DataSeeder implements CommandLineRunner {
    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);
    private static final String DEMO_PHARMACIST_USERNAME = "pharmacist";
    private static final String DEMO_PHARMACIST_NAME = "Demo Pharmacist";
    private static final String LEGACY_DEMO_PHARMACIST_REG_NO = "KA-12345";

    private final UserRepository users;
    private final BranchRepository branches;
    private final SaleRepository sales;
    private final PasswordEncoder enc;
    private final BootstrapUsersProperties bootstrapUsers;
    @Value("${pharmacy.default-admin-password:}")
    private String defaultAdminPassword;
    @Value("${pharmacy.demo-data.enabled:false}")
    private boolean demoDataEnabled;

    @Override
    public void run(String... args) {
        List<BootstrapUsersProperties.SeedUser> configuredUsers = bootstrapUsers.defaultUsers();
        removeLegacyDemoPharmacistRegistration();
        if (demoDataEnabled) deactivateLegacyDemoUsers();
        boolean configuredAdmin = configuredUsers.stream().anyMatch(user -> hasOnlyRole(user, "ADMIN"));
        if (demoDataEnabled && users.count() == 0 && !configuredAdmin) {
            if (defaultAdminPassword == null || defaultAdminPassword.length() < 8
                    || defaultAdminPassword.length() > 100)
                throw new IllegalStateException("Set pharmacy.default-admin-password to a password between 8 and 100 characters.");
            user("admin", "Admin User", defaultAdminPassword, Set.of("ADMIN"), null);
        }
        Set<String> seededUsernames = new HashSet<>();
        Set<String> seededRoles = new HashSet<>();
        for (BootstrapUsersProperties.SeedUser configuredUser : configuredUsers)
            seedConfiguredUser(configuredUser, seededUsernames, seededRoles);
    }

    private void deactivateLegacyDemoUsers() {
        deactivateLegacyDemoUser("manager", "Store Manager", "MANAGER");
        deactivateLegacyDemoUser("cashier", "Counter Cashier", "CASHIER");
    }

    private void deactivateLegacyDemoUser(String username, String fullName, String role) {
        users.findByUsernameIgnoreCase(username)
                .filter(user -> user.isActive() && fullName.equals(user.getFullName())
                        && user.getRoles() != null && user.getRoles().contains(role))
                .ifPresent(user -> {
                    user.setActive(false);
                    users.save(user);
                    log.info("Deactivated legacy demo {} account '{}'.", role, username);
                });
    }

    private void removeLegacyDemoPharmacistRegistration() {
        users.findByUsernameIgnoreCase(DEMO_PHARMACIST_USERNAME)
                .filter(user -> DEMO_PHARMACIST_NAME.equals(user.getFullName())
                        && LEGACY_DEMO_PHARMACIST_REG_NO.equals(user.getPharmacistRegNo()))
                .ifPresent(user -> {
                    user.setPharmacistRegNo(null);
                    user.setActive(false);
                    users.save(user);

                    List<Sale> legacySales = sales.findAllByCreatedByAndPharmacistRegNo(
                            DEMO_PHARMACIST_USERNAME, LEGACY_DEMO_PHARMACIST_REG_NO);
                    legacySales.forEach(sale -> sale.setPharmacistRegNo(null));
                    if (!legacySales.isEmpty()) sales.saveAll(legacySales);
                    log.warn("Disabled the seeded demo pharmacist and removed its placeholder registration number "
                            + "from {} legacy invoices. Create a pharmacist account with the real registration number.",
                            legacySales.size());
                });
    }

    private void seedConfiguredUser(BootstrapUsersProperties.SeedUser configured, Set<String> seededUsernames,
                                    Set<String> seededRoles) {
        String username = configured.username() == null ? "" : configured.username().trim().toLowerCase(Locale.ROOT);
        String fullName = configured.fullName() == null ? "" : configured.fullName().trim();
        String password = configured.password();
        List<String> configuredRoles = configured.roles() == null ? List.of() : configured.roles();
        Set<String> roles = configuredRoles.stream().map(role -> role.toUpperCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        String pharmacistRegNo = configured.pharmacistRegNo() == null ? "" : configured.pharmacistRegNo().trim();
        Set<String> allowedRoles = Set.of("ADMIN", "PHARMACIST");

        if (roles.size() != 1 || !allowedRoles.containsAll(roles)) {
            deactivateConfiguredUser(username, fullName, roles);
            log.warn("Ignoring configured default account '{}'; only one Admin and one licensed Pharmacist account are supported.",
                    username);
            return;
        }
        String role = roles.iterator().next();
        if (role.equals("PHARMACIST")
                && (pharmacistRegNo.isBlank() || LEGACY_DEMO_PHARMACIST_REG_NO.equalsIgnoreCase(pharmacistRegNo))) {
            deactivateConfiguredUser(username, fullName, roles);
            log.warn("Ignoring configured Pharmacist account '{}'; a real registration number is required.", username);
            return;
        }
        if (!username.matches("[a-z0-9._-]{3,50}") || fullName.isBlank() || password == null
                || password.length() < 8 || password.length() > 100)
            throw new IllegalStateException("Configured default user is invalid");
        if (!seededUsernames.add(username)) throw new IllegalStateException("Duplicate username in default user configuration");
        if (!seededRoles.add(role)) {
            deactivateConfiguredUser(username, fullName, roles);
            log.warn("Ignoring duplicate configured default role '{}' for username '{}'.", role, username);
            return;
        }
        if (users.existsByUsernameIgnoreCase(username)) return;

        users.save(User.builder().username(username).fullName(fullName).passwordHash(enc.encode(password))
                .roles(roles).pharmacistRegNo(roles.contains("PHARMACIST") ? pharmacistRegNo : null)
                .branchId(defaultBranchId()).active(configured.active()).build());
    }

    private static boolean hasOnlyRole(BootstrapUsersProperties.SeedUser user, String role) {
        return user.roles() != null && user.roles().size() == 1 && role.equalsIgnoreCase(user.roles().get(0));
    }

    private void deactivateConfiguredUser(String username, String fullName, Set<String> roles) {
        if (username.isBlank() || fullName.isBlank() || roles.size() != 1) return;
        users.findByUsernameIgnoreCase(username)
                .filter(user -> user.isActive() && fullName.equals(user.getFullName())
                        && roles.equals(user.getRoles()))
                .ifPresent(user -> {
                    user.setActive(false);
                    users.save(user);
                    log.info("Deactivated removed default account '{}'.", username);
                });
    }

    private void user(String u, String name, String pw, Set<String> roles, String reg) {
        users.save(User.builder().username(u).fullName(name).passwordHash(enc.encode(pw)).roles(roles)
                .branchId(defaultBranchId()).pharmacistRegNo(reg).active(true).build());
    }

    private String defaultBranchId() {
        return branches.findAll().stream()
                .min(java.util.Comparator.comparing(Branch::getCreatedAt,
                        java.util.Comparator.nullsLast(java.time.LocalDateTime::compareTo)))
                .map(Branch::getId).orElse(null);
    }
}
