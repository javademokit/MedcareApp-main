package com.pharmacy.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.*;
import com.pharmacy.repo.Repos.*;
import com.pharmacy.web.Dto.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;
import java.util.logging.Level;
import java.util.logging.Logger;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@RequiredArgsConstructor
public class SalesService {
    private static final Logger log = Logger.getLogger(SalesService.class.getName());
    static final Set<String> RESTRICTED = Set.of("H", "H1", "X", "NDPS");
    private static final Set<String> STATUTORY_REGISTER_SCHEDULES = Set.of("H1", "X", "NDPS");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    /** GST rates accepted for manually added items (Indian GST slabs, including the older 12% and 28%). */
    static final Set<BigDecimal> MANUAL_ITEM_GST_RATES = Set.of(
            new BigDecimal("0"), new BigDecimal("0.25"), new BigDecimal("3"), new BigDecimal("5"),
            new BigDecimal("12"), new BigDecimal("18"), new BigDecimal("28"), new BigDecimal("40"));

    private final MedicineRepository medicines;
    private final SaleRepository sales;
    private final PatientService patients;
    private final RegisterRepository registers;
    private final UserRepository users;
    private final MedicineService medicineService;
    private final MongoTemplate mongo;
    private final AuditService audit;
    private final DiscountSettingsService discountSettings;
    private final PharmacyProfileService pharmacyProfile;
    private final InvoiceSmsService invoiceSms;
    private final SmsSettingsService smsSettings;
    private final LoyaltyService loyalty;
    private final com.pharmacy.repo.Repos.PatientRepository patientRepo;

    @Value("${pharmacy.max-discount-percent:30}") private int maxDiscount;
    @org.springframework.beans.factory.annotation.Autowired(required = false) private AuditLockService locks;
    private void assertPeriodOpen(java.time.LocalDate date) { if (locks != null) locks.assertUnlocked(date); }
    @Value("${pharmacy.admin-max-discount-percent:50}") private int adminMaxDiscount;

    static boolean has(Authentication a, String role) {
        return a.getAuthorities().stream().anyMatch(g -> g.getAuthority().equals("ROLE_" + role));
    }

    static User resolveDispensingPharmacist(Authentication auth, User currentUser, String branchId,
                                             String selectedUsername, UserRepository users) {
        if (has(auth, "PHARMACIST") && branchId.equals(currentUser.getBranchId())) return currentUser;
        if (!has(auth, "ADMIN") || isBlank(selectedUsername)) return null;
        return users.findByUsername(selectedUsername)
                .filter(User::isActive)
                .filter(user -> user.getRoles() != null && user.getRoles().contains("PHARMACIST"))
                .filter(user -> branchId.equals(user.getBranchId()))
                .orElseThrow(() -> ApiException.forbidden(
                        "Select an active registered Pharmacist linked to this branch"));
    }

    static boolean supportsLooseUnitSale(String dosageForm) {
        String form = dosageForm == null ? "" : dosageForm.toLowerCase(Locale.ROOT);
        return form.contains("tablet") || form.contains("capsule");
    }

    static boolean isBottleForm(String dosageForm) {
        String form = dosageForm == null ? "" : dosageForm.toLowerCase(Locale.ROOT);
        return form.contains("syrup") || form.contains("sysroup") || form.contains("syroup")
                || form.contains("suspension") || form.contains("solution") || form.contains("liquid")
                || form.contains("drop") || form.contains("elixir") || form.contains("bottle");
    }

    static int sellableUnitsForBatch(Medicine medicine, Batch batch) {
        int packSize = medicine.getUnitsPerPack();
        int available = batch.getQtyAvailable();
        if (supportsLooseUnitSale(medicine.getDosageForm())) return available;
        return packSize < 1 ? 0 : available / packSize * packSize;
    }

    static void validateSaleQuantity(Medicine medicine, int quantity) {
        int packSize = medicine.getUnitsPerPack();
        if (packSize < 1) throw ApiException.bad(medicine.getBrandName() + ": pack size is not configured");
        if (!supportsLooseUnitSale(medicine.getDosageForm()) && quantity % packSize != 0) {
            String packageName = isBottleForm(medicine.getDosageForm()) ? "bottle" : "pack";
            throw ApiException.bad(medicine.getBrandName() + " must be sold as a complete " + packageName);
        }
    }

    static int discountCap(Authentication auth, int staffCap, int pharmacistCap, int adminCap) {
        if (has(auth, "ADMIN")) return adminCap;
        if (has(auth, "PHARMACIST")) return pharmacistCap;
        return staffCap;
    }

    static void validatePharmacistRegistration(String registrationNumber) {
        if (isBlank(registrationNumber))
            throw ApiException.forbidden("Your pharmacist account needs a registration number before dispensing prescription medicines");
    }

    /** POS search: medicine + sellable stock + MRP and expiry of the batch that FEFO will pick first. */
    public List<LookupRow> lookup(String q, PatientGroup patientGroup) {
        List<LookupRow> rows = new ArrayList<>();
        boolean quickPicks = q == null || q.isBlank();
        int candidateLimit = quickPicks ? 30 : 15;
        for (Medicine m : medicineService.search(q, candidateLimit, patientGroup)) {
            List<Batch> bs = sellableBatches(m.getId());
            int stock = bs.stream().mapToInt(b -> sellableUnitsForBatch(m, b)).sum();
            List<NoExpiryBatch> noExpiry = noExpiryBatches(m.getId());
            if (quickPicks && stock == 0 && noExpiry.isEmpty()) continue;
            Batch first = bs.stream().filter(b -> sellableUnitsForBatch(m, b) > 0).findFirst().orElse(null);
            rows.add(new LookupRow(m.getId(), m.getBrandName(), m.getGenericName(), m.getDosageForm(), m.getSchedule(), m.getGstPercent(),
                    m.getUnitsPerPack(), stock, first == null ? null : first.getMrp(),
                    first == null ? null : first.getExpiryDate(), m.getPatientGroup(), noExpiry));
            if (quickPicks && rows.size() == 6) break;
        }
        return rows;
    }

    public LookupRow lookupById(String medicineId) {
        Medicine medicine = medicines.findById(medicineId).filter(Medicine::isActive)
                .orElseThrow(() -> ApiException.notFound("Medicine not found"));
        List<Batch> batches = sellableBatches(medicineId);
        int stock = batches.stream().mapToInt(batch -> sellableUnitsForBatch(medicine, batch)).sum();
        Batch first = batches.stream().filter(batch -> sellableUnitsForBatch(medicine, batch) > 0)
                .findFirst().orElse(null);
        return new LookupRow(medicine.getId(), medicine.getBrandName(), medicine.getGenericName(),
                medicine.getDosageForm(), medicine.getSchedule(), medicine.getGstPercent(),
                medicine.getUnitsPerPack(), stock, first == null ? null : first.getMrp(),
                first == null ? null : first.getExpiryDate(), medicine.getPatientGroup(),
                noExpiryBatches(medicineId));
    }

    private List<NoExpiryBatch> noExpiryBatches(String medicineId) {
        return mongo.find(query(where("branchId").is(BranchContext.requireBranchId())
                        .and("medicineId").is(medicineId).and("status").is("ACTIVE")
                        .and("expiryDate").is(null).and("qtyAvailable").gt(0)), Batch.class).stream()
                .map(batch -> new NoExpiryBatch(batch.getId(), batch.getBatchNo(), batch.getQtyAvailable())).toList();
    }

    private List<Batch> sellableBatches(String medicineId) {
        return mongo.find(query(where("branchId").is(BranchContext.requireBranchId())
                .and("medicineId").is(medicineId).and("status").is("ACTIVE")
                .and("expiryDate").gt(LocalDate.now(InventoryService.IST)).and("qtyAvailable").gt(0))
                .with(Sort.by("expiryDate")), Batch.class); // FEFO
    }

    @Transactional
    public Sale create(SaleRequest req, Authentication auth) {
        List<SaleItemReq> catalogItems = req.items() == null ? List.of() : req.items();
        List<ManualSaleItemReq> manualItems = req.manualItems() == null ? List.of() : req.manualItems();
        if (catalogItems.isEmpty() && manualItems.isEmpty())
            throw ApiException.bad("Add at least one item to the bill");
        validatePatientDetails(req.patientType(), req.patientAge());
        String customerPhone = PatientService.normalizePhone(req.customerPhone());
        String user = auth.getName();
        String branchId = BranchContext.requireBranchId();
        assertPeriodOpen(LocalDate.now(InventoryService.IST));
        PharmacyProfileResponse profile = pharmacyProfile.get();
        boolean pharmacist = has(auth, "PHARMACIST");
        User currentUser = users.findByUsername(user).orElseThrow();
        User dispensingPharmacist = resolveDispensingPharmacist(
                auth, currentUser, branchId, req.dispensingPharmacistUsername(), users);
        int pharmacistCap = pharmacist && !has(auth, "ADMIN")
                ? discountSettings.get().pharmacistDiscountPercent() : maxDiscount;
        int cap = discountCap(auth, maxDiscount, pharmacistCap, adminMaxDiscount);
        List<Sale.Line> lines = new ArrayList<>();
        List<StockMovement> movements = new ArrayList<>();
        boolean needsStatutoryDetails = false;
        boolean needsPharmacistDispensing = false;

        if (req.redeemPoints() != null && req.redeemPoints() > 0) {
            Patient redeemer = patientRepo.findByBranchIdAndPhone(branchId, customerPhone).orElse(null);
            loyalty.discountFor(redeemer, req.redeemPoints(), new BigDecimal("999999999"));
        }

        for (SaleItemReq it : catalogItems) {
            Medicine m = medicines.findById(it.medicineId()).filter(Medicine::isActive)
                    .orElseThrow(() -> ApiException.notFound("Medicine not found"));
            boolean restricted = RESTRICTED.contains(m.getSchedule());
            if (requiresStatutoryDetails(m.getSchedule())) needsStatutoryDetails = true;
            if (restricted) {
                if (dispensingPharmacist == null)
                    throw ApiException.forbidden(m.getBrandName() + " (Schedule " + m.getSchedule()
                            + ") requires a registered Pharmacist to dispense it");
                validatePharmacistRegistration(dispensingPharmacist.getPharmacistRegNo());
                needsPharmacistDispensing = true;
            }
            validateSaleQuantity(m, it.qty());
            BigDecimal discountAmountPerPack = it.discountAmountPerPack() == null
                    ? BigDecimal.ZERO : it.discountAmountPerPack();
            List<Batch> bs = sellableBatches(m.getId());
            int available = bs.stream().mapToInt(b -> sellableUnitsForBatch(m, b)).sum();
            if (available < it.qty())
                throw ApiException.bad(m.getBrandName() + ": only " + available + " units in stock");

            int remaining = it.qty();
            for (Batch b : bs) {
                if (remaining == 0) break;
                BigDecimal discountPercent = discountAmountPerPack.multiply(HUNDRED)
                        .divide(b.getMrp(), 6, RoundingMode.HALF_UP);
                if (discountPercent.compareTo(BigDecimal.valueOf(cap)) > 0) {
                    throw ApiException.bad("Discount cannot exceed your limit of " + cap + "%.");
                }
                int take = Math.min(remaining, sellableUnitsForBatch(m, b));
                if (take == 0) continue;
                // atomic guard against concurrent billing of the same batch
                Batch upd = mongo.findAndModify(
                        query(where("id").is(b.getId()).and("branchId").is(branchId)
                                .and("qtyAvailable").gte(take).and("status").is("ACTIVE")),
                        new Update().inc("qtyAvailable", -take), FindAndModifyOptions.options().returnNew(true), Batch.class);
                if (upd == null) throw ApiException.conflict("Stock changed while billing " + m.getBrandName() + ". Please retry.");
                remaining -= take;
                lines.add(buildLine(m, b, take, discountAmountPerPack, req.interState()));
                movements.add(StockMovement.builder().batchId(b.getId()).medicineId(m.getId()).type("SALE").qty(-take)
                        .branchId(branchId).refType("SALE").at(LocalDateTime.now()).by(user).build());
            }
        }
        // Items that are not in the catalogue: billed from the details the cashier typed in.
        // They are never saved to the catalogue and never change stock.
        LocalDate billDay = LocalDate.now(InventoryService.IST);
        for (ManualSaleItemReq it : manualItems) {
            validateManualItem(it, cap, billDay);
            lines.add(buildManualLine(it, req.interState()));
        }

        Patient patient = patients.resolveOrRegister(req.customerName(), customerPhone, req.customerAddress(),
                req.patientType(), req.patientAge());
        String patientName = patient == null ? req.customerName() : patient.getName();
        String patientPhone = patient == null ? customerPhone : patient.getPhone();
        String patientAddress = patient == null || isBlank(patient.getAddress())
                ? req.customerAddress() : patient.getAddress();
        PatientType patientType = patient != null && patient.getPatientType() != null
                ? patient.getPatientType() : req.patientType();
        Integer patientAge = patient != null && patient.getPatientAge() != null
                ? patient.getPatientAge() : req.patientAge();
        validateStatutoryRegisterDetails(needsStatutoryDetails, patientName, req.doctorName());

        BigDecimal taxable = sum(lines, Sale.Line::getTaxable), cgst = sum(lines, Sale.Line::getCgst),
                sgst = sum(lines, Sale.Line::getSgst), igst = sum(lines, Sale.Line::getIgst), gross = sum(lines, Sale.Line::getTotal);
        BigDecimal pointsDiscount = loyalty.discountFor(patient, req.redeemPoints(), gross);
        BigDecimal net = gross.subtract(pointsDiscount);
        BigDecimal grand = roundGrandTotal(net);
        String gstin = req.customerGstin() == null || req.customerGstin().isBlank() ? null : req.customerGstin().trim().toUpperCase();
        if (gstin != null && !gstin.matches("^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$"))
            throw new IllegalArgumentException("Customer GSTIN is not valid. It has 15 characters, for example 33ABCDE1234F1Z5.");
        int redeemedPoints = pointsDiscount.signum() > 0 ? req.redeemPoints() : 0;
        int earnedPoints = loyalty.pointsForNewBill();
        LocalDateTime saleAt = LocalDateTime.now(InventoryService.IST);

        Sale sale = sales.save(Sale.builder().branchId(branchId).invoiceNo(nextInvoiceNo()).invoiceDate(saleAt)
                .patientRegNo(patient == null ? null : patient.getPatientRegNo()).customerName(patientName)
                .customerPhone(patientPhone).customerAddress(patientAddress).customerGstin(gstin)
                .patientType(patientType).patientAge(patientAge).doctorName(req.doctorName())
                .doctorRegNo(req.doctorRegNo()).interState(req.interState()).items(lines).taxable(taxable).cgst(cgst)
                .sgst(sgst).igst(igst).roundOff(grand.subtract(net)).grandTotal(grand)
                .pointsEarned(earnedPoints).pointsRedeemed(redeemedPoints).pointsDiscount(pointsDiscount).paymentMode(req.paymentMode())
                .status("COMPLETED").createdBy(user)
                .dispensedBy(pharmacist || needsPharmacistDispensing
                        ? dispensingPharmacist.getUsername() : null)
                .pharmacistRegNo(pharmacist || needsPharmacistDispensing
                        ? dispensingPharmacist.getPharmacistRegNo() : null)
                .pharmacyName(profile.pharmacyName()).pharmacyAddress(profile.pharmacyAddress())
                .pharmacyDrugLicenceNo(profile.drugLicenceNo()).pharmacyGstin(profile.gstin()).build());

        loyalty.adjust(patient == null ? null : patient.getId(), earnedPoints - redeemedPoints);
        for (StockMovement mv : movements) { mv.setRefId(sale.getId()); mongo.insert(mv); }
        for (Sale.Line l : lines) {
            String reg = "H1".equals(l.getSchedule()) ? "H1" : ("X".equals(l.getSchedule()) || "NDPS".equals(l.getSchedule())) ? "X" : null;
            if (reg != null) mongo.insert(RegisterEntry.builder().branchId(branchId).register(reg)
                    .saleId(sale.getId()).invoiceNo(sale.getInvoiceNo())
                    .medicineId(l.getMedicineId()).medicineName(l.getName()).batchNo(l.getBatchNo()).qty(l.getQty())
                    .patientName(patientName).doctorName(req.doctorName()).doctorRegNo(req.doctorRegNo())
                    .dispensedBy(dispensingPharmacist.getUsername())
                    .pharmacistRegNo(dispensingPharmacist.getPharmacistRegNo()).at(saleAt).build());
        }
        long manualCount = lines.stream().filter(Sale.Line::isManual).count();
        audit.log("SALE", "Sale", sale.getId(), sale.getInvoiceNo() + " Rs." + grand
                + (manualCount > 0 ? " (" + manualCount + " manual item" + (manualCount == 1 ? "" : "s") + ")" : ""));
        boolean smsEnabled = (req.sendSms() == null || req.sendSms()) && smsSettings.isBillSmsEnabled();
        Runnable sendSms = () -> {
            if (!smsEnabled) return;
            try {
                invoiceSms.sendInvoiceTotal(sale);
            } catch (RuntimeException e) {
                log.log(Level.SEVERE, "Could not process invoice SMS for " + sale.getInvoiceNo(), e);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() { sendSms.run(); }
            });
        } else {
            sendSms.run();
        }
        return sale;
    }

    /** MRP is GST-inclusive in India: taxable = amount / (1 + rate). Selling price never exceeds MRP. */
    static Sale.Line buildLine(Medicine m, Batch b, int qty, BigDecimal discountAmountPerPack, boolean interState) {
        BigDecimal unitPrice = b.getMrp().divide(BigDecimal.valueOf(m.getUnitsPerPack()), 6, RoundingMode.HALF_UP);
        BigDecimal gross = unitPrice.multiply(BigDecimal.valueOf(qty));
        BigDecimal discountAmount = discountAmountForUnits(discountAmountPerPack, qty, m.getUnitsPerPack());
        BigDecimal discountPercent = discountAmountPerPack.multiply(HUNDRED)
                .divide(b.getMrp(), 6, RoundingMode.HALF_UP);
        BigDecimal total = discountedLineTotal(gross, discountAmount);
        BigDecimal taxable = total.multiply(HUNDRED).divide(HUNDRED.add(m.getGstPercent()), 2, RoundingMode.HALF_UP);
        BigDecimal tax = total.subtract(taxable);
        BigDecimal cgst = BigDecimal.ZERO.setScale(2), sgst = cgst, igst = cgst;
        if (interState) igst = tax;
        else { cgst = tax.divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP); sgst = tax.subtract(cgst); }
        return Sale.Line.builder().itemSource(Sale.SOURCE_CATALOG)
                .medicineId(m.getId()).batchId(b.getId()).supplierId(b.getSupplierId())
                .name(m.getBrandName()).schedule(m.getSchedule())
                .batchNo(b.getBatchNo()).expiryDate(b.getExpiryDate()).hsn(m.getHsnCode()).gstPercent(m.getGstPercent())
                .mrp(b.getMrp()).unitPrice(unitPrice).qty(qty).discountPercent(discountPercent)
                .discountAmount(discountAmount).taxable(taxable).cgst(cgst)
                .sgst(sgst).igst(igst).total(total).build();
    }

    /** Checks a manually typed item beyond the request annotations: tax slab, discount limit, expiry. */
    static void validateManualItem(ManualSaleItemReq it, int discountCapPercent, LocalDate today) {
        String name = it.name() == null ? "" : it.name().trim();
        if (name.isEmpty()) throw ApiException.bad("Item name is required");
        if (it.qty() < 1) throw ApiException.bad(name + ": quantity must be at least 1");
        if (it.unitPrice() == null || it.unitPrice().signum() <= 0)
            throw ApiException.bad(name + ": price per unit must be more than zero");
        if (it.gstPercent() == null || MANUAL_ITEM_GST_RATES.stream().noneMatch(r -> r.compareTo(it.gstPercent()) == 0))
            throw ApiException.bad(name + ": GST % must be one of 0, 0.25, 3, 5, 12, 18, 28 or 40");
        BigDecimal discount = it.discountPercent() == null ? BigDecimal.ZERO : it.discountPercent();
        if (discount.signum() < 0 || discount.compareTo(HUNDRED) > 0)
            throw ApiException.bad(name + ": discount must be between 0% and 100%");
        if (discount.compareTo(BigDecimal.valueOf(discountCapPercent)) > 0)
            throw ApiException.bad("Discount cannot exceed your limit of " + discountCapPercent + "%.");
        if (it.expiryDate() != null && it.expiryDate().isBefore(today))
            throw ApiException.bad(name + " expired on " + it.expiryDate() + " and cannot be sold");
    }

    /**
     * Prices a manual line. Subtotal = price x qty; discount = subtotal x discount%.
     * If the price excludes GST (default): taxable = subtotal - discount, GST = taxable x rate, total = taxable + GST.
     * If the price includes GST (like an MRP): total = subtotal - discount and GST is taken out of it,
     * exactly like catalogue medicines.
     */
    static Sale.Line buildManualLine(ManualSaleItemReq it, boolean interState) {
        BigDecimal rate = it.gstPercent();
        BigDecimal unitPrice = it.unitPrice().setScale(2, RoundingMode.HALF_UP);
        BigDecimal discountPercent = it.discountPercent() == null ? BigDecimal.ZERO : it.discountPercent();
        boolean inclusive = Boolean.TRUE.equals(it.priceIncludesGst());
        BigDecimal gross = unitPrice.multiply(BigDecimal.valueOf(it.qty())).setScale(2, RoundingMode.HALF_UP);
        BigDecimal discountAmount = gross.multiply(discountPercent).divide(HUNDRED, 2, RoundingMode.HALF_UP);
        BigDecimal afterDiscount = gross.subtract(discountAmount);
        BigDecimal taxable, tax, total;
        if (inclusive) {
            total = afterDiscount;
            taxable = total.multiply(HUNDRED).divide(HUNDRED.add(rate), 2, RoundingMode.HALF_UP);
            tax = total.subtract(taxable);
        } else {
            taxable = afterDiscount;
            tax = taxable.multiply(rate).divide(HUNDRED, 2, RoundingMode.HALF_UP);
            total = taxable.add(tax);
        }
        BigDecimal cgst = BigDecimal.ZERO.setScale(2), sgst = cgst, igst = cgst;
        if (interState) igst = tax;
        else { cgst = tax.divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP); sgst = tax.subtract(cgst); }
        return Sale.Line.builder().itemSource(Sale.SOURCE_MANUAL)
                .medicineId(null).batchId(null).supplierId(null)
                .name(it.name().trim()).itemType(it.itemType()).unit(it.unit().trim())
                .priceIncludesGst(inclusive).remarks(blankToNull(it.remarks()))
                .batchNo(blankToNull(it.batchNo())).expiryDate(it.expiryDate()).hsn(blankToNull(it.hsn()))
                .gstPercent(rate).mrp(unitPrice).unitPrice(unitPrice).qty(it.qty())
                .discountPercent(discountPercent).discountAmount(discountAmount)
                .taxable(taxable).cgst(cgst).sgst(sgst).igst(igst).total(total).build();
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    static BigDecimal discountedLineTotal(BigDecimal gross, BigDecimal discountAmount) {
        return gross.subtract(discountAmount).setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal discountAmountForUnits(BigDecimal discountAmountPerPack, int qty, int unitsPerPack) {
        return discountAmountPerPack.multiply(BigDecimal.valueOf(qty))
                .divide(BigDecimal.valueOf(unitsPerPack), 2, RoundingMode.HALF_UP);
    }

    static BigDecimal roundGrandTotal(BigDecimal gross) {
        return gross.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal sum(List<Sale.Line> l, java.util.function.Function<Sale.Line, BigDecimal> f) {
        return l.stream().map(f).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
    }
    private static boolean isBlank(String s) { return s == null || s.isBlank(); }

    static boolean requiresStatutoryDetails(String schedule) {
        return STATUTORY_REGISTER_SCHEDULES.contains(schedule);
    }

    static void validateStatutoryRegisterDetails(boolean required, String patientName, String doctorName) {
        if (required && (isBlank(patientName) || isBlank(doctorName)))
            throw ApiException.bad("Patient name and doctor name are required for Schedule H1/X/NDPS register entries");
    }

    static void validatePatientDetails(PatientType patientType, Integer patientAge) {
        if (patientAge == null) return;
        if (patientAge < 0 || patientAge > 120)
            throw ApiException.bad("Patient age must be between 0 and 120 years");
        if (patientType == PatientType.PEDIATRIC && patientAge >= 18)
            throw ApiException.bad("Pediatric patient age must be under 18 years");
        if (patientType == PatientType.ADULT && patientAge < 18)
            throw ApiException.bad("Adult patient age must be 18 years or older");
    }

    private String nextInvoiceNo() {
        LocalDate d = LocalDate.now(InventoryService.IST);
        int y = d.getMonthValue() >= 4 ? d.getYear() : d.getYear() - 1;
        String fy = y + "-" + String.format("%02d", (y + 1) % 100);
        Counter c = mongo.findAndModify(query(where("id").is("invoice-" + fy)), new Update().inc("seq", 1),
                FindAndModifyOptions.options().upsert(true).returnNew(true), Counter.class);
        return String.format("INV/%s/%06d", fy, c.getSeq());
    }

    public List<Sale> recent(int limit) {
        return recent(limit, null);
    }

    public List<Sale> recent(int limit, String mobileNo) {
        return recent(limit, mobileNo, null, null);
    }

    public List<Sale> recent(int limit, String mobileNo, LocalDate from, LocalDate to) {
        PharmacyProfileResponse profile = pharmacyProfile.get();
        var invoices = query(where("branchId").is(BranchContext.requireBranchId()));
        if (from != null || to != null) {
            var dateRange = where("invoiceDate");
            if (from != null) dateRange = dateRange.gte(from.atStartOfDay());
            if (to != null) dateRange = dateRange.lt(to.plusDays(1).atStartOfDay());
            invoices.addCriteria(dateRange);
        }
        if (mobileNo != null && !mobileNo.isBlank())
            invoices.addCriteria(where("customerPhone").regex(Pattern.compile(Pattern.quote(mobileNo.trim()))));
        return mongo.find(invoices.with(Sort.by(Sort.Direction.DESC, "invoiceDate")).limit(limit), Sale.class).stream()
                .map(sale -> applyPharmacyProfileFallback(sale, profile)).toList();
    }

    public Sale get(String id) {
        return applyPharmacyProfileFallback(findStoredSale(id), pharmacyProfile.get());
    }

    static Sale applyPharmacyProfileFallback(Sale sale, PharmacyProfileResponse profile) {
        if (profile == null) return sale;
        if (isBlank(sale.getPharmacyName())) sale.setPharmacyName(profile.pharmacyName());
        if (isBlank(sale.getPharmacyAddress())) sale.setPharmacyAddress(profile.pharmacyAddress());
        if (isBlank(sale.getPharmacyDrugLicenceNo())) sale.setPharmacyDrugLicenceNo(profile.drugLicenceNo());
        if (isBlank(sale.getPharmacyGstin())) sale.setPharmacyGstin(profile.gstin());
        return sale;
    }

    private Sale findStoredSale(String id) {
        String branchId = BranchContext.requireBranchId();
        return sales.findById(id).filter(sale -> branchId.equals(sale.getBranchId()))
                .orElseThrow(() -> ApiException.notFound("Invoice not found"));
    }

    /** Cancel = status change + stock restored. Invoices and register lines are never deleted. */
    @Transactional
    public Sale cancel(String id, String reason) {
        Sale s = findStoredSale(id);
        if (s.getInvoiceDate() != null) assertPeriodOpen(s.getInvoiceDate().toLocalDate());
        if (!"COMPLETED".equals(s.getStatus())) throw ApiException.conflict("Invoice is already cancelled");
        String user = AuditService.currentUser();
        for (Sale.Line l : s.getItems()) {
            if (l.isManual() || l.getBatchId() == null) continue;   // manual items never took stock
            mongo.updateFirst(query(where("id").is(l.getBatchId())
                    .and("branchId").is(BranchContext.requireBranchId())),
                    new Update().inc("qtyAvailable", l.getQty()), Batch.class);
            mongo.insert(StockMovement.builder().branchId(BranchContext.requireBranchId())
                    .batchId(l.getBatchId()).medicineId(l.getMedicineId()).type("SALE_CANCEL")
                    .qty(l.getQty()).refType("SALE").refId(s.getId()).reason(reason).at(LocalDateTime.now()).by(user).build());
        }
        int pointsDelta = (s.getPointsRedeemed() == null ? 0 : s.getPointsRedeemed()) - (s.getPointsEarned() == null ? 0 : s.getPointsEarned());
        if (pointsDelta != 0 && s.getPatientRegNo() != null) {
            patientRepo.findByBranchIdAndPatientRegNo(BranchContext.requireBranchId(), s.getPatientRegNo())
                    .ifPresent(pt -> loyalty.adjust(pt.getId(), pointsDelta));
        }
        s.setStatus("CANCELLED"); s.setCancelReason(reason); s.setCancelledBy(user);
        sales.save(s);
        audit.log("SALE_CANCEL", "Sale", s.getId(), s.getInvoiceNo() + ": " + reason);
        return s;
    }

    public List<RegisterEntry> register(String reg, LocalDate from, LocalDate to, RegisterRepository repo) {
        return repo.findByBranchIdAndRegisterAndAtBetweenOrderByAtAsc(BranchContext.requireBranchId(),
                reg.toUpperCase(), from.atStartOfDay(), to.plusDays(1).atStartOfDay());
    }
}
