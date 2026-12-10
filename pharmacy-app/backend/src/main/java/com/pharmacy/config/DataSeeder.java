package com.pharmacy.config;

import com.pharmacy.model.*;
import com.pharmacy.repo.Repos.*;
import java.math.BigDecimal;
import java.time.LocalDate;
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

/** Seeds configured default users, medicines and stock without overwriting existing records. */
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
    private final MedicineRepository medicines;
    private final BatchRepository batches;
    private final SupplierRepository suppliers;
    private final PasswordEncoder enc;
    private final BootstrapUsersProperties bootstrapUsers;
    @Value("${pharmacy.demo-data.enabled:true}")
    private boolean demoDataEnabled;

    @Override
    public void run(String... args) {
        List<BootstrapUsersProperties.SeedUser> configuredUsers = bootstrapUsers.defaultUsers();
        removeLegacyDemoPharmacistRegistration();
        if (demoDataEnabled && users.count() == 0 && configuredUsers.isEmpty()) {
            user("admin", "Admin User", "Admin@12345", Set.of("ADMIN"), null);
            user("manager", "Store Manager", "Manager@12345", Set.of("MANAGER"), null);
            user("cashier", "Counter Cashier", "Cashier@12345", Set.of("CASHIER"), null);
        }
        Set<String> seededUsernames = new HashSet<>();
        for (BootstrapUsersProperties.SeedUser configuredUser : configuredUsers)
            seedConfiguredUser(configuredUser, seededUsernames);
        if (demoDataEnabled && medicines.count() == 0) {
            Supplier s = suppliers.save(Supplier.builder().name("Demo Pharma Distributors").gstin("29ABCDE1234F1Z5")
                    .drugLicenceNo("KA-WS-0001").phone("9999999999").address("Bengaluru").build());
            LocalDate now = LocalDate.now();
            seed(s, "Dolo 650", "Paracetamol 650mg", "Micro Labs", "Tablet", 15, "30049099", "12", "OTC", 60, "D650A1", now.plusMonths(14), "33.00");
            seed(s, "Dolo 650", "Paracetamol 650mg", "Micro Labs", null, 15, null, null, null, 0, "D650B2", now.plusMonths(5), "33.00");
            seed(s, "Azithral 500", "Azithromycin 500mg", "Alembic", "Tablet", 5, "30042019", "12", "H", 30, "AZ500K", now.plusMonths(10), "118.00");
            seed(s, "Alprax 0.25", "Alprazolam 0.25mg", "Torrent", "Tablet", 10, "30049099", "12", "H1", 20, "ALP25Z", now.plusMonths(8), "42.00");
            seed(s, "Crocin Advance", "Paracetamol 500mg", "GSK", "Tablet", 15, "30049099", "12", "OTC", 40, "CRA500", now.plusDays(45), "20.00");
        }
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

    private void seedConfiguredUser(BootstrapUsersProperties.SeedUser configured, Set<String> seededUsernames) {
        String username = configured.username() == null ? "" : configured.username().trim().toLowerCase(Locale.ROOT);
        String fullName = configured.fullName() == null ? "" : configured.fullName().trim();
        String password = configured.password();
        List<String> configuredRoles = configured.roles() == null ? List.of() : configured.roles();
        Set<String> roles = configuredRoles.stream().map(role -> role.toUpperCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        String pharmacistRegNo = configured.pharmacistRegNo() == null ? "" : configured.pharmacistRegNo().trim();
        Set<String> allowedRoles = Set.of("ADMIN", "MANAGER", "PHARMACIST", "CASHIER", "STOREKEEPER", "AUDITOR");

        if (!username.matches("[a-z0-9._-]{3,50}") || fullName.isBlank() || password == null
                || password.length() < 8 || password.length() > 100 || roles.size() != 1
                || !allowedRoles.containsAll(roles) || (roles.contains("PHARMACIST") && pharmacistRegNo.isBlank()))
            throw new IllegalStateException("Configured default user is invalid");
        if (!seededUsernames.add(username)) throw new IllegalStateException("Duplicate username in default user configuration");
        if (users.existsByUsernameIgnoreCase(username)) return;

        users.save(User.builder().username(username).fullName(fullName).passwordHash(enc.encode(password))
                .roles(roles).pharmacistRegNo(roles.contains("PHARMACIST") ? pharmacistRegNo : null)
                .branchId(defaultBranchId()).active(configured.active()).build());
    }

    private void user(String u, String name, String pw, Set<String> roles, String reg) {
        users.save(User.builder().username(u).fullName(name).passwordHash(enc.encode(pw)).roles(roles)
                .branchId(defaultBranchId()).pharmacistRegNo(reg).active(true).build());
    }

    private void seed(Supplier s, String brand, String generic, String mfr, String form, int units, String hsn, String gst,
                      String schedule, int reorder, String batchNo, LocalDate expiry, String mrp) {
        Medicine m = medicines.findAll().stream().filter(x -> x.getBrandName().equals(brand)).findFirst().orElse(null);
        if (m == null) m = medicines.save(Medicine.builder().brandName(brand).genericName(generic).manufacturer(mfr).dosageForm(form)
                .unitsPerPack(units).hsnCode(hsn).gstPercent(new BigDecimal(gst)).schedule(schedule).storage("ROOM")
                .reorderLevel(reorder).active(true).build());
        batches.save(Batch.builder().branchId(defaultBranchId()).medicineId(m.getId()).batchNo(batchNo)
                .mfgDate(LocalDate.now().minusMonths(4)).expiryDate(expiry)
                .purchaseRate(new BigDecimal(mrp).multiply(new BigDecimal("0.75"))).mrp(new BigDecimal(mrp))
                .qtyAvailable(units * 20).supplierId(s.getId()).status("ACTIVE").build());
    }

    private String defaultBranchId() {
        return branches.findAll().stream()
                .min(java.util.Comparator.comparing(Branch::getCreatedAt,
                        java.util.Comparator.nullsLast(java.time.LocalDateTime::compareTo)))
                .map(Branch::getId).orElse(null);
    }
}
