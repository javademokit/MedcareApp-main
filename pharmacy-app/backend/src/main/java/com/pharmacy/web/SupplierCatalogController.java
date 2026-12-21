package com.pharmacy.web;

import com.pharmacy.service.SupplierCatalogService;
import com.pharmacy.service.SupplierCatalogService.SoldLinesResponse;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Supplier Sell Catalog page: medicines sold on customer invoices, filtered by supplier(s) and dates. */
@RestController @RequestMapping("/api/v1/supplier-catalog") @RequiredArgsConstructor
public class SupplierCatalogController {
    private final SupplierCatalogService svc;

    /** supplierIds may be repeated (?supplierIds=a&supplierIds=b); none = all suppliers. Dates default to today. */
    @GetMapping("/sales") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER','AUDITOR')")
    public SoldLinesResponse sales(@RequestParam(required = false) List<String> supplierIds,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return svc.soldLines(supplierIds, from, to);
    }

    @GetMapping("/sales.xlsx") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER','AUDITOR')")
    public ResponseEntity<byte[]> salesExcel(@RequestParam(required = false) List<String> supplierIds,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                             @RequestParam(required = false) String q) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=historical-medical-bills.xlsx")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(svc.exportExcel(supplierIds, from, to, q));
    }

    @GetMapping("/sales.pdf") @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER','AUDITOR')")
    public ResponseEntity<byte[]> salesPdf(@RequestParam(required = false) List<String> supplierIds,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                           @RequestParam(required = false) String q) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=historical-medical-bills.pdf")
                .contentType(MediaType.APPLICATION_PDF)
                .body(svc.exportPdf(supplierIds, from, to, q));
    }
}
