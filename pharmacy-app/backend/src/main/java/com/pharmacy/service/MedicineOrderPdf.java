package com.pharmacy.service;

import com.pharmacy.model.MedicineOrder;
import com.pharmacy.model.Supplier;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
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

/** Builds an A4 purchase-order PDF in the layout wholesalers expect: header, parties, item table, terms, signature. */
final class MedicineOrderPdf {
    private static final PDType1Font REG = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
    private static final float M = 40, W = PDRectangle.A4.getWidth(), H = PDRectangle.A4.getHeight();
    private static final float[] COLS = {28, 210, 80, 55, 55, 55, 0};
    private static final String[] HEAD = {"#", "Medicine", "Strength / pack", "Qty", "Unit", "Priority", "Note"};

    record Party(String name, String address, String gstin, String licence, String phone, String email) {}

    private final PDDocument doc = new PDDocument();
    private PDPageContentStream cs;
    private float y;
    private int pageNo = 0;
    private final String poNo, pharmacyName;

    private MedicineOrderPdf(String poNo, String pharmacyName) { this.poNo = poNo; this.pharmacyName = pharmacyName; }

    static byte[] build(String poNo, LocalDate date, Party buyer, Supplier supplier, List<MedicineOrder> items, String note) {
        try {
            return new MedicineOrderPdf(poNo, buyer.name()).render(date, buyer, supplier, items, note);
        } catch (IOException e) {
            throw new IllegalStateException("Could not create the order PDF.", e);
        }
    }

    private byte[] render(LocalDate date, Party buyer, Supplier s, List<MedicineOrder> items, String note) throws IOException {
        newPage();
        text(BOLD, 18, M, y, clean(buyer.name())); y -= 14;
        for (String line : wrap(buyer.address(), REG, 9, 330)) { text(REG, 9, M, y, line); y -= 11; }
        String ids = join("GSTIN: " + nz(buyer.gstin()), "Drug Licence: " + nz(buyer.licence()));
        text(REG, 9, M, y, ids); y -= 11;
        String contact = join(buyer.phone() == null ? "" : "Phone: " + buyer.phone(), buyer.email() == null ? "" : "Email: " + buyer.email());
        if (!contact.isBlank()) { text(REG, 9, M, y, contact); y -= 11; }
        text(BOLD, 20, W - M - 150, H - M - 8, "PURCHASE ORDER");
        text(REG, 9, W - M - 150, H - M - 24, "PO No.: " + poNo);
        text(REG, 9, W - M - 150, H - M - 36, "Date: " + date.format(DateTimeFormatter.ofPattern("dd-MM-yyyy")));
        y -= 6; line(); y -= 16;

        text(BOLD, 10, M, y, "To (Supplier)"); y -= 13;
        if (s != null) {
            text(BOLD, 10, M, y, clean(s.getName())); y -= 12;
            for (String l : wrap(s.getAddress(), REG, 9, 330)) { text(REG, 9, M, y, l); y -= 11; }
            text(REG, 9, M, y, join("GSTIN: " + nz(s.getGstin()), "Drug Licence: " + nz(s.getDrugLicenceNo()))); y -= 11;
            String c = join(s.getPhone() == null ? "" : "Phone: " + s.getPhone(), s.getEmail() == null ? "" : "Email: " + s.getEmail());
            if (!c.isBlank()) { text(REG, 9, M, y, c); y -= 11; }
        } else {
            text(REG, 10, M, y, "Supplier: ______________________________"); y -= 12;
        }
        y -= 6;
        text(REG, 10, M, y, "Please supply the following items. Existing and new items are both listed; confirm availability and rate."); y -= 18;

        tableHeader();
        int i = 1;
        for (MedicineOrder it : items) {
            List<String> name = wrap(it.getMedicineName(), REG, 9, COLS[1] - 6);
            List<String> nt = wrap(it.getNote(), REG, 8, W - 2 * M - sum(0, 6) - 6);
            int lines = Math.max(1, Math.max(name.size(), nt.size()));
            float rowH = lines * 11 + 6;
            if (y - rowH < M + 110) { footer(); newPage(); tableHeader(); }
            float x = M;
            text(REG, 9, x + 3, y - 10, String.valueOf(i++)); x += COLS[0];
            for (int k = 0; k < name.size(); k++) text("URGENT".equals(it.getPriority()) ? BOLD : REG, 9, x + 3, y - 10 - 11 * k, name.get(k)); x += COLS[1];
            text(REG, 9, x + 3, y - 10, clean(nz(it.getStrength()))); x += COLS[2];
            text(REG, 9, x + 3, y - 10, String.valueOf(it.getQuantity())); x += COLS[3];
            text(REG, 9, x + 3, y - 10, clean(nz(it.getUnit()))); x += COLS[4];
            text("URGENT".equals(it.getPriority()) ? BOLD : REG, 9, x + 3, y - 10, "URGENT".equals(it.getPriority()) ? "URGENT" : "Normal"); x += COLS[5];
            for (int k = 0; k < nt.size(); k++) text(REG, 8, x + 3, y - 10 - 11 * k, nt.get(k));
            y -= rowH;
            cs.setStrokingColor(0.85f); cs.moveTo(M, y); cs.lineTo(W - M, y); cs.stroke(); cs.setStrokingColor(0f);
        }
        y -= 14;
        text(BOLD, 9, M, y, "Total items: " + items.size()); y -= 18;
        if (note != null && !note.isBlank()) {
            text(BOLD, 9, M, y, "Note"); y -= 11;
            for (String l : wrap(note, REG, 9, W - 2 * M)) { text(REG, 9, M, y, l); y -= 11; }
            y -= 6;
        }
        if (y < M + 100) { footer(); newPage(); }
        text(BOLD, 9, M, y, "Terms"); y -= 11;
        for (String t : new String[]{
                "1. Supply only fresh stock with at least 75% of shelf life remaining; short-expiry items will be returned.",
                "2. Rates must be as agreed; the invoice must show batch, expiry, MRP, HSN and GST.",
                "3. Schedule H, H1 and X drugs only against valid licence details.",
                "4. Please confirm this order and the expected delivery date."}) { text(REG, 8, M, y, t); y -= 10; }
        y -= 22;
        text(REG, 9, W - M - 190, y, "For " + clean(pharmacyName)); y -= 34;
        text(REG, 9, W - M - 190, y, "Authorised signatory");
        footer();
        cs.close();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        doc.save(out); doc.close();
        return out.toByteArray();
    }

    private void tableHeader() throws IOException {
        cs.setNonStrokingColor(0.90f, 0.95f, 0.92f);
        cs.addRect(M, y - 16, W - 2 * M, 16); cs.fill(); cs.setNonStrokingColor(0f);
        float x = M;
        for (int c = 0; c < HEAD.length; c++) { text(BOLD, 9, x + 3, y - 11, HEAD[c]); x += COLS[c]; }
        y -= 16;
    }

    private void newPage() throws IOException {
        if (cs != null) cs.close();
        PDPage p = new PDPage(PDRectangle.A4); doc.addPage(p);
        cs = new PDPageContentStream(doc, p); pageNo++;
        y = H - M - 10;
        if (pageNo > 1) { text(REG, 8, M, y, clean(pharmacyName) + " - Purchase order " + poNo + " (continued)"); y -= 18; }
    }

    private void footer() throws IOException {
        text(REG, 8, W / 2 - 20, M - 14, "Page " + pageNo);
        poweredBy();
    }

    /** "Powered by [Zavetra logo] Zavetra" centred at the foot of every page; skipped if the logo is missing. */
    private void poweredBy() throws IOException {
        byte[] logo;
        try (var in = MedicineOrderPdf.class.getResourceAsStream("/branding/zavetra-logo.png")) {
            if (in == null) return;
            logo = in.readAllBytes();
        }
        PDImageXObject image = PDImageXObject.createFromByteArray(doc, logo, "zavetra-logo");
        float h = 12, w = h * image.getWidth() / image.getHeight();
        float labelW = REG.getStringWidth("Powered by") / 1000 * 8, nameW = BOLD.getStringWidth("Zavetra") / 1000 * 8;
        float x = (W - (labelW + 4 + w + 4 + nameW)) / 2, base = 14;
        text(REG, 8, x, base + 2, "Powered by");
        cs.drawImage(image, x + labelW + 4, base, w, h);
        text(BOLD, 8, x + labelW + 4 + w + 4, base + 2, "Zavetra");
    }

    private void line() throws IOException { cs.moveTo(M, y); cs.lineTo(W - M, y); cs.stroke(); }

    private void text(PDType1Font f, float size, float x, float yy, String s) throws IOException {
        cs.beginText(); cs.setFont(f, size); cs.newLineAtOffset(x, yy); cs.showText(clean(s)); cs.endText();
    }

    private static float sum(int from, int to) { float t = 0; for (int i = from; i < to; i++) t += COLS[i]; return t; }

    private static List<String> wrap(String s, PDType1Font f, float size, float width) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isBlank()) return out;
        StringBuilder cur = new StringBuilder();
        for (String w : clean(s).split("\\s+")) {
            String t = cur.length() == 0 ? w : cur + " " + w;
            try {
                if (f.getStringWidth(t) / 1000 * size > width && cur.length() > 0) { out.add(cur.toString()); cur = new StringBuilder(w); }
                else cur = new StringBuilder(t);
            } catch (IOException e) { cur = new StringBuilder(t); }
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }

    /** The built-in PDF fonts only cover Latin-1, so replace anything else with a safe character. */
    private static String clean(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (char c : s.replace("\u20B9", "Rs.").toCharArray()) b.append(c >= 32 && c < 256 && c != 127 ? c : (Character.isWhitespace(c) ? ' ' : '?'));
        return b.toString();
    }
    private static String nz(String s) { return s == null || s.isBlank() ? "-" : s; }
    private static String join(String a, String b) { return a.isBlank() ? b : b.isBlank() ? a : a + "    |    " + b; }
}
