package com.pharmacy.service;

import com.pharmacy.model.Grn;
import com.pharmacy.repo.Repos.GrnRepository;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The database allows one bill per branch, supplier and invoice number, voided ones included. Before the bill is entered
 * again, its voided copy is renamed to "F-26-855686-VOID", so the number is free and the old record stays.
 */
final class VoidedBills {
    private VoidedBills() {}

    static void releaseNumber(GrnRepository grns, String branchId, String supplierId, String invoiceNo) {
        List<Grn> all = grns.findAll().stream()
                .filter(grn -> branchId.equals(grn.getBranchId()) && supplierId.equals(grn.getSupplierId())
                        && grn.getSupplierInvoiceNo() != null).toList();
        Set<String> used = all.stream().map(grn -> grn.getSupplierInvoiceNo().toUpperCase()).collect(Collectors.toSet());
        for (Grn grn : all) {
            if (!"VOIDED".equals(grn.getStatus()) || !grn.getSupplierInvoiceNo().trim().equalsIgnoreCase(invoiceNo.trim())) continue;
            String name = grn.getSupplierInvoiceNo().trim() + "-VOID";
            for (int n = 2; !used.add(name.toUpperCase()); n++) name = grn.getSupplierInvoiceNo().trim() + "-VOID" + n;
            grn.setSupplierInvoiceNo(name);
            grns.save(grn);
        }
    }
}
