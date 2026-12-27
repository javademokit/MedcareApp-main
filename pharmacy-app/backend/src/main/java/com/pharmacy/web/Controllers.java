package com.pharmacy.web;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pharmacy.common.ApiException;
import com.pharmacy.model.*;
import com.pharmacy.repo.Repos.*;
import com.pharmacy.service.*;
import com.pharmacy.web.Dto.*;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.time.Year;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

public final class Controllers {
    private Controllers() {}

    @RestController @RequestMapping("/api/v1/auth") @RequiredArgsConstructor
    public static class AuthController {
        private final AuthService auth;
        @PostMapping("/login") public LoginResponse login(@Valid @RequestBody LoginRequest r) { return auth.login(r); }
    }

    @RestController @RequestMapping("/api/v1/users") @RequiredArgsConstructor
    public static class UserController {
        private final UserService svc;
        @GetMapping @PreAuthorize("hasRole('ADMIN')")
        public List<UserResponse> list() { return svc.list(); }
        @PostMapping @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasRole('ADMIN')")
        public UserResponse create(@Valid @RequestBody UserCreateRequest request) { return svc.create(request); }
        @PatchMapping("/{id}/active") @PreAuthorize("hasRole('ADMIN')")
        public UserResponse setActive(@PathVariable String id, @Valid @RequestBody UserActiveRequest request,
                                      Authentication auth) {
            return svc.setActive(id, request.active(), auth.getName());
        }
        @PatchMapping("/{id}/role") @PreAuthorize("hasRole('ADMIN')")
        public UserResponse setRole(@PathVariable String id, @Valid @RequestBody UserRoleRequest request,
                                    Authentication auth) {
            return svc.setRole(id, request, auth.getName());
        }
    }

    @RestController @RequestMapping("/api/v1/branches") @RequiredArgsConstructor
    public static class BranchController {
        private final BranchService svc;
        @GetMapping @PreAuthorize("hasRole('ADMIN')")
        public List<BranchResponse> list() { return svc.list(); }
        @GetMapping("/current")
        public BranchResponse current() { return svc.getCurrent(); }
        @PostMapping @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasRole('ADMIN')")
        public BranchResponse create(@Valid @RequestBody BranchRequest request, Authentication auth) {
            return svc.create(request, auth.getName());
        }
        @PutMapping("/{id}") @PreAuthorize("hasRole('ADMIN')")
        public BranchResponse update(@PathVariable String id, @Valid @RequestBody BranchRequest request,
                                     Authentication auth) {
            return svc.update(id, request, auth.getName());
        }
    }

    @RestController @RequestMapping("/api/v1/medicines") @RequiredArgsConstructor
    public static class MedicineController {
        private final MedicineService svc;
        @GetMapping public List<Medicine> list(@RequestParam(required = false) String q,
                                               @RequestParam(required = false) PatientGroup patientGroup,
                                               @RequestParam(defaultValue = "200") int limit,
                                               Authentication auth) {
            return svc.search(q, Math.min(limit, 500), patientGroup).stream()
                    .map(medicine -> medicineForRole(medicine, auth)).toList();
        }
        @GetMapping("/{id}") public Medicine get(@PathVariable String id, Authentication auth) {
            return medicineForRole(svc.get(id), auth);
        }
        @GetMapping("/import-template") @PreAuthorize("hasRole('ADMIN')")
        public ResponseEntity<byte[]> importTemplate() {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=medicine-import-template.xlsx")
                    .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                    .body(svc.medicineImportTemplate());
        }
        @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
        @PreAuthorize("hasRole('ADMIN')")
        public MedicineImportResponse importExcel(@RequestParam("file") MultipartFile file) {
            return svc.importExcel(file);
        }
        @PostMapping @ResponseStatus(HttpStatus.CREATED)
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST')")
        public Medicine create(@Valid @RequestBody MedicineRequest r) { return svc.create(r); }
        @PutMapping("/{id}") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST')")
        public Medicine update(@PathVariable String id, @Valid @RequestBody MedicineRequest r) { return svc.update(id, r); }
        @DeleteMapping("/{id}") @PreAuthorize("hasAnyRole('ADMIN','MANAGER')")
        public void deactivate(@PathVariable String id) { svc.deactivate(id); }

        private static Medicine medicineForRole(Medicine medicine, Authentication auth) {
            boolean canReviewRules = auth.getAuthorities().stream().anyMatch(authority ->
                    authority.getAuthority().equals("ROLE_ADMIN")
                            || authority.getAuthority().equals("ROLE_MANAGER")
                            || authority.getAuthority().equals("ROLE_PHARMACIST"));
            if (!canReviewRules) medicine.setDosingRules(null);
            return medicine;
        }
    }

    @RestController @RequestMapping("/api/v1/inventory") @RequiredArgsConstructor
    public static class InventoryController {
        private final InventoryService svc;
        @GetMapping("/batches") public List<BatchView> batches(@RequestParam(required = false) String medicineId) { return svc.batches(medicineId, null); }
        @GetMapping("/expiring") public List<BatchView> expiring(@RequestParam(defaultValue = "90") int days) { return svc.batches(null, days); }
        @GetMapping("/low-stock") public List<LowStockRow> low() { return svc.lowStock(); }
        @PostMapping("/adjustments") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST','STOREKEEPER')")
        public void adjust(@Valid @RequestBody AdjustRequest r) { svc.adjust(r); }
        @PatchMapping("/batches/{id}/expiry") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST','CASHIER','STOREKEEPER')")
        public void expiry(@PathVariable String id, @Valid @RequestBody BatchExpiryRequest r) { svc.addMissingExpiry(id, r.expiryDate()); }
        @PatchMapping("/batches/{id}/status") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST')")
        public void status(@PathVariable String id, @Valid @RequestBody StatusRequest r) { svc.setStatus(id, r.status()); }
    }

    @RestController @RequestMapping("/api/v1/suppliers") @RequiredArgsConstructor
    public static class SupplierController {
        private final SupplierService svc;
        @GetMapping public List<Supplier> list(@RequestParam(required = false) String search,
                                               @RequestParam(required = false) Boolean active) {
            return svc.list().stream()
                    .filter(supplier -> active == null || Boolean.TRUE.equals(supplier.getActive()) == active)
                    .filter(supplier -> search == null || search.isBlank()
                            || supplier.getName().toLowerCase(java.util.Locale.ROOT).contains(search.trim().toLowerCase(java.util.Locale.ROOT))
                            || (supplier.getGstin() != null && supplier.getGstin().toLowerCase(java.util.Locale.ROOT)
                            .contains(search.trim().toLowerCase(java.util.Locale.ROOT))))
                    .toList();
        }
        @GetMapping("/validation-report") @PreAuthorize("hasRole('ADMIN')")
        public List<Supplier> validationReport() { return svc.validationReport(); }
        @PostMapping @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public Supplier create(@Valid @RequestBody SupplierRequest r, Authentication auth) {
            return svc.create(r, isAdmin(auth));
        }
        @PutMapping("/{id}") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public Supplier update(@PathVariable String id, @Valid @RequestBody SupplierRequest r, Authentication auth) {
            return svc.update(id, r, isAdmin(auth));
        }
        @PatchMapping("/{id}/deactivate") @PreAuthorize("hasAnyRole('ADMIN','MANAGER')")
        public Supplier deactivate(@PathVariable String id) { return svc.deactivate(id); }
        @PatchMapping("/{id}/activate") @PreAuthorize("hasAnyRole('ADMIN','MANAGER')")
        public Supplier activate(@PathVariable String id) { return svc.activate(id); }

        private static boolean isAdmin(Authentication auth) {
            return auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        }
    }

    @RestController @RequestMapping("/api/v1/purchases") @RequiredArgsConstructor
    public static class PurchaseController {
        private final PurchaseService svc; private final PurchaseImportService imports;
        private final SupplierPdfImportService pdfImports;
        private final PurchaseCorrectionService corrections;
        private final SupplierPdfImportDraftService pdfDrafts;
        private final SupplierInvoiceDocumentService invoiceDocuments;
        private final ObjectMapper objectMapper;
        @PostMapping("/{id}/receive-stock")
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public Grn receiveInvoiceStock(@PathVariable String id) {
            return pdfImports.receiveStock(id);
        }
        @PostMapping("/grn") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public Grn grn(@Valid @RequestBody GrnRequest r) { return svc.createGrn(r); }
        @GetMapping("/import-template")
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public ResponseEntity<byte[]> stockImportTemplate() {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=stock-import-template.xlsx")
                    .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                    .body(imports.stockImportTemplate());
        }
        @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
        @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public Grn importStock(@RequestParam String supplierId,
                              @RequestParam(required = false) String supplierInvoiceNo,
                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate invoiceDate,
                              @RequestParam("file") MultipartFile file,
                              @RequestParam(defaultValue = "BASE_UNIT") String quantityUnit,
                              @RequestParam(required = false) String medicineResolutions,
                              Authentication authentication) {
            List<StockImportMedicineResolution> resolutions = readMedicineResolutions(medicineResolutions);
            boolean mayCreateMedicines = hasAnyRole(authentication, "ADMIN", "MANAGER");
            boolean creatingMedicine = resolutions.stream().anyMatch(item -> item.createMedicine() != null);
            if (creatingMedicine && !mayCreateMedicines)
                throw new AccessDeniedException("Only an administrator or manager can create medicines during stock import.");
            return imports.importStock(supplierId, supplierInvoiceNo, invoiceDate, file,
                    quantityUnit, resolutions, mayCreateMedicines);
        }
        @PostMapping(value = "/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public StockImportPreview previewStock(@RequestParam String supplierId,
                                               @RequestParam(required = false) String supplierInvoiceNo,
                                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate invoiceDate,
                                               @RequestParam("file") MultipartFile file) {
            return imports.previewStock(supplierId, supplierInvoiceNo, invoiceDate, file);
        }
        @PostMapping(value = "/import/pdf/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public SupplierPdfPreview previewSupplierPdf(@RequestParam String supplierId,
                                                     @RequestParam("file") MultipartFile file) {
            return pdfImports.preview(supplierId, file);
        }
        @GetMapping("/import/pdf/drafts")
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public List<SupplierPdfDraftSummary> listSupplierPdfDrafts(Authentication authentication) {
            return pdfDrafts.list(authentication.getName());
        }
        @PostMapping(value = "/import/pdf/drafts", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
        @ResponseStatus(HttpStatus.CREATED)
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public SupplierPdfDraftResponse saveSupplierPdfDraft(
                @RequestParam String supplierId,
                @RequestPart("invoice") @Valid SupplierPdfInvoice invoice,
                @RequestPart("file") MultipartFile file,
                Authentication authentication) {
            return pdfDrafts.save(supplierId, invoice, file, authentication.getName());
        }
        @GetMapping("/import/pdf/drafts/{id}")
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public SupplierPdfDraftResponse getSupplierPdfDraft(@PathVariable String id, Authentication authentication) {
            return pdfDrafts.get(id, authentication.getName());
        }
        @PutMapping("/import/pdf/drafts/{id}")
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public SupplierPdfDraftResponse updateSupplierPdfDraft(@PathVariable String id,
                                                               @Valid @RequestBody SupplierPdfInvoice invoice,
                                                               Authentication authentication) {
            return pdfDrafts.update(id, invoice, authentication.getName());
        }
        @GetMapping("/import/pdf/drafts/{id}/file")
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public ResponseEntity<byte[]> supplierPdfDraftFile(@PathVariable String id, Authentication authentication) {
            SupplierPdfDraftFile file = pdfDrafts.file(id, authentication.getName());
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            ContentDisposition.attachment().filename(file.fileName()).build().toString())
                    .header("X-Content-Type-Options", "nosniff")
                    .contentType(MediaType.APPLICATION_PDF)
                    .contentLength(file.content().length)
                    .body(file.content());
        }
        @DeleteMapping("/import/pdf/drafts/{id}")
        @ResponseStatus(HttpStatus.NO_CONTENT)
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public void deleteSupplierPdfDraft(@PathVariable String id, Authentication authentication) {
            pdfDrafts.delete(id, authentication.getName());
        }
        @PostMapping("/import/pdf/drafts/{id}/import")
        @ResponseStatus(HttpStatus.CREATED)
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public Grn importSupplierPdfDraft(@PathVariable String id, @RequestParam(defaultValue = "false") boolean addStock,
                                          Authentication authentication) {
            return pdfDrafts.importDraft(id, authentication.getName(), addStock);
        }
        @PostMapping(value = "/import/pdf", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
        @ResponseStatus(HttpStatus.CREATED)
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public Grn importSupplierPdf(@RequestParam String supplierId,
                                     @RequestPart("invoice") @Valid SupplierPdfInvoice invoice,
                                     @RequestPart("file") MultipartFile file,
                                     @RequestParam(defaultValue = "false") boolean addStock) {
            return pdfImports.importReviewed(new SupplierPdfImportRequest(supplierId, invoice), file, addStock);
        }
        @PostMapping("/manual")
        @ResponseStatus(HttpStatus.CREATED)
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public Grn manualInvoice(@Valid @RequestBody SupplierPdfImportRequest request) { return pdfImports.saveManual(request); }
        @GetMapping @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER','AUDITOR')")
        public PurchasePage list(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                 @RequestParam(required = false) String supplierId,
                                 @RequestParam(required = false) String status,
                                 @RequestParam(required = false) String source,
                                 @RequestParam(required = false) String q,
                                 @RequestParam(defaultValue = "0") int page,
                                 @RequestParam(defaultValue = "25") int pageSize,
                                 @RequestParam(defaultValue = "invoiceDate") String sort,
                                 @RequestParam(defaultValue = "desc") String direction,
                                 @RequestParam(defaultValue = "false") boolean byUploadedDate) {
            return svc.page(new PurchaseFilters(from, to, supplierId, status, source, q, page, pageSize, sort, direction), byUploadedDate);
        }
        @GetMapping("/{id}") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER','AUDITOR')")
        public PurchaseDetail get(@PathVariable String id) {
            return new PurchaseDetail(svc.get(id), svc.payments(id));
        }
        @GetMapping("/{id}/invoice-pdf")
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER','AUDITOR')")
        public ResponseEntity<byte[]> invoicePdf(@PathVariable String id) {
            var pdf = invoiceDocuments.forPurchase(svc.get(id));
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            ContentDisposition.attachment().filename(pdf.fileName()).build().toString())
                    .header("X-Content-Type-Options", "nosniff")
                    .contentType(MediaType.APPLICATION_PDF)
                    .contentLength(pdf.content().length)
                    .body(pdf.content());
        }
        @PostMapping("/{id}/payments") @ResponseStatus(HttpStatus.CREATED)
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public SupplierPayment payment(@PathVariable String id, @Valid @RequestBody SupplierPaymentRequest request) {
            return svc.recordPayment(id, request);
        }
        @DeleteMapping("/{id}/payments/{paymentId}") @PreAuthorize("hasRole('ADMIN')")
        public void deletePayment(@PathVariable String id, @PathVariable String paymentId) {
            svc.deletePayment(id, paymentId);
        }
        @PutMapping("/{id}") @PreAuthorize("hasAnyRole('ADMIN','MANAGER')")
        public Grn correctPurchase(@PathVariable String id, @Valid @RequestBody PurchaseCorrection request) {
            return corrections.correct(id, request);
        }
        @PostMapping("/{id}/void") @PreAuthorize("hasRole('ADMIN')")
        public Grn voidPurchase(@PathVariable String id, @Valid @RequestBody PurchaseVoidRequest request) {
            return svc.voidPurchase(id, request.reason());
        }

        private List<StockImportMedicineResolution> readMedicineResolutions(String json) {
            if (json == null || json.isBlank()) return List.of();
            try {
                return objectMapper.readValue(json, new TypeReference<>() {});
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                throw ApiException.bad("Medicine resolution data is invalid.");
            }
        }

        private static boolean hasAnyRole(Authentication authentication, String... roles) {
            Set<String> allowed = Set.of(roles).stream().map(role -> "ROLE_" + role).collect(java.util.stream.Collectors.toSet());
            return authentication.getAuthorities().stream().anyMatch(authority -> allowed.contains(authority.getAuthority()));
        }
    }

    @RestController @RequestMapping("/api/v1/supplier-orders") @RequiredArgsConstructor
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER','AUDITOR')")
    public static class SupplierOrderController {
        private final SupplierOrderService svc;

        @GetMapping
        public SupplierOrderReport list(
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                @RequestParam(required = false) String supplierId,
                @RequestParam(required = false) String q,
                @RequestParam(defaultValue = "0") int page,
                @RequestParam(defaultValue = "25") int pageSize) {
            return svc.list(from, to, supplierId, q, page, pageSize);
        }
    }

    @RestController @RequestMapping("/api/v1/reports/purchases") @RequiredArgsConstructor
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER','AUDITOR')")
    public static class PurchaseReportsController {
        private final PurchaseService svc;
        @GetMapping("/daily")
        public List<PurchaseDailyReport> daily(
                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                @RequestParam(required = false) String supplierId) {
            return svc.dailyReport(from, to, supplierId);
        }
        @GetMapping("/monthly")
        public List<PurchaseMonthlyReport> monthly(
                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                @RequestParam(required = false) String supplierId) {
            return svc.monthlyReport(from, to, supplierId);
        }
        @GetMapping("/vendor-wise")
        public List<PurchaseVendorReport> vendorWise(
                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                @RequestParam(required = false) String supplierId) {
            return svc.vendorReport(from, to, supplierId);
        }
        @GetMapping("/summary")
        public PurchaseReportTotals summary(@RequestParam(required = false) String supplierId) {
            return svc.reportTotals(supplierId);
        }
        @GetMapping("/vendors")
        public List<PurchaseVendorReport> allTimeVendors() { return svc.vendorReport(null, null); }
        @GetMapping("/vendors/imported")
        public List<PurchaseVendorReport> importedVendors() { return svc.importedVendorReport(); }
        @GetMapping("/supplier-revenue")
        public List<SupplierRevenueReport> supplierRevenue(@RequestParam int year,
                                                           @RequestParam(required = false) Integer month,
                                                           @RequestParam(required = false) String supplierId) {
            if (year < 2000 || year > Year.now(InventoryService.IST).getValue() + 1)
                throw com.pharmacy.common.ApiException.bad("Report year is outside the supported range.");
            LocalDate from;
            LocalDate to;
            if (month == null) {
                from = LocalDate.of(year, 1, 1);
                to = LocalDate.of(year, 12, 31);
            } else {
                if (month < 1 || month > 12)
                    throw com.pharmacy.common.ApiException.bad("Report month must be between 1 and 12.");
                YearMonth period = YearMonth.of(year, month);
                from = period.atDay(1);
                to = period.atEndOfMonth();
            }
            return svc.supplierRevenue(from, to, supplierId);
        }
    }

    @RestController @RequestMapping("/api/v1/sales") @RequiredArgsConstructor
    public static class SalesController {
        private final SalesService svc;
        private final SalesAuditService auditService;
        private final SaleDraftService draftService;
        @GetMapping("/lookup") public List<LookupRow> lookup(@RequestParam(defaultValue = "") String q,
                                                             @RequestParam(required = false) PatientGroup patientGroup) {
            return svc.lookup(q, patientGroup);
        }
        @GetMapping("/lookup/{medicineId}") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST','CASHIER')")
        public LookupRow lookupMedicine(@PathVariable String medicineId) { return svc.lookupById(medicineId); }
        @PostMapping @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST','CASHIER')")
        public Sale create(@Valid @RequestBody SaleRequest r, Authentication a) { return svc.create(r, a); }
        @GetMapping public List<Sale> recent(@RequestParam(defaultValue = "50") int limit,
                                             @RequestParam(required = false) String mobileNo,
                                             @RequestParam(required = false) String from,
                                             @RequestParam(required = false) String to) {
            return svc.recent(Math.min(limit, 200), mobileNo,
                    from == null || from.isBlank() ? null : java.time.LocalDate.parse(from),
                    to == null || to.isBlank() ? null : java.time.LocalDate.parse(to));
        }
        @GetMapping("/drafts") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST','CASHIER')")
        public List<SaleDraftSummary> drafts(Authentication a) { return draftService.list(a.getName()); }
        @PostMapping("/drafts") @ResponseStatus(HttpStatus.CREATED)
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST','CASHIER')")
        public SaleDraftResponse createDraft(@Valid @RequestBody SaleDraftRequest request, Authentication a) {
            return draftService.create(request, a.getName());
        }
        @GetMapping("/drafts/{id}") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST','CASHIER')")
        public SaleDraftResponse getDraft(@PathVariable String id, Authentication a) {
            return draftService.get(id, a.getName());
        }
        @PutMapping("/drafts/{id}") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST','CASHIER')")
        public SaleDraftResponse updateDraft(@PathVariable String id, @Valid @RequestBody SaleDraftRequest request,
                                             Authentication a) {
            return draftService.update(id, request, a.getName());
        }
        @DeleteMapping("/drafts/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST','CASHIER')")
        public void deleteDraft(@PathVariable String id, Authentication a) { draftService.delete(id, a.getName()); }
        @GetMapping("/audit") @PreAuthorize("hasRole('ADMIN')")
        public SalesAuditReport audit(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
            return auditService.forDay(date);
        }
        @GetMapping("/{id}") public Sale get(@PathVariable String id) { return svc.get(id); }
        @PostMapping("/{id}/cancel") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST')")
        public Sale cancel(@PathVariable String id, @Valid @RequestBody CancelRequest r) { return svc.cancel(id, r.reason()); }
    }

    @RestController @RequestMapping("/api/v1/settings/discount-limit") @RequiredArgsConstructor
    public static class DiscountSettingsController {
        private final DiscountSettingsService svc;

        @GetMapping
        public DiscountSettingsResponse get() { return svc.get(); }

        @PutMapping @PreAuthorize("hasRole('ADMIN')")
        public DiscountSettingsResponse update(@Valid @RequestBody DiscountSettingsUpdateRequest request,
                                               Authentication auth) {
            return svc.update(request.pharmacistDiscountPercent(), auth.getName());
        }
    }

    @RestController @RequestMapping("/api/v1/settings/sms") @RequiredArgsConstructor
    public static class SmsSettingsController {
        private final SmsSettingsService svc;

        public record SmsUpdate(boolean billSmsEnabled) {}

        @GetMapping
        public SmsSettingsService.SmsSettings get() { return svc.get(); }

        public record SmsTest(String phone) {}
        private final TwilioSmsSender twilio;

        @PostMapping("/test") @PreAuthorize("hasRole('ADMIN')")
        public Map<String, String> test(@RequestBody SmsTest request) {
            String problem = twilio.test(request.phone());
            if (problem != null) throw ApiException.bad(problem);
            return Map.of("status", "sent");
        }

        @PutMapping @PreAuthorize("hasRole('ADMIN')")
        public SmsSettingsService.SmsSettings update(@RequestBody SmsUpdate request, Authentication auth) {
            return svc.update(request.billSmsEnabled(), auth.getName());
        }
    }

    @RestController @RequestMapping("/api/v1/settings/email") @RequiredArgsConstructor
    @PreAuthorize("hasRole('ADMIN')")
    public static class EmailSettingsController {
        private final EmailSettingsService svc;
        public record TestRequest(String to) {}

        @GetMapping
        public EmailSettingsService.EmailSettings get() { return svc.get(); }

        @PutMapping
        public EmailSettingsService.EmailSettings update(@RequestBody EmailSettingsService.EmailUpdate request, Authentication auth) {
            return svc.update(request, auth.getName());
        }

        @PostMapping("/test")
        public Map<String, String> test(@RequestBody TestRequest request) {
            svc.sendTest(request.to());
            return Map.of("status", "sent");
        }
    }

    @RestController @RequestMapping("/api/v1/settings/ai") @RequiredArgsConstructor
    @PreAuthorize("hasRole('ADMIN')")
    public static class AiSettingsController {
        private final AiSettingsService svc;

        @GetMapping
        public AiSettingsService.AiSettings get() { return svc.get(); }

        @PutMapping
        public AiSettingsService.AiSettings update(@RequestBody AiSettingsService.AiUpdate request, Authentication auth) {
            return svc.update(request, auth.getName());
        }
    }

    @RestController @RequestMapping("/api/v1/ai/invoice-scan") @RequiredArgsConstructor
    public static class InvoiceScanController {
        private final InvoiceImageReader reader;

        @PostMapping(consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public com.fasterxml.jackson.databind.JsonNode scan(@RequestParam("files") List<org.springframework.web.multipart.MultipartFile> files) {
            return reader.read(files);
        }
    }

    @RestController @RequestMapping("/api/v1/settings/loyalty") @RequiredArgsConstructor
    public static class LoyaltySettingsController {
        private final LoyaltyService svc;

        @GetMapping
        public LoyaltyService.Policy get() { return svc.policy(); }

        @PutMapping @PreAuthorize("hasRole('ADMIN')")
        public LoyaltyService.Policy update(@RequestBody LoyaltyService.UpdateRequest request, Authentication auth) {
            return svc.update(request, auth.getName());
        }
    }

    @RestController @RequestMapping("/api/v1/loyalty") @RequiredArgsConstructor
    public static class LoyaltyPointsController {
        private final LoyaltyService svc;

        @GetMapping("/points")
        public LoyaltyService.PointsInfo points(@RequestParam String phone) { return svc.lookup(phone); }
    }

    @RestController @RequestMapping("/api/v1/reports/tax") @RequiredArgsConstructor
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','AUDITOR')")
    public static class TaxReportController {
        private final TaxReportService svc;
        private final TaxPackExportService pack;

        @GetMapping("/gst-summary")
        public TaxReportService.Gst3b gst(@RequestParam String month) {
            java.time.YearMonth ym = java.time.YearMonth.parse(month);
            return svc.gst3b(ym.atDay(1), ym.atEndOfMonth());
        }

        @GetMapping("/checks")
        public java.util.List<TaxReportService.Check> checks(@RequestParam String month) {
            java.time.YearMonth ym = java.time.YearMonth.parse(month);
            return svc.checks(ym.atDay(1), ym.atEndOfMonth());
        }

        @GetMapping("/itr")
        public TaxReportService.ItrPack itr(@RequestParam int fy) { return svc.itr(fy); }

        @GetMapping(value = "/gstr1.json", produces = "application/json")
        public org.springframework.http.ResponseEntity<java.util.Map<String, Object>> gstr1(@RequestParam String month) {
            return org.springframework.http.ResponseEntity.ok()
                    .header("Content-Disposition", "attachment; filename=\"GSTR1-" + month + ".json\"")
                    .body(svc.gstr1(java.time.YearMonth.parse(month)));
        }

        @GetMapping(value = "/gstr3b.json", produces = "application/json")
        public org.springframework.http.ResponseEntity<java.util.Map<String, Object>> gstr3b(@RequestParam String month) {
            return org.springframework.http.ResponseEntity.ok()
                    .header("Content-Disposition", "attachment; filename=\"GSTR3B-" + month + ".json\"")
                    .body(svc.gstr3bJson(java.time.YearMonth.parse(month)));
        }

        @GetMapping("/pack.xlsx")
        public org.springframework.http.ResponseEntity<byte[]> xlsx(@RequestParam int fy,
                @RequestParam(required = false) java.math.BigDecimal openingStock,
                @RequestParam(required = false) java.math.BigDecimal expenses) throws java.io.IOException {
            return org.springframework.http.ResponseEntity.ok()
                    .header("Content-Disposition", "attachment; filename=\"Tax-audit-pack-FY" + fy + "-" + (fy + 1) + ".xlsx\"")
                    .contentType(org.springframework.http.MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                    .body(pack.build(fy, openingStock, expenses));
        }
    }

    @RestController @RequestMapping("/api/v1/settings/pharmacy-profile") @RequiredArgsConstructor
    public static class PharmacyProfileController {
        private final PharmacyProfileService svc;

        @GetMapping @PreAuthorize("hasRole('ADMIN')")
        public PharmacyProfileResponse get() { return svc.get(); }

        @PutMapping @PreAuthorize("hasRole('ADMIN')")
        public PharmacyProfileResponse update(@Valid @RequestBody PharmacyProfileUpdateRequest request,
                                              Authentication auth) {
            return svc.update(request, auth.getName());
        }
    }

    @RestController @RequestMapping("/api/v1/patients") @RequiredArgsConstructor
    public static class PatientController {
        private final PatientService svc;
        @GetMapping("/lookup")
        public PatientLookupResponse lookup(@RequestParam String phone) { return svc.lookupByPhone(phone); }
    }

    @RestController @RequestMapping("/api/v1/registers") @RequiredArgsConstructor
    public static class RegisterController {
        private final SalesService svc; private final RegisterRepository repo;
        @GetMapping("/{type}") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST','AUDITOR')")
        public List<RegisterEntry> list(@PathVariable String type,
                                        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
            return svc.register(type, from, to, repo);
        }
    }

    @RestController @RequestMapping("/api/v1/dashboard/sms") @RequiredArgsConstructor
    public static class SmsStatsController {
        private final com.pharmacy.service.SmsLogService smsLog;
        @GetMapping public List<com.pharmacy.service.SmsLogService.DayCount> days(@RequestParam(defaultValue = "7") int days) {
            return smsLog.lastDays(days);
        }
    }

    @RestController @RequestMapping("/api/v1/supplier-dashboard") @RequiredArgsConstructor
    public static class SupplierDashboardController {
        private final com.pharmacy.service.SupplierDashboardService svc;
        @GetMapping("/{supplierId}") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER','AUDITOR')")
        public com.pharmacy.service.SupplierDashboardService.Detail one(@PathVariable String supplierId,
                @RequestParam(required = false) String from, @RequestParam(required = false) String to) {
            return svc.detail(supplierId, from == null || from.isBlank() ? null : java.time.LocalDate.parse(from),
                    to == null || to.isBlank() ? null : java.time.LocalDate.parse(to));
        }
        @GetMapping @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER','AUDITOR')")
        public com.pharmacy.service.SupplierDashboardService.Response get(
                @RequestParam(required = false) String from, @RequestParam(required = false) String to) {
            return svc.summary(from == null || from.isBlank() ? null : java.time.LocalDate.parse(from),
                    to == null || to.isBlank() ? null : java.time.LocalDate.parse(to));
        }
    }

    @RestController @RequestMapping("/api/v1/dashboard") @RequiredArgsConstructor
    public static class DashboardController {
        private final DashboardService svc;
        @GetMapping public DashboardResponse get(Authentication auth,
                                                 @RequestParam(required = false) String from,
                                                 @RequestParam(required = false) String to) {
            DashboardResponse summary = svc.summary(
                    from == null || from.isBlank() ? null : java.time.LocalDate.parse(from),
                    to == null || to.isBlank() ? null : java.time.LocalDate.parse(to));
            boolean canViewPurchases = auth.getAuthorities().stream().anyMatch(authority -> Set.of(
                    "ROLE_ADMIN", "ROLE_MANAGER", "ROLE_STOREKEEPER", "ROLE_AUDITOR")
                    .contains(authority.getAuthority()));
            if (canViewPurchases) return summary;
            return new DashboardResponse(summary.todaySales(), summary.todayBills(), summary.expiringSoon(),
                    summary.expired(), summary.lowStock(), summary.salesTrend(), summary.paymentBreakdown(), null, null, null, null, null, null);
        }
    }

    @RestController @RequestMapping("/api/v1/audit") @RequiredArgsConstructor
    public static class AuditController {
        private final AuditRepository repo;
        @GetMapping @PreAuthorize("hasAnyRole('ADMIN','MANAGER','AUDITOR')")
        public List<AuditLog> list(@RequestParam(defaultValue = "100") int limit) {
            return repo.findAllByOrderByAtDesc(PageRequest.of(0, Math.min(limit, 500)));
        }
    }

    @RestController @RequestMapping("/api/v1/stock-requests") @RequiredArgsConstructor
    public static class StockRequestController {
        private final StockRequestService svc;
        @PostMapping @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST','CASHIER','STOREKEEPER')")
        public StockRequest create(@Valid @RequestBody StockRequestCreate body, Authentication auth) {
            return svc.create(body, auth.getName());
        }
        @GetMapping("/mine")
        public List<StockRequest> mine(Authentication auth) { return svc.mine(auth.getName()); }
        @GetMapping("/admin") @PreAuthorize("hasAnyRole('ADMIN','MANAGER')")
        public List<StockRequest> all() { return svc.all(); }
        @PatchMapping("/{id}") @PreAuthorize("hasAnyRole('ADMIN','MANAGER')")
        public StockRequest update(@PathVariable String id, @Valid @RequestBody StockRequestUpdate body,
                                   Authentication auth) {
            return svc.update(id, body, auth.getName());
        }
    }

    @RestController @RequestMapping("/api/v1/medicine-orders") @RequiredArgsConstructor
    public static class MedicineOrderController {
        private final MedicineOrderService svc;

        @GetMapping @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER','AUDITOR')")
        public List<MedicineOrder> list() { return svc.list(); }

        @PostMapping @ResponseStatus(HttpStatus.CREATED)
        @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public MedicineOrder create(@Valid @RequestBody MedicineOrderRequest request, Authentication auth) {
            return svc.create(request, auth.getName());
        }

        @PutMapping("/{id}") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public MedicineOrder update(@PathVariable String id, @Valid @RequestBody MedicineOrderRequest request,
                                    Authentication auth) {
            return svc.update(id, request, auth.getName());
        }

        @PatchMapping("/{id}/reviewed") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public MedicineOrder reviewed(@PathVariable String id, @RequestBody MedicineOrderReviewRequest request,
                                      Authentication auth) {
            return svc.setReviewed(id, request.reviewed(), auth.getName());
        }

        @DeleteMapping("/{id}") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public void delete(@PathVariable String id) { svc.delete(id); }

        @GetMapping("/export") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER','AUDITOR')")
        public ResponseEntity<byte[]> export() {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=medicine-order.xlsx")
                    .contentType(MediaType.parseMediaType(
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                    .body(svc.export());
        }

        @GetMapping("/export.pdf") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER','AUDITOR')")
        public ResponseEntity<byte[]> exportPdf(@RequestParam(required = false) String supplierId) {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=purchase-order.pdf")
                    .contentType(MediaType.APPLICATION_PDF)
                    .body(svc.exportPdf(supplierId));
        }

        @PostMapping("/send") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public Map<String, String> send(@Valid @RequestBody MedicineOrderEmailRequest request) {
            svc.sendToSupplier(request.supplierId(), request.message(), request.format());
            return Map.of("status", "sent");
        }
    }
}
