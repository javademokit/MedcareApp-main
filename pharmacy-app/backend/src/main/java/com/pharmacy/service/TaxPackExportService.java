package com.pharmacy.service;

import com.pharmacy.model.Grn;
import com.pharmacy.model.Sale;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

/** Builds the year-end Excel pack that the pharmacy hands to its CA for GST and income-tax filing. */
@Service
@RequiredArgsConstructor
public class TaxPackExportService {
    private final TaxReportService reports;
    private final PharmacyProfileService profile;

    private static final DateTimeFormatter D = DateTimeFormatter.ofPattern("dd-MM-yyyy");

    public byte[] build(int fyStart, BigDecimal openingStock, BigDecimal expenses) throws IOException {
        LocalDate from = LocalDate.of(fyStart, 4, 1), to = LocalDate.of(fyStart + 1, 3, 31);
        TaxReportService.ItrPack itr = reports.itr(fyStart);
        BigDecimal open = openingStock == null ? BigDecimal.ZERO : openingStock;
        BigDecimal exp = expenses == null ? BigDecimal.ZERO : expenses;
        BigDecimal gross = itr.turnover().add(itr.closingStock()).subtract(open).subtract(itr.purchases());
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle bold = wb.createCellStyle(); Font f = wb.createFont(); f.setBold(true); bold.setFont(f);

            Sheet s = wb.createSheet("Summary");
            var p = profile.get();
            int r = 0;
            r = kv(s, r, bold, "Pharmacy", p.pharmacyName()); r = kv(s, r, bold, "GSTIN", p.gstin());
            r = kv(s, r, bold, "Drug licence no.", p.drugLicenceNo());
            r = kv(s, r, bold, "Financial year", "FY " + fyStart + "-" + String.valueOf(fyStart + 1).substring(2) + " (" + from.format(D) + " to " + to.format(D) + ")");
            r++;
            r = kv(s, r, bold, "Turnover (sales excluding GST)", itr.turnover());
            r = kv(s, r, bold, "Of which cash receipts", itr.cashTurnover());
            r = kv(s, r, bold, "Cash share of turnover %", itr.cashSharePercent());
            r = kv(s, r, bold, "Purchases (excluding GST)", itr.purchases());
            r = kv(s, r, bold, "Opening stock (entered)", open);
            r = kv(s, r, bold, "Closing stock at cost (from current stock)", itr.closingStock());
            r = kv(s, r, bold, "Gross profit", gross);
            r = kv(s, r, bold, "Expenses (entered)", exp);
            r = kv(s, r, bold, "Net profit before tax", gross.subtract(exp));
            r++;
            r = kv(s, r, bold, "GST collected on sales", itr.salesGst());
            r = kv(s, r, bold, "GST paid on purchases", itr.purchaseGst());
            r = kv(s, r, bold, "Tax audit (section 44AB)", itr.taxAuditNote());
            s.setColumnWidth(0, 12000); s.setColumnWidth(1, 12000);

            Sheet g = wb.createSheet("GST monthly");
            row(g, 0, bold, "Month", "Invoices", "Cancelled", "Taxable sales", "CGST out", "SGST out", "IGST out",
                    "CGST input", "SGST input", "IGST input", "CGST payable", "SGST payable", "IGST payable");
            int gr = 1;
            for (int i = 0; i < 12; i++) {
                YearMonth ym = YearMonth.of(fyStart, 4).plusMonths(i);
                TaxReportService.Gst3b m = reports.gst3b(ym.atDay(1), ym.atEndOfMonth());
                row(g, gr++, null, ym.toString(), m.invoices(), m.cancelled(), m.outTaxable(), m.outCgst(), m.outSgst(), m.outIgst(),
                        m.itcCgst(), m.itcSgst(), m.itcIgst(), m.payableCgst(), m.payableSgst(), m.payableIgst());
            }

            Sheet sr = wb.createSheet("Sales register");
            row(sr, 0, bold, "Invoice no.", "Date", "Customer", "Mobile", "Payment", "Status", "Taxable", "CGST", "SGST", "IGST", "Round off", "Invoice total");
            int rr = 1;
            for (Sale sale : reports.sales(from, to, true)) {
                BigDecimal tx = BigDecimal.ZERO, c = BigDecimal.ZERO, sg = BigDecimal.ZERO, ig = BigDecimal.ZERO;
                for (Sale.Line l : sale.getItems()) {
                    tx = tx.add(nz(l.getTaxable())); c = c.add(nz(l.getCgst())); sg = sg.add(nz(l.getSgst())); ig = ig.add(nz(l.getIgst()));
                }
                row(sr, rr++, null, sale.getInvoiceNo(), sale.getInvoiceDate().toLocalDate().format(D), sale.getCustomerName() == null ? "" : sale.getCustomerName(),
                        sale.getCustomerPhone() == null ? "" : sale.getCustomerPhone(), sale.getPaymentMode(), sale.getStatus(), tx, c, sg, ig, sale.getRoundOff(), sale.getGrandTotal());
            }

            Sheet pr = wb.createSheet("Purchase register");
            row(pr, 0, bold, "Supplier", "Supplier GSTIN", "Invoice no.", "Invoice date", "Taxable", "CGST", "SGST", "IGST", "Round off", "Invoice total", "Paid", "Status");
            int pi = 1;
            List<Grn> grns = reports.purchases(from, to);
            for (Grn gn : grns) {
                row(pr, pi++, null, gn.getSupplierName(), gn.getSupplierGstin() == null ? "" : gn.getSupplierGstin(), gn.getSupplierInvoiceNo(),
                        gn.getInvoiceDate().format(D), nz(gn.getSubtotal()).subtract(nz(gn.getDiscountAmount())), gn.getCgstAmount(), gn.getSgstAmount(),
                        gn.getIgstAmount(), gn.getRoundOff(), gn.getTotal(), gn.getAmountPaid(), gn.getPaymentStatus());
            }
            for (Sheet sh : List.of(g, sr, pr)) for (int c = 0; c < 14; c++) sh.setColumnWidth(c, 4200);
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static BigDecimal nz(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }

    private static int kv(Sheet s, int r, CellStyle bold, String k, Object v) {
        Row row = s.createRow(r);
        Cell a = row.createCell(0); a.setCellValue(k); a.setCellStyle(bold);
        put(row, 1, v);
        return r + 1;
    }

    private static void row(Sheet s, int r, CellStyle style, Object... vals) {
        Row row = s.createRow(r);
        for (int i = 0; i < vals.length; i++) { put(row, i, vals[i]); if (style != null) row.getCell(i).setCellStyle(style); }
    }

    private static void put(Row row, int col, Object v) {
        Cell c = row.createCell(col);
        if (v == null) c.setBlank();
        else if (v instanceof BigDecimal b) c.setCellValue(b.doubleValue());
        else if (v instanceof Number n) c.setCellValue(n.doubleValue());
        else c.setCellValue(String.valueOf(v));
    }
}
