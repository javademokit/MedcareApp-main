package com.pharmacy.web;

import com.pharmacy.model.*;
import com.pharmacy.repo.Repos.*;
import com.pharmacy.service.*;
import com.pharmacy.web.Dto.*;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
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

    @RestController @RequestMapping("/api/v1/assistant") @RequiredArgsConstructor
    public static class AssistantController {
        private final LocalAssistantService assistant;
        @PostMapping("/chat")
        public AssistantResponse chat(@Valid @RequestBody AssistantRequest request) {
            return new AssistantResponse(assistant.reply(request.prompt()));
        }
    }

    @RestController @RequestMapping("/api/v1/users") @RequiredArgsConstructor
    public static class UserController {
        private final UserService svc;
        @GetMapping @PreAuthorize("hasRole('ADMIN')")
        public List<UserResponse> list() { return svc.list(); }
        @PostMapping @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasRole('ADMIN')")
        public UserResponse create(@Valid @RequestBody UserCreateRequest request) { return svc.create(request); }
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
        @PatchMapping("/batches/{id}/status") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST')")
        public void status(@PathVariable String id, @Valid @RequestBody StatusRequest r) { svc.setStatus(id, r.status()); }
    }

    @RestController @RequestMapping("/api/v1/suppliers") @RequiredArgsConstructor
    public static class SupplierController {
        private final SupplierRepository repo; private final AuditService audit;
        @GetMapping public List<Supplier> list() { return repo.findAll(); }
        @PostMapping @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public Supplier create(@Valid @RequestBody SupplierRequest r) {
            Supplier s = repo.save(Supplier.builder().name(r.name().trim()).gstin(r.gstin()).drugLicenceNo(r.drugLicenceNo())
                    .email(optional(r.email())).phone(r.phone()).address(r.address()).build());
            audit.log("CREATE", "Supplier", s.getId(), s.getName());
            return s;
        }
        @PutMapping("/{id}") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public Supplier update(@PathVariable String id, @Valid @RequestBody SupplierRequest r) {
            Supplier s = repo.findById(id).orElseThrow(() -> com.pharmacy.common.ApiException.notFound("Supplier not found"));
            s.setName(r.name().trim());
            s.setGstin(r.gstin());
            s.setDrugLicenceNo(r.drugLicenceNo());
            s.setEmail(optional(r.email()));
            s.setPhone(r.phone());
            s.setAddress(r.address());
            s = repo.save(s);
            audit.log("UPDATE", "Supplier", s.getId(), s.getName());
            return s;
        }

        private static String optional(String value) { return value == null || value.isBlank() ? null : value.trim(); }
    }

    @RestController @RequestMapping("/api/v1/purchases") @RequiredArgsConstructor
    public static class PurchaseController {
        private final PurchaseService svc; private final PurchaseImportService imports; private final GrnRepository grns;
        @PostMapping("/grn") @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public Grn grn(@Valid @RequestBody GrnRequest r) { return svc.createGrn(r); }
        @GetMapping("/import-template") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public ResponseEntity<byte[]> importTemplate() {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=stock-import-template.xlsx")
                    .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                    .body(imports.stockImportTemplate());
        }
        @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
        @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public Grn importStock(@RequestParam("supplierId") String supplierId,
                              @RequestParam("supplierInvoiceNo") String supplierInvoiceNo,
                              @RequestParam("invoiceDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate invoiceDate,
                              @RequestParam("file") MultipartFile file) {
            return imports.importStock(supplierId, supplierInvoiceNo, invoiceDate, file);
        }
        @GetMapping @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER','AUDITOR')")
        public List<Grn> list() { return grns.findAllByOrderByCreatedAtDesc(PageRequest.of(0, 50)); }
    }

    @RestController @RequestMapping("/api/v1/sales") @RequiredArgsConstructor
    public static class SalesController {
        private final SalesService svc;
        @GetMapping("/lookup") public List<LookupRow> lookup(@RequestParam(defaultValue = "") String q,
                                                             @RequestParam(required = false) PatientGroup patientGroup) {
            return svc.lookup(q, patientGroup);
        }
        @PostMapping @ResponseStatus(HttpStatus.CREATED) @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST','CASHIER')")
        public Sale create(@Valid @RequestBody SaleRequest r, Authentication a) { return svc.create(r, a); }
        @GetMapping public List<Sale> recent(@RequestParam(defaultValue = "50") int limit) { return svc.recent(Math.min(limit, 200)); }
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

    @RestController @RequestMapping("/api/v1/dashboard") @RequiredArgsConstructor
    public static class DashboardController {
        private final DashboardService svc;
        @GetMapping public DashboardResponse get() { return svc.summary(); }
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
}
