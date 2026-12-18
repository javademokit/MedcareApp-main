package com.pharmacy.service;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class SupplierInvoiceColumnConfig {
    enum Column {
        ITEM_NAME, QTY, BATCH_NO, EXPIRY_DATE, MRP, RATE, HSN_CODE, TOTAL_AMOUNT
    }

    private static final Pattern NON_ALPHANUMERIC = Pattern.compile("[^a-z0-9]");
    private static final Map<Column, List<String>> SYNONYMS = Map.of(
            Column.ITEM_NAME, List.of("Item Description", "Description", "Item Name", "Product",
                    "Product Name", "Particulars", "Name of Item", "Medicine Name", "Goods Description"),
            Column.QTY, List.of("Qty", "Quantity", "Billed Qty", "Bill Qty", "Sale Qty"),
            Column.BATCH_NO, List.of("Batch", "Batch#", "Batch No", "Batch Number", "B.No", "Lot", "Lot No"),
            Column.EXPIRY_DATE, List.of("Exp", "Expiry", "Expiry Date", "Exp Date", "Exp Dt", "E.Date"),
            Column.MRP, List.of("MRP", "MRP Rs", "New MRP", "Max Retail Price"),
            Column.RATE, List.of("S.Rate", "Rate", "Sale Rate", "Selling Rate", "Selling Price", "PTR",
                    "Trade Rate", "Trade Price", "P.Rate", "Purchase Rate", "Cost Price", "Unit Price"),
            Column.HSN_CODE, List.of("HSN", "HSN Code", "HSN/SAC", "HSN No", "HSNCD"),
            Column.TOTAL_AMOUNT, List.of("Total Amt", "Total Amount", "Amount", "Amt", "Value",
                    "Net Amt", "Net Amount", "Line Total", "Taxable Value"));
    private static final Set<String> IGNORED_HEADERS = Set.of(
            "Free", "Free Qty", "FQty", "Total Qty", "Old MRP", "G.Amt", "GST Amt", "Sub Total",
            "Bill No", "Inv No", "Mfg Date", "Inv Date", "Due Date", "PTS");
    private static final List<String> INVOICE_TOTAL_HEADERS = List.of(
            "Invoice Amt", "Invoice Amount", "Invoice Total", "Invoice Value", "Grand Total",
            "Net Payable", "Amount Payable", "Bill Amount", "Net Total");

    private SupplierInvoiceColumnConfig() {}

    static String normalize(String value) {
        return NON_ALPHANUMERIC.matcher(value.toLowerCase(java.util.Locale.ROOT)).replaceAll("");
    }

    static Column match(String normalizedHeader) {
        for (var entry : SYNONYMS.entrySet()) {
            if (entry.getValue().stream().map(SupplierInvoiceColumnConfig::normalize)
                    .anyMatch(normalizedHeader::equals))
                return entry.getKey();
        }
        return null;
    }

    static boolean isIgnoredHeader(String normalizedHeader) {
        return IGNORED_HEADERS.stream().map(SupplierInvoiceColumnConfig::normalize)
                .anyMatch(normalizedHeader::equals);
    }

    static int invoiceTotalPriority(String normalizedHeader) {
        for (int index = 0; index < INVOICE_TOTAL_HEADERS.size(); index++) {
            if (normalize(INVOICE_TOTAL_HEADERS.get(index)).equals(normalizedHeader)) return index;
        }
        return -1;
    }
}
