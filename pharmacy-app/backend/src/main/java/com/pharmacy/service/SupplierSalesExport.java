package com.pharmacy.service;

import com.pharmacy.service.SupplierCatalogService.SoldLine;
import com.pharmacy.service.SupplierCatalogService.SoldLinesResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/** PDF and Excel export of the Historical Medical Bills report, with "Powered by Zavetra" and the logo at the bottom. */
final class SupplierSalesExport {
    private SupplierSalesExport() {}

    static final String[] HEAD = {"Invoice date", "Invoice no", "Supplier", "Medicine", "Batch", "Expiry", "HSN",
            "Qty", "MRP", "Discount", "GST", "Amount"};
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm");
    private static final DateTimeFormatter D = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    private static final DateTimeFormatter MY = DateTimeFormatter.ofPattern("MMM yyyy");

    record Meta(String pharmacyName, String suppliersLabel, String search) {}

    static byte[] logo() {
        try (InputStream in = SupplierSalesExport.class.getResourceAsStream("/branding/zavetra-logo.png")) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException e) { return null; }
    }

    private static String period(SoldLinesResponse r) {
        return r.from().equals(r.to()) ? r.from().format(D) : r.from().format(D) + " to " + r.to().format(D);
    }
    private static String money(BigDecimal v) { return v == null ? "" : "Rs. " + v.setScale(2, RoundingMode.HALF_UP).toPlainString(); }
    private static String discount(SoldLine l) {
        if (l.discountAmount() == null || l.discountAmount().signum() <= 0) return "-";
        BigDecimal p = l.discountPercent() == null ? BigDecimal.ZERO : l.discountPercent().setScale(2, RoundingMode.HALF_UP);
        return money(l.discountAmount()) + " (" + p.toPlainString() + "%)";
    }
    private static String gst(SoldLine l) { return l.gstPercent() == null ? "" : l.gstPercent().stripTrailingZeros().toPlainString() + "%"; }
    private static String nz(String s) { return s == null ? "" : s; }

    // ------------------------------------------------------------------ Excel

    static byte[] excel(SoldLinesResponse r, Meta meta) {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet("Historical Medical Bills");
            Font bold = wb.createFont(); bold.setBold(true);
            Font title = wb.createFont(); title.setBold(true); title.setFontHeightInPoints((short) 14);
            Font muted = wb.createFont(); muted.setColor(IndexedColors.GREY_50_PERCENT.getIndex()); muted.setFontHeightInPoints((short) 9);
            CellStyle tStyle = wb.createCellStyle(); tStyle.setFont(title);
            CellStyle mStyle = wb.createCellStyle(); mStyle.setFont(muted);
            CellStyle head = wb.createCellStyle(); head.setFont(bold);
            head.setFillForegroundColor(IndexedColors.LIGHT_GREEN.getIndex()); head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            head.setBorderBottom(BorderStyle.THIN);
            CellStyle num = wb.createCellStyle(); num.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));
            CellStyle numBold = wb.createCellStyle(); numBold.cloneStyleFrom(num); numBold.setFont(bold);
            CellStyle boldStyle = wb.createCellStyle(); boldStyle.setFont(bold);

            int row = 0;
            Row t = sh.createRow(row++); t.createCell(0).setCellValue("Historical Medical Bills"); t.getCell(0).setCellStyle(tStyle);
            if (meta.pharmacyName() != null && !meta.pharmacyName().isBlank()) sh.createRow(row++).createCell(0).setCellValue(meta.pharmacyName());
            sh.createRow(row++).createCell(0).setCellValue("Period: " + period(r) + "   |   Suppliers: " + meta.suppliersLabel()
                    + (meta.search() == null || meta.search().isBlank() ? "" : "   |   Search: " + meta.search()));
            Row gen = sh.createRow(row++); gen.createCell(0).setCellValue("Generated " + LocalDateTime.now(InventoryService.IST).format(DT));
            gen.getCell(0).setCellStyle(mStyle);
            row++;
            Row h = sh.createRow(row++);
            for (int i = 0; i < HEAD.length; i++) { Cell c = h.createCell(i); c.setCellValue(HEAD[i]); c.setCellStyle(head); }
            int firstData = row;
            for (SoldLine l : r.lines()) {
                Row x = sh.createRow(row++);
                x.createCell(0).setCellValue(l.invoiceDate() == null ? "" : l.invoiceDate().format(DT));
                x.createCell(1).setCellValue(nz(l.invoiceNo()));
                x.createCell(2).setCellValue(nz(l.supplierName()));
                x.createCell(3).setCellValue(nz(l.medicineName()));
                x.createCell(4).setCellValue(nz(l.batchNo()));
                x.createCell(5).setCellValue(l.expiryDate() == null ? "" : l.expiryDate().format(MY));
                x.createCell(6).setCellValue(nz(l.hsn()));
                x.createCell(7).setCellValue(l.qty());
                numCell(x, 8, l.mrp(), num);
                if (l.discountAmount() != null && l.discountAmount().signum() > 0) numCell(x, 9, l.discountAmount(), num);
                else x.createCell(9).setCellValue("-");
                x.createCell(10).setCellValue(gst(l));
                numCell(x, 11, l.amount(), num);
            }
            Row tot = sh.createRow(row++);
            tot.createCell(0).setCellValue("Total"); tot.getCell(0).setCellStyle(boldStyle);
            tot.createCell(1).setCellValue(r.lines().stream().map(SoldLine::saleId).distinct().count() + " invoices");
            Cell q = tot.createCell(7); q.setCellValue(r.totalUnits()); q.setCellStyle(boldStyle);
            numCell(tot, 11, r.totalAmount(), numBold);

            int[] widths = {17, 20, 40, 30, 14, 10, 11, 7, 11, 12, 7, 13};
            for (int i = 0; i < widths.length; i++) sh.setColumnWidth(i, widths[i] * 256);
            if (!r.lines().isEmpty()) sh.setAutoFilter(new CellRangeAddress(firstData - 1, row - 2, 0, HEAD.length - 1));
            sh.createFreezePane(0, firstData);

            // footer: Powered by [logo] Zavetra
            row++;
            Row f = sh.createRow(row);
            f.setHeightInPoints(26);
            Cell pc = f.createCell(0); pc.setCellValue("Powered by"); pc.setCellStyle(mStyle);
            byte[] logo = logo();
            if (logo == null) { Cell zc = f.createCell(1); zc.setCellValue("Zavetra"); zc.setCellStyle(boldStyle); }
            else {
                int pic = wb.addPicture(logo, Workbook.PICTURE_TYPE_PNG);
                Drawing<?> drawing = sh.createDrawingPatriarch();
                ClientAnchor a = wb.getCreationHelper().createClientAnchor();
                a.setCol1(1); a.setRow1(row); a.setCol2(2); a.setRow2(row + 1);
                a.setAnchorType(ClientAnchor.AnchorType.MOVE_AND_RESIZE);
                Picture p = drawing.createPicture(a, pic);
                p.resize(1.0, 1.0);
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not create the Excel file", e);
        }
    }

    private static void numCell(Row r, int col, BigDecimal v, CellStyle s) {
        Cell c = r.createCell(col);
        if (v != null) c.setCellValue(v.doubleValue());
        c.setCellStyle(s);
    }

    // ------------------------------------------------------------------ PDF (A4 landscape)

    private static final PDType1Font REG = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
    private static final float W = PDRectangle.A4.getHeight(), H = PDRectangle.A4.getWidth(), M = 28;
    private static final float[] COLS = {62, 78, 104, 128, 62, 44, 50, 28, 54, 70, 30, 76};
    private static final boolean[] RIGHT = {false, false, false, false, false, false, false, true, true, true, true, true};
    private static final float FS = 7.5f, LH = 9.5f;

    static byte[] pdf(SoldLinesResponse r, Meta meta) {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] logoBytes = logo();
            PDImageXObject logo = logoBytes == null ? null : PDImageXObject.createFromByteArray(doc, logoBytes, "zavetra-logo");
            Pdf p = new Pdf(doc, logo, r, meta);
            p.newPage(true);
            for (SoldLine l : r.lines()) {
                String[] cells = {l.invoiceDate() == null ? "" : l.invoiceDate().format(DT), nz(l.invoiceNo()), nz(l.supplierName()),
                        nz(l.medicineName()), nz(l.batchNo()), l.expiryDate() == null ? "" : l.expiryDate().format(MY), nz(l.hsn()),
                        String.valueOf(l.qty()), money(l.mrp()), discount(l), gst(l), money(l.amount())};
                p.row(cells, false);
            }
            if (r.lines().isEmpty()) p.note("No medicines were sold for the selected suppliers in this period.");
            String[] total = {"Total", r.lines().stream().map(SoldLine::saleId).distinct().count() + " invoices", "", "", "", "", "",
                    String.valueOf(r.totalUnits()), "", "", "", money(r.totalAmount())};
            p.row(total, true);
            p.finish();
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not create the PDF", e);
        }
    }

    private static final class Pdf {
        final PDDocument doc; final PDImageXObject logo; final SoldLinesResponse r; final Meta meta;
        PDPageContentStream cs; float y; int pageNo;
        Pdf(PDDocument doc, PDImageXObject logo, SoldLinesResponse r, Meta meta) { this.doc = doc; this.logo = logo; this.r = r; this.meta = meta; }

        void newPage(boolean first) throws IOException {
            if (cs != null) { footer(); cs.close(); }
            PDPage page = new PDPage(new PDRectangle(W, H));
            doc.addPage(page);
            cs = new PDPageContentStream(doc, page);
            pageNo++;
            y = H - M;
            if (first) {
                text(BOLD, 15, M, y - 12, "Historical Medical Bills");
                y -= 28;
                if (meta.pharmacyName() != null && !meta.pharmacyName().isBlank()) { text(BOLD, 9.5f, M, y, meta.pharmacyName()); y -= 13; }
                text(REG, 8.5f, M, y, "Period: " + period(r) + "    Suppliers: " + meta.suppliersLabel()
                        + (meta.search() == null || meta.search().isBlank() ? "" : "    Search: " + meta.search()));
                y -= 12;
                text(REG, 8.5f, M, y, r.lines().stream().map(SoldLine::medicineId).distinct().count() + " medicines   |   "
                        + r.lines().stream().map(SoldLine::saleId).distinct().count() + " invoices   |   "
                        + r.totalUnits() + " qty   |   " + money(r.totalAmount()) + " amount");
                y -= 14;
            }
            header();
        }

        void header() throws IOException {
            cs.setNonStrokingColor(0.91f, 0.96f, 0.94f);
            cs.addRect(M, y - 14, W - 2 * M, 16); cs.fill();
            cs.setNonStrokingColor(0f, 0f, 0f);
            float x = M;
            for (int i = 0; i < HEAD.length; i++) { cell(BOLD, HEAD[i], x, y - 10, COLS[i], RIGHT[i]); x += COLS[i]; }
            y -= 18;
        }

        void row(String[] cells, boolean bold) throws IOException {
            PDType1Font f = bold ? BOLD : REG;
            List<List<String>> wrapped = new ArrayList<>();
            int lines = 1;
            for (int i = 0; i < cells.length; i++) {
                List<String> w = wrap(cells[i], f, FS, COLS[i] - 4);
                wrapped.add(w); lines = Math.max(lines, w.size());
            }
            float hgt = lines * LH + 5;
            if (y - hgt < M + 26) newPage(false);
            float x = M;
            for (int i = 0; i < cells.length; i++) {
                float yy = y - 8;
                for (String s : wrapped.get(i)) { cell(f, s, x, yy, COLS[i], RIGHT[i]); yy -= LH; }
                x += COLS[i];
            }
            y -= hgt;
            cs.setStrokingColor(0.88f, 0.9f, 0.89f); cs.setLineWidth(0.5f);
            cs.moveTo(M, y + 2); cs.lineTo(W - M, y + 2); cs.stroke();
        }

        void note(String s) throws IOException { text(REG, 9, M, y - 12, s); y -= 22; }

        void cell(PDType1Font f, String s, float x, float yy, float w, boolean right) throws IOException {
            String c = clean(s);
            float tw = f.getStringWidth(c) / 1000 * FS;
            text(f, FS, right ? x + w - 4 - tw : x + 2, yy, c);
        }

        void text(PDType1Font f, float size, float x, float yy, String s) throws IOException {
            cs.beginText(); cs.setFont(f, size); cs.newLineAtOffset(x, yy); cs.showText(clean(s)); cs.endText();
        }

        /** Page number on the right, "Powered by [Zavetra logo]" centred at the bottom of every page. */
        void footer() throws IOException {
            cs.setNonStrokingColor(0.42f, 0.48f, 0.44f);
            String pg = "Page " + pageNo;
            text(REG, 7.5f, W - M - REG.getStringWidth(pg) / 1000 * 7.5f, 14, pg);
            // only the logo after "Powered by" (it already shows the Zavetra name); text only if the logo is missing
            float labelW = REG.getStringWidth("Powered by") / 1000 * 8;
            float lh = 14, lw = logo == null ? BOLD.getStringWidth("Zavetra") / 1000 * 8 : lh * logo.getWidth() / logo.getHeight();
            float x = (W - (labelW + 5 + lw)) / 2, base = 10;
            text(REG, 8, x, base + 4, "Powered by");
            x += labelW + 5;
            cs.setNonStrokingColor(0f, 0f, 0f);
            if (logo != null) cs.drawImage(logo, x, base, lw, lh); else text(BOLD, 8, x, base + 4, "Zavetra");
        }

        void finish() throws IOException { footer(); cs.close(); }
    }

    private static List<String> wrap(String s, PDType1Font f, float size, float width) throws IOException {
        List<String> out = new ArrayList<>();
        String txt = clean(s);
        if (txt.isEmpty()) { out.add(""); return out; }
        StringBuilder line = new StringBuilder();
        for (String word : txt.split(" ")) {
            String trial = line.length() == 0 ? word : line + " " + word;
            if (f.getStringWidth(trial) / 1000 * size <= width) { line.setLength(0); line.append(trial); continue; }
            if (line.length() > 0) { out.add(line.toString()); line.setLength(0); }
            // a single word longer than the column: cut it
            String w = word;
            while (f.getStringWidth(w) / 1000 * size > width && w.length() > 1) {
                int n = w.length();
                while (n > 1 && f.getStringWidth(w.substring(0, n)) / 1000 * size > width) n--;
                out.add(w.substring(0, n)); w = w.substring(n);
            }
            line.append(w);
        }
        if (line.length() > 0) out.add(line.toString());
        return out;
    }

    private static String clean(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (char c : s.replace("\u20B9", "Rs.").toCharArray()) b.append(c >= 32 && c < 256 && c != 127 ? c : (Character.isWhitespace(c) ? ' ' : '?'));
        return b.toString();
    }
}
