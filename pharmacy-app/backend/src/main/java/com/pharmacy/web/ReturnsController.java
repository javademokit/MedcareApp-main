package com.pharmacy.web;

import com.pharmacy.model.PhysicalCount;
import com.pharmacy.model.PurchaseReturn;
import com.pharmacy.model.SalesReturn;
import com.pharmacy.service.PhysicalCountService;
import com.pharmacy.service.ReturnsService;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

public final class ReturnsController {
    private ReturnsController() {}

    public record CreditNoteReq(String creditNoteNo) {}

    @RestController @RequestMapping("/api/v1/purchase-returns") @RequiredArgsConstructor
    public static class PurchaseReturns {
        private final ReturnsService svc;
        @GetMapping @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER','AUDITOR')")
        public List<PurchaseReturn> list(
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                @RequestParam(required = false) String supplierId) {
            return svc.listPurchaseReturns(from, to, supplierId);
        }
        @PostMapping @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public PurchaseReturn create(@RequestBody ReturnsService.PurchaseReturnReq body) { return svc.createPurchaseReturn(body); }
        @PatchMapping("/{id}/credit-note") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public PurchaseReturn creditNote(@PathVariable String id, @RequestBody CreditNoteReq body) {
            return svc.setCreditNote(id, body.creditNoteNo());
        }
    }

    @RestController @RequestMapping("/api/v1/sales-returns") @RequiredArgsConstructor
    public static class SalesReturns {
        private final ReturnsService svc;
        @GetMapping @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST','CASHIER','AUDITOR')")
        public List<SalesReturn> list(
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
            return svc.listSalesReturns(from, to);
        }
        @PostMapping @PreAuthorize("hasAnyRole('ADMIN','MANAGER','PHARMACIST')")
        public SalesReturn create(@RequestBody ReturnsService.SalesReturnReq body) { return svc.createSalesReturn(body); }
    }

    @RestController @RequestMapping("/api/v1/physical-counts") @RequiredArgsConstructor
    public static class PhysicalCounts {
        private final PhysicalCountService svc;
        @GetMapping @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER','AUDITOR')")
        public List<PhysicalCount> list() { return svc.list(); }
        @GetMapping("/sheet") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER','AUDITOR')")
        public PhysicalCountService.SheetPage sheet(@RequestParam(required = false) String q,
                                                    @RequestParam(defaultValue = "0") int page,
                                                    @RequestParam(defaultValue = "50") int pageSize) {
            return svc.sheet(q, page, pageSize);
        }
        @PostMapping @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
        public PhysicalCount save(@RequestBody PhysicalCountService.CountReq body) { return svc.save(body); }
    }
}
