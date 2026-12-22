package com.pharmacy.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pharmacy.bill.BillAiExtractor;
import com.pharmacy.bill.BillExtractionException;
import com.pharmacy.bill.BillLineFiller;
import com.pharmacy.bill.BillNormaliser;
import com.pharmacy.bill.BillTextReader;
import com.pharmacy.common.ApiException;
import com.pharmacy.web.Dto.SupplierPdfInvoice;
import com.pharmacy.web.Dto.SupplierPdfLine;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Reads a supplier invoice PDF or photo with the local Ollama models and maps it to the import review table.
 * Digital PDF: printed text + text model. Scanned PDF or photo: vision model, with OCR as a helper.
 * Values that cannot be read stay null so the review table highlights them. Nothing is saved here.
 */
@Service
@RequiredArgsConstructor
public class LocalBillReader {
    static final String FILE_TYPES = "Upload the invoice as a PDF or a photo (JPG, PNG, BMP, TIFF or GIF).";
    private static final Set<String> IMAGE_TYPES = Set.of("jpg", "jpeg", "png", "bmp", "tif", "tiff", "gif");
    private static final long MAX_FILE_BYTES = 15L * 1024 * 1024;
    private static final Pattern MONTH_YEAR = Pattern.compile("^(\\d{1,2})\\s*[/\\-.]\\s*(\\d{2}|\\d{4})$");
    private static final DateTimeFormatter[] DATE_FORMATS = {
            DateTimeFormatter.ofPattern("d-M-uuuu"), DateTimeFormatter.ofPattern("d/M/uuuu"),
            DateTimeFormatter.ofPattern("d.M.uuuu"), DateTimeFormatter.ofPattern("d-M-uu"),
            DateTimeFormatter.ofPattern("d/M/uu"), DateTimeFormatter.ofPattern("uuuu-M-d"),
            DateTimeFormatter.ofPattern("d-MMM-uuuu", Locale.ENGLISH), DateTimeFormatter.ofPattern("d MMM uuuu", Locale.ENGLISH)
    };
    private static final Pattern PLAIN_NUMBER = Pattern.compile("^-?\\d+(\\.\\d+)?$");
    private static final Pattern FIRST_NUMBER = Pattern.compile("-?\\d+(\\.\\d+)?");
    private static final Pattern MONTH_NAME = Pattern.compile("^([A-Z]{3})[A-Z]*[\\s/\\-.]*(\\d{4}|\\d{2})$");
    private static final List<String> MONTHS = List.of("JAN", "FEB", "MAR", "APR", "MAY", "JUN",
            "JUL", "AUG", "SEP", "OCT", "NOV", "DEC");

    private final BillTextReader reader;
    private final BillAiExtractor ai;

    public SupplierPdfInvoice extract(MultipartFile file) {
        if (file == null || file.isEmpty()) throw ApiException.bad("Choose a supplier invoice PDF or photo.");
        if (file.getSize() > MAX_FILE_BYTES) throw ApiException.bad("File must be 15 MB or smaller.");
        String name = file.getOriginalFilename();
        boolean pdf = isPdf(name);
        if (!pdf && !isImage(name)) throw ApiException.bad(FILE_TYPES);
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw ApiException.bad("Could not read the uploaded file.");
        }
        String type = pdf ? "application/pdf" : "image/*";
        int pages = pdf ? reader.pageCount(bytes) : 1;
        if (pages > BillTextReader.MAX_PDF_PAGES)
            throw ApiException.bad("Invoice PDF has " + pages + " pages; the AI import reads up to "
                    + BillTextReader.MAX_PDF_PAGES + ". Split it and upload the parts.");

        Set<String> warnings = new LinkedHashSet<>();
        JsonNode raw;
        JsonNode bill;
        String text = pdf ? reader.pdfTextLayer(bytes) : null;
        if (text != null) {
            raw = readText(text, warnings);
            bill = BillNormaliser.normalise(raw);
            BillLineFiller.fill(bill, text);
            keepOnlyPrinted(bill, text);
        } else {
            JsonNode vision = null;
            try {
                vision = readScan(bytes, name, type, warnings);
            } catch (BillAiExtractor.VisionModelMissing e) {
                warnings.add("For much better accuracy on scanned invoices, download the vision model once: ollama pull "
                        + ai.visionModel());
            }
            if (vision != null) {
                raw = vision;
                bill = BillNormaliser.normalise(raw);
                if (BillNormaliser.hasGaps(bill)) {
                    try {
                        BillLineFiller.fill(bill, reader.read(bytes, name, type).text());
                    } catch (BillExtractionException ignored) { /* OCR is only a helper here */ }
                }
            } else {
                text = reader.read(bytes, name, type).text();
                if (text.replaceAll("\\s+", "").length() < 10)
                    throw new BillExtractionException(HttpStatus.UNPROCESSABLE_ENTITY,
                            "No readable text was found on this invoice. Upload a clearer scan or the original PDF.");
                raw = readText(text, warnings);
                bill = BillNormaliser.normalise(raw);
                BillLineFiller.fill(bill, text);
            }
        }
        int dropped = raw.path("items").size() - bill.path("items").size();
        if (dropped > 0) warnings.add(dropped + " row(s) without an item name were left out. Check for missing rows.");
        return toInvoice(bill, warnings, pages);
    }

    /** Items with the tested prompt, then a separate look for the printed row totals and the invoice number/date. */
    private JsonNode readScan(byte[] bytes, String name, String type, Set<String> warnings) {
        int max = BillTextReader.MAX_PDF_PAGES;
        List<JsonNode> pages = new ArrayList<>();
        for (byte[] page : reader.pageImages(bytes, name, type, max)) pages.add(ai.extractFromImage(page));
        try {
            List<BillTextReader.TableImages> tables = reader.tableImages(bytes, name, type, max);
            for (int i = 0; i < pages.size(); i++) {
                confirmRows(pages.get(i).path("items"), ai.readRowAmounts(tables.get(i).rows()).path("rows"),
                        ai.readLastColumn(tables.get(i).lastColumn()).path("column"), warnings);
                confirmQuantities(pages.get(i).path("items"), ai.readQuantities(tables.get(i).left()).path("rows"), warnings);
            }
        } catch (BillExtractionException e) {
            for (JsonNode page : pages)
                for (JsonNode item : page.path("items")) if (item instanceof ObjectNode row) row.putNull("lineAmount");
            warnings.add("Row totals could not be read. Enter them from the invoice.");
        }
        JsonNode merged = BillNormaliser.mergePages(pages);
        try {
            // top of the first page only, so lists of older bills are not mistaken for this invoice
            JsonNode header = ai.readHeader(reader.pageImages(bytes, name, type, 1, 0, 0, 1, 0.40).get(0));
            ((ObjectNode) merged).put("invoiceNo", text(header, "invoiceNo"));
            ((ObjectNode) merged).put("invoiceDate", text(header, "invoiceDate"));
        } catch (BillExtractionException e) {
            warnings.add("Invoice number and date could not be read. Enter them from the invoice.");
        }
        return merged;
    }

    /**
     * Second reading of each row (batch, expiry, printed total) plus a third of the total column alone.
     * Nothing is calculated: a total is shown only when both readings of it are the same, otherwise it stays blank.
     */
    static void confirmRows(JsonNode items, JsonNode rows, JsonNode column, Set<String> warnings) {
        List<ObjectNode> list = new ArrayList<>();
        for (JsonNode n : items) if (n instanceof ObjectNode item) list.add(item);
        int[] match = matchRows(list, rows);
        List<BigDecimal> printed = new ArrayList<>();
        for (JsonNode c : column) printed.add(money(c.asText("")));
        int offset = bestOffset(rows, printed);
        List<Integer> unsure = new ArrayList<>(), cut = new ArrayList<>();
        boolean cents = false;
        for (JsonNode r : rows) if (r.path("lastCell").asText("").trim().matches(".*\\.\\d{2}")) cents = true;
        for (int i = 0; i < list.size(); i++) {
            ObjectNode item = list.get(i);
            String label = "Row " + (i + 1) + " (" + text(item, "itemName") + ")";
            item.putNull("lineAmount");
            if (match[i] < 0) { unsure.add(i + 1); continue; }
            JsonNode row = rows.get(match[i]);
            String cell = text(row, "lastCell");
            BigDecimal value = money(cell);
            int at = match[i] + offset;
            if (value != null && at >= 0 && at < printed.size() && printed.get(at) != null
                    && value.compareTo(printed.get(at)) == 0) {
                item.put("lineAmount", cell);
                if (cell.matches(".*\\.\\d?") || (cents && !cell.contains("."))) cut.add(i + 1);
            } else unsure.add(i + 1);

            String batch = text(item, "batchNo"), again = text(row, "batchNo");
            if (batch != null && again != null && !code(batch).equals(code(again))) {
                boolean repeated = list.stream().filter(o -> code(batch).equals(code(text(o, "batchNo")))).count() > 1;
                if (repeated) item.put("batchNo", again);
                warnings.add(label + ": batch was read as " + batch + " and as " + again + ". Check it on the invoice.");
            }
            String hsn = text(item, "hsn"), hsnAgain = text(row, "hsn");
            if (hsn != null && hsnAgain != null && !code(hsn).equals(code(hsnAgain))) {
                item.putNull("hsn");
                warnings.add(label + ": HSN was read as " + hsn + " and as " + hsnAgain + ", so it is left blank.");
            }
            LocalDate expiry = expiry(text(item, "expiryDate")), second = expiry(text(row, "expiry"));
            if (expiry != null && !expiry.equals(second)) {
                item.putNull("expiryDate");
                warnings.add(label + ": expiry could not be confirmed, so it is left blank. Enter it if it is printed.");
            }
        }
        if (!unsure.isEmpty())
            warnings.add("Total Amount left blank because two readings did not match, row(s) " + join(unsure) + ". Enter it from the invoice.");
        if (!cut.isEmpty())
            warnings.add("Total Amount looks cut off at the edge of the scan, row(s) " + join(cut) + ". Check it on the paper invoice.");
    }

    /** Quantity decides the stock, so it is shown only when a second reading of the row agrees. */
    static void confirmQuantities(JsonNode items, JsonNode rows, Set<String> warnings) {
        if (rows.size() != items.size()) {
            if (!items.isEmpty()) warnings.add("Quantities could not be double-checked on this scan. Compare every Qty with the invoice.");
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            if (!(items.get(i) instanceof ObjectNode item)) continue;
            String label = "Row " + (i + 1) + " (" + text(item, "itemName") + ")";
            BigDecimal qty = number(item, "qty"), again = number(rows.get(i), "qty");
            if (qty == null || again == null || qty.compareTo(again) != 0) {
                item.putNull("qty");
                warnings.add(label + ": quantity was read as " + shown(qty) + " and as " + shown(again) + ", so it is left blank.");
            }
        }
    }

    private static String shown(BigDecimal value) { return value == null ? "blank" : value.stripTrailingZeros().toPlainString(); }

    /** Which second-reading row belongs to each item: by batch number, else by position when both lists are the same length. */
    private static int[] matchRows(List<ObjectNode> items, JsonNode rows) {
        int[] match = new int[items.size()];
        Set<Integer> used = new HashSet<>();
        for (int i = 0; i < match.length; i++) {
            match[i] = -1;
            String batch = code(text(items.get(i), "batchNo"));
            for (int r = 0; !batch.isEmpty() && r < rows.size() && match[i] < 0; r++)
                if (batch.equals(code(text(rows.get(r), "batchNo"))) && used.add(r)) match[i] = r;
        }
        if (rows.size() == match.length)
            for (int i = 0; i < match.length; i++) if (match[i] < 0 && used.add(i)) match[i] = i;
        return match;
    }

    /** Where the product rows start in the column reading (it may begin with a stray line). */
    private static int bestOffset(JsonNode rows, List<BigDecimal> column) {
        int best = 0, most = -1;
        for (int offset = 0; offset <= Math.max(0, column.size() - rows.size()); offset++) {
            int same = 0;
            for (int r = 0; r < rows.size() && r + offset < column.size(); r++) {
                BigDecimal a = money(rows.get(r).path("lastCell").asText("")), b = column.get(r + offset);
                if (a != null && b != null && a.compareTo(b) == 0) same++;
            }
            if (same > most) { most = same; best = offset; }
        }
        return best;
    }

    private static BigDecimal money(String printed) {
        String s = printed == null ? "" : printed.replaceAll("[,\\s]", "");
        return s.matches("\\d+(\\.\\d*)?|\\.\\d+") ? new BigDecimal(s.endsWith(".") ? s + "0" : s) : null;
    }

    private static String join(List<Integer> rows) {
        return rows.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(", "));
    }

    /** Digital PDF: a total, number or date that is not in the printed text was made up by the AI, so leave it blank. */
    static void keepOnlyPrinted(JsonNode bill, String printed) {
        String flat = printed.replace(",", "");
        Set<BigDecimal> numbers = new HashSet<>();
        Matcher m = FIRST_NUMBER.matcher(flat);
        while (m.find()) numbers.add(new BigDecimal(m.group()).stripTrailingZeros());
        for (JsonNode n : bill.path("items")) {
            BigDecimal amount = number(n, "lineAmount");
            if (amount != null && !numbers.contains(amount.stripTrailingZeros())) ((ObjectNode) n).putNull("lineAmount");
        }
        for (String field : new String[]{"invoiceNo", "invoiceDate"}) {
            String value = text(bill, field);
            if (value != null && !printed.contains(value)) ((ObjectNode) bill).putNull(field);
        }
    }

    private static String code(String batch) {
        return batch == null ? "" : batch.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    static boolean isPdf(String name) { return "pdf".equals(extension(name)); }

    static boolean isImage(String name) { return IMAGE_TYPES.contains(extension(name)); }

    private static String extension(String name) {
        return name == null || !name.contains(".") ? "" : name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    }

    private JsonNode readText(String text, Set<String> warnings) {
        if (text.length() > BillAiExtractor.MAX_TEXT)
            warnings.add("This invoice is long and only its first part was read. Check for missing rows at the end.");
        return ai.extract(text);
    }

    static SupplierPdfInvoice toInvoice(JsonNode bill, Set<String> warnings, int pages) {
        List<SupplierPdfLine> lines = new ArrayList<>();
        int row = 0, missingAmount = 0;
        for (JsonNode n : bill.path("items")) {
            row++;
            String item = text(n, "itemName");
            // "Item Description | Old MRP" columns: the old MRP is not part of the medicine name
            if (item != null) item = item.replaceAll("\\s*\\|\\s*[\\d.,]*$", "").trim();
            String label = "Row " + row + " (" + item + ")";
            BigDecimal amount = number(n, "lineAmount");
            if (amount == null) missingAmount++;
            String expiryRaw = text(n, "expiryDate");
            LocalDate expiry = expiry(expiryRaw);
            if (expiryRaw != null && expiry == null)
                warnings.add(label + ": expiry \"" + expiryRaw + "\" could not be understood. Enter it manually.");
            BigDecimal qtyValue = number(n, "qty");
            Integer qty = null;
            if (qtyValue != null && qtyValue.stripTrailingZeros().scale() <= 0 && qtyValue.signum() >= 0
                    && qtyValue.compareTo(BigDecimal.valueOf(1_000_000)) < 0) qty = qtyValue.intValue();
            String qtyRaw = text(n, "qty");
            if (qtyRaw != null && (qty == null || !PLAIN_NUMBER.matcher(qtyRaw.replace(",", "")).matches()))
                warnings.add(label + ": quantity is printed as \"" + qtyRaw + "\". Check the Qty value.");
            BigDecimal free = number(n, "freeQty");
            if (free != null && free.signum() > 0)
                warnings.add(label + " has " + free.stripTrailingZeros().toPlainString()
                        + " free unit(s) on the invoice; free quantity is not imported yet.");
            String hsn = text(n, "hsn");
            hsn = hsn == null ? null : hsn.replaceAll("[^0-9]", "");
            lines.add(new SupplierPdfLine(item, qty, text(n, "batchNo"), expiry, number(n, "mrp"),
                    number(n, "sellRate"), hsn == null || hsn.isEmpty() ? null : hsn, amount));
        }
        if (lines.isEmpty()) warnings.add("No item rows could be read from this invoice. Try a clearer scan.");
        if (missingAmount > 0)
            warnings.add(missingAmount + " row(s) have no Total Amount. Enter them from the invoice.");
        LocalDate invoiceDate = parseDate(text(bill, "invoiceDate"));
        LocalDate today = LocalDate.now(InventoryService.IST);
        if (invoiceDate != null && (invoiceDate.isAfter(today.plusDays(1)) || invoiceDate.isBefore(today.minusYears(1)))) {
            warnings.add("Invoice date was read as " + invoiceDate + ", which does not look right, so it is left blank. Enter it from the invoice.");
            invoiceDate = null;
        }
        warnings.add("Read by local AI (Ollama) from " + pages + " page(s). Verify every value against the original invoice.");
        return new SupplierPdfInvoice(text(bill, "invoiceNo"),
                invoiceDate,
                List.copyOf(lines), List.copyOf(warnings), false, true);
    }

    /** 06/28, 30-06-2028 and JUN-28 style expiry; a month without a day means its last day. */
    static LocalDate expiry(String raw) {
        if (raw == null) return null;
        Matcher m = MONTH_NAME.matcher(raw.trim().toUpperCase(Locale.ROOT));
        if (m.matches() && MONTHS.contains(m.group(1))) {
            int year = Integer.parseInt(m.group(2));
            return YearMonth.of(year < 100 ? year + 2000 : year, MONTHS.indexOf(m.group(1)) + 1).atEndOfMonth();
        }
        Matcher my = MONTH_YEAR.matcher(raw.trim());
        if (!my.matches()) return parseDate(raw);
        int month = Integer.parseInt(my.group(1)), year = Integer.parseInt(my.group(2));
        if (month < 1 || month > 12) return null;
        return YearMonth.of(year < 100 ? year + 2000 : year, month).atEndOfMonth();
    }

    static LocalDate parseDate(String raw) {
        if (raw == null) return null;
        for (DateTimeFormatter f : DATE_FORMATS) {
            try { return LocalDate.parse(raw.trim(), f); } catch (DateTimeParseException ignored) { /* try the next format */ }
        }
        return null;
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.path(field);
        if (v.isMissingNode() || v.isNull()) return null;
        String s = v.asText("").trim();
        return s.isEmpty() || "null".equalsIgnoreCase(s) ? null : s;
    }

    private static BigDecimal number(JsonNode n, String field) {
        String s = text(n, field);
        if (s == null) return null;
        Matcher m = FIRST_NUMBER.matcher(s.replace(",", ""));
        return m.find() ? new BigDecimal(m.group()) : null;
    }
}
