package com.pharmacy.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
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
import java.util.function.Supplier;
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
    /** 5/28, 05-2028, JUN-28: the way an expiry is printed; not 12-12-2026. */
    private static final Pattern MONTH_ONLY = Pattern.compile("\\s*(\\d{1,2}|[A-Za-z]{3,9})\\s*[/\\-. ]?\\s*(\\d{4}|\\d{2})\\s*");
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
                warnings.add("The bill reader is not complete, so this photo was read with less accuracy. Connect to the internet and run Install Zavetra Software again. Missing: "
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

    /** The supplier printed on the bill, or null when it cannot be told. Never stops an import. */
    SupplierCheck.Printed printedSupplier(MultipartFile file) {
        try {
            byte[] bytes = file.getBytes();
            String name = file.getOriginalFilename();
            boolean pdf = isPdf(name);
            String text = pdf ? reader.pdfTextLayer(bytes) : null;
            if (text != null) return new SupplierCheck.Printed(null, null, text);
            JsonNode seller = ai.readSeller(reader.pageImages(bytes, name, pdf ? "application/pdf" : "image/*", 1, 0, 0, 0.6, 0.35).get(0));
            String printed = text(seller, "sellerName");
            return printed == null ? null : new SupplierCheck.Printed(printed, text(seller, "sellerGstin"), null);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * The reading of the medoraAI bill package is the main result and its values are kept. The extra looks only add what that
     * package does not read (row totals, invoice number and date) and warn about differences.
     */
    private JsonNode readScan(byte[] bytes, String name, String type, Set<String> warnings) {
        int max = BillTextReader.MAX_PDF_PAGES;
        List<JsonNode> pages = new ArrayList<>();
        for (byte[] page : reader.straightPages(bytes, name, type, max)) pages.add(ai.extractFromImage(page));
        List<BillTextReader.TableImages> tables = reader.tableImages(bytes, name, type, max);
        for (int i = 0; i < pages.size(); i++) {
            // each check stands alone: when one fails, the values already read are kept
            BillTextReader.TableImages table = tables.get(i);
            JsonNode items = pages.get(i).path("items");
            JsonNode rows = check(() -> ai.readRowAmounts(table.rows()).path("rows"));
            JsonNode column = check(() -> ai.readLastColumn(table.lastColumn()).path("column"));
            JsonNode quantities = check(() -> ai.readQuantities(table.left()).path("rows"));
            if (!alignRows(items, quantities, rows, warnings)) dropRepeatedRows(items, rows, warnings);
            chooseQuantities(items, quantities, rows, warnings);
            JsonNode gst = check(() -> ai.readGstRates(table.rows()).path("gstRates"));
            if (gstRates(gst).isEmpty()) gst = check(() -> ai.readGstRates(table.lastColumn()).path("gstRates"));
            if (gstRates(gst).size() > 1) gst = check(() -> ai.readGst(table.rows()).path("gst"));
            if (gstRates(gst).isEmpty()) gst = check(() -> ai.readGst(table.lastColumn()).path("gst"));
            addPackFreeAndGst(items, quantities, gst, warnings);
            int page = i;
            JsonNode middle = differs(items, rows)
                    ? check(() -> ai.readMiddle(reader.middleImage(bytes, name, type, max, page)).path("middle")) : MissingNode.getInstance();
            confirmRows(items, rows, column, middle, warnings);
        }
        JsonNode merged = BillNormaliser.mergePages(pages);
        if (!totalFits(merged)) {
            byte[] bottom = reader.pageImages(bytes, name, type, max, 0.35, 0.5, 1, 1).get(pages.size() - 1);
            BigDecimal again = money(text(check(() -> ai.readBillTotal(bottom)), "billTotal"));
            if (again != null) {
                JsonNode other = merged.deepCopy();
                ((ObjectNode) other).put("invoiceTotal", again.toPlainString());
                if (totalFits(other) || gap(other) < gap(merged)) merged = other;
            }
        }
        try {
            // top of the first page only, so lists of older bills are not mistaken for this invoice
            byte[] top = reader.pageImages(bytes, name, type, 1, 0, 0, 1, 0.40).get(0);
            JsonNode header = ai.readHeader(top);
            String number = text(header, "invoiceNo");
            if (number != null && number.matches("[\\[(]?\\d{3,6}[\\])]?")) {
                JsonNode again = check(() -> ai.readHeaderAgain(reader.pageImages(bytes, name, type, 1, 0.5, 0, 1, 0.35).get(0)));
                if (text(again, "invoiceNo") != null) ((ObjectNode) header).put("invoiceNo", text(again, "invoiceNo"));
                if (parseDate(text(header, "invoiceDate")) == null && text(again, "invoiceDate") != null)
                    ((ObjectNode) header).put("invoiceDate", text(again, "invoiceDate"));
            }
            ((ObjectNode) merged).put("invoiceNo", text(header, "invoiceNo"));
            ((ObjectNode) merged).put("invoiceDate", text(header, "invoiceDate"));
        } catch (BillExtractionException e) {
            warnings.add("Invoice number and date could not be read. Enter them from the invoice.");
        }
        return merged;
    }

    private static JsonNode check(Supplier<JsonNode> reading) {
        try {
            return reading.get();
        } catch (BillExtractionException e) {
            return MissingNode.getInstance();
        }
    }

    /**
     * Compares up to three readings of every printed row total: the full page, the row, and the total column alone.
     * Two equal readings are accepted. A single reading is shown with a warning if it fits the row, otherwise it stays blank.
     * Quantity x rate is only used to reject a value from another column; it is never shown as the total.
     */
    static void confirmRows(JsonNode items, JsonNode rows, JsonNode column, JsonNode middle, Set<String> warnings) {
        List<ObjectNode> list = new ArrayList<>();
        for (JsonNode n : items) if (n instanceof ObjectNode item) list.add(item);
        int[] match = matchRows(list, rows);
        List<BigDecimal> printed = new ArrayList<>();
        for (JsonNode c : column) printed.add(money(c.asText("")));
        int offset = bestOffset(rows, printed);
        int[] thirdRow = matchRows(list, middle);
        List<Integer> once = new ArrayList<>(), odd = new ArrayList<>(), cut = new ArrayList<>();
        boolean cents = false;
        for (JsonNode r : rows) if (r.path("lineTotal").asText("").trim().matches(".*\\.\\d{2}")) cents = true;
        for (int i = 0; i < list.size(); i++) {
            ObjectNode item = list.get(i);
            String label = "Row " + (i + 1) + " (" + text(item, "itemName") + ")";
            JsonNode row = match[i] < 0 ? MissingNode.getInstance() : rows.get(match[i]);

            JsonNode firstNode = BillNormaliser.lineAmount(item);
            String cell = text(row, "lineTotal");
            BigDecimal first = firstNode == null ? null : notCode(money(firstNode.asText("")), item);
            BigDecimal second = notCode(money(cell), item);
            int at = match[i] + offset;
            BigDecimal third = match[i] >= 0 && at >= 0 && at < printed.size() ? notCode(printed.get(at), item) : null;
            BigDecimal agreed = same(second, third) || same(second, first) ? second : same(first, third) ? third : null;
            BigDecimal shown = agreed;
            if (agreed == null) {
                for (BigDecimal v : new BigDecimal[]{second, third, first})
                    if (shown == null && v != null && fitsRow(v, item)) shown = v;
                if (shown != null) once.add(i + 1);
                else if (second != null) { shown = second; odd.add(i + 1); } // the quantity may be the wrong one
            } else if (!fitsRow(agreed, item)) odd.add(i + 1);
            if (shown == null) item.putNull("lineAmount");
            else {
                item.put("lineAmount", shown.toPlainString());
                if (same(shown, second) && (cell.matches(".*\\.\\d?") || (cents && !cell.contains(".")))) cut.add(i + 1);
            }

            String batch = withoutPack(text(item, "batchNo")), again = withoutPack(text(row, "batchNo"));
            if (batch != null) item.put("batchNo", batch);
            if (match[i] < 0) continue;
            JsonNode vote = thirdRow[i] < 0 ? MissingNode.getInstance() : middle.get(thirdRow[i]);
            if (batch != null && again != null && !code(batch).equals(code(again))) {
                // the enlarged look is right more often, unless its batch belongs to another row
                boolean taken = list.stream().anyMatch(o -> o != item && code(again).equals(code(withoutPack(text(o, "batchNo")))));
                boolean firstWins = code(batch).equals(code(withoutPack(text(vote, "batchNo"))));
                if (code(again).length() >= 4 && !taken && !firstWins) item.put("batchNo", again);
                warnings.add(label + ": batch was read as " + batch + " and as " + again + "; " + text(item, "batchNo") + " is filled in. Check it on the invoice.");
            } else if (batch == null && again != null) item.put("batchNo", again);
            String hsn = text(item, "hsn"), hsnAgain = text(row, "hsn");
            if (hsnAgain != null && !code(hsnAgain).equals(code(hsn)) && hsnAgain.matches("\\d{4}|\\d{6}|\\d{8}")) {
                item.put("hsn", hsnAgain);
                if (hsn != null)
                    warnings.add(label + ": HSN was read as " + hsn + " and as " + hsnAgain + "; " + hsnAgain + " is filled in. Check it on the invoice.");
            }
            useEnlarged(item, "sellRate", money(text(row, "rate")), shown, label, "S.Rate", warnings);
            BigDecimal mrpVote = money(text(vote, "mrp"));
            if (mrpVote == null || !same(mrpVote, number(item, "mrp")))
                useEnlarged(item, "mrp", money(text(row, "mrp")), null, label, "MRP", warnings);
            else if (money(text(row, "mrp")) != null && !same(mrpVote, money(text(row, "mrp"))))
                warnings.add(label + ": MRP was read as " + shown(mrpVote) + " and as " + shown(money(text(row, "mrp"))) + "; " + shown(mrpVote) + " is filled in. Check it on the invoice.");
            LocalDate expiry = expiry(text(item, "expiryDate")), secondExpiry = expiry(text(row, "expiry"));
            LocalDate thirdExpiry = expiry(text(vote, "expiry"));
            boolean emptyCell = vote.has("expiry") && text(vote, "expiry") == null && text(vote, "batchNo") != null;
            if (expiry != null && emptyCell) {
                item.putNull("expiryDate");
                warnings.add(label + ": no expiry was found in this row on a closer look, so it is left blank. Enter it if it is printed.");
            } else if (expiry != null && !expiry.equals(secondExpiry) && thirdExpiry != null
                    && (thirdExpiry.equals(expiry) || thirdExpiry.equals(secondExpiry))) {
                warnings.add(label + ": expiry was read as " + text(item, "expiryDate") + " and as " + text(row, "expiry") + "; "
                        + text(vote, "expiry") + " is filled in after a third look. Check it on the invoice.");
                item.put("expiryDate", text(vote, "expiry"));
            } else if (expiry != null && !expiry.equals(secondExpiry)) {
                if (!middle.isMissingNode() || secondExpiry == null || !MONTH_ONLY.matcher(text(item, "expiryDate")).matches()) {
                    // no two readings agree, the cell is empty on the second look, or the first reading is a full date such as a bill date from another line
                    item.putNull("expiryDate");
                    warnings.add(label + ": expiry could not be confirmed, so it is left blank. Enter it if it is printed.");
                } else {
                    warnings.add(label + ": expiry was read as " + text(item, "expiryDate") + " and as " + text(row, "expiry") + "; the second is filled in. Check it on the invoice.");
                    item.put("expiryDate", text(row, "expiry"));
                }
            }
        }
        if (!once.isEmpty())
            warnings.add("Total Amount could not be double-checked, row(s) " + join(once) + ". Compare it with the invoice.");
        if (!odd.isEmpty())
            warnings.add("Qty, rate and Total Amount do not fit together, row(s) " + join(odd) + ". Check all three on the invoice.");
        if (!cut.isEmpty())
            warnings.add("Total Amount looks cut off at the edge of the scan, row(s) " + join(cut) + ". Check it on the paper invoice.");
    }

    /** True when batch, expiry or MRP were read differently, or every row has one expiry (often copied into empty cells). */
    private static boolean differs(JsonNode items, JsonNode rows) {
        List<ObjectNode> list = new ArrayList<>();
        for (JsonNode n : items) if (n instanceof ObjectNode item) list.add(item);
        int[] match = matchRows(list, rows);
        Set<LocalDate> expiries = new HashSet<>();
        for (int i = 0; i < match.length; i++) {
            JsonNode item = list.get(i);
            LocalDate expiry = expiry(text(item, "expiryDate"));
            expiries.add(expiry);
            if (match[i] < 0) continue;
            JsonNode row = rows.get(match[i]);
            BigDecimal mrp = money(text(row, "mrp"));
            if (!code(withoutPack(text(item, "batchNo"))).equals(code(withoutPack(text(row, "batchNo"))))
                    || !java.util.Objects.equals(expiry, expiry(text(row, "expiry")))
                    || (mrp != null && !same(mrp, number(item, "mrp")))) return true;
        }
        return list.size() > 1 && expiries.size() == 1 && !expiries.contains(null);
    }

    /**
     * When the left look (names, quantities) and the right look (batch to total) found the same number of rows, that is the table:
     * extra rows of the first reading are left out, missing ones are added, and a name that slipped to another batch is put back.
     */
    static boolean alignRows(JsonNode items, JsonNode left, JsonNode rows, Set<String> warnings) {
        if (rows.isEmpty() || left.size() != rows.size()) return false;
        List<ObjectNode> list = new ArrayList<>();
        for (JsonNode n : items) if (n instanceof ObjectNode item) list.add(item);
        int[] match = matchRows(list, rows);
        long matched = java.util.Arrays.stream(match).filter(m -> m >= 0).count();
        if (list.size() != items.size() || matched * 3 < rows.size() * 2L) return false; // the looks do not describe the same table
        ObjectNode[] table = new ObjectNode[rows.size()];
        for (int i = 0; i < match.length; i++) {
            if (match[i] >= 0) table[match[i]] = list.get(i);
            else warnings.add(text(list.get(i), "itemName") + " (batch " + text(list.get(i), "batchNo")
                    + ") was not found on a closer look and is left out. Compare the number of rows with the invoice.");
        }
        com.fasterxml.jackson.databind.node.ArrayNode out = (com.fasterxml.jackson.databind.node.ArrayNode) items;
        out.removeAll();
        for (int r = 0; r < table.length; r++) {
            String name = text(left.get(r), "itemName");
            ObjectNode item = table[r];
            if (item == null) {
                if (name == null) continue;
                item = out.objectNode();
                item.put("itemName", name);
                JsonNode row = rows.get(r);
                item.put("qty", text(left.get(r), "qty"));
                item.put("freeQty", text(left.get(r), "freeQty"));
                item.put("batchNo", text(row, "batchNo"));
                item.put("expiryDate", text(row, "expiry"));
                item.put("hsn", text(row, "hsn"));
                item.put("mrp", text(row, "mrp"));
                item.put("sellRate", text(row, "rate"));
                warnings.add("Row " + (r + 1) + " (" + name + ") was missed at first and added on a closer look. Check the whole row on the invoice.");
            } else if (name != null && !alike(text(item, "itemName"), name)) {
                warnings.add("Row " + (r + 1) + ": item name was read as " + text(item, "itemName") + " and as " + name + "; " + name + " is filled in. Check it on the invoice.");
                item.put("itemName", name);
            }
            out.add(item);
        }
        return true;
    }

    /** Same product name, allowing a few misread letters and a pack size at the end. */
    static boolean alike(String a, String b) {
        String x = plainName(a), y = plainName(b);
        if (x.isEmpty() || y.isEmpty()) return false;
        int shorter = Math.min(x.length(), y.length());
        if (x.length() - shorter > 6 || y.length() - shorter > 6) return false;
        int[] last = new int[shorter + 1];
        String s = x.length() <= y.length() ? x : y, t = (x.length() <= y.length() ? y : x).substring(0, shorter);
        for (int j = 0; j <= shorter; j++) last[j] = j;
        for (int i = 1; i <= shorter; i++) {
            int[] now = new int[shorter + 1];
            now[0] = i;
            for (int j = 1; j <= shorter; j++)
                now[j] = Math.min(Math.min(now[j - 1], last[j]) + 1, last[j - 1] + (s.charAt(i - 1) == t.charAt(j - 1) ? 0 : 1));
            last = now;
        }
        // digits are the strength (GP 1 / GP 2), so they must be the same
        return last[shorter] <= shorter * 0.3 && s.replaceAll("\\D", "").equals(t.replaceAll("\\D", ""));
    }

    private static String plainName(String name) {
        return name == null ? "" : code(name.replaceAll("\\s*\\|\\s*[\\d.,]*$", ""));
    }

    /** The first reading sometimes repeats a product; the enlarged look has the row once. */
    static void dropRepeatedRows(JsonNode items, JsonNode rows, Set<String> warnings) {
        if (rows.isEmpty() || items.size() <= rows.size()) return;
        List<ObjectNode> list = new ArrayList<>();
        for (JsonNode n : items) if (n instanceof ObjectNode item) list.add(item);
        if (list.size() != items.size()) return;
        int[] match = matchRows(list, rows);
        for (int i = list.size() - 1; i >= 0; i--) {
            if (match[i] >= 0) continue;
            String batch = code(text(list.get(i), "batchNo")), name = text(list.get(i), "itemName");
            for (int o = 0; o < list.size(); o++)
                if (match[o] >= 0 && !batch.isEmpty() && batch.equals(code(text(list.get(o), "batchNo")))
                        && java.util.Objects.equals(name, text(list.get(o), "itemName"))) {
                    ((com.fasterxml.jackson.databind.node.ArrayNode) items).remove(i);
                    warnings.add(name + " (batch " + text(list.get(o), "batchNo") + ") was read twice and is listed once. Check it on the invoice.");
                    break;
                }
        }
    }

    /** Difference between the bill total and the rows read, as a share of the rows; missing rows are estimated. */
    private static double gap(JsonNode bill) {
        BigDecimal total = number(bill, "invoiceTotal");
        double sum = 0;
        int found = 0;
        for (JsonNode item : bill.path("items")) {
            BigDecimal amount = number(item, "lineAmount");
            if (amount != null) { sum += amount.doubleValue(); found++; }
        }
        if (total == null || total.signum() <= 0) return Double.MAX_VALUE;
        return sum <= 0 ? 0 : Math.abs(total.doubleValue() / (sum * bill.path("items").size() / found) - 1);
    }

    /** Row totals include GST on some bills (then they add up to the bill total) and exclude it on others (5 to 28 % less). */
    private static boolean totalFits(JsonNode bill) {
        double gap = gap(bill);
        BigDecimal total = number(bill, "invoiceTotal");
        return total != null && (gap * total.doubleValue() <= 1 || (gap >= 0.02 && gap <= 0.35));
    }

    private static boolean same(BigDecimal a, BigDecimal b) { return a != null && b != null && a.compareTo(b) == 0; }

    /** MRP and rate: the enlarged look wins when the two differ, unless only the first reading fits the row total. */
    private static void useEnlarged(ObjectNode item, String field, BigDecimal again, BigDecimal total, String label, String title, Set<String> warnings) {
        BigDecimal first = number(item, field), rate = number(item, "sellRate");
        if (again == null || again.signum() <= 0 || same(first, again)) return;
        if ("mrp".equals(field) && rate != null && again.compareTo(rate) < 0) return;
        ObjectNode other = item.deepCopy();
        other.put(field, again);
        boolean keep = first != null && total != null && closeness(total, item) < closeness(total, other);
        if (!keep) item.put(field, again);
        if (first != null)
            warnings.add(label + ": " + title + " was read as " + shown(first) + " and as " + shown(again) + "; " + shown(number(item, field)) + " is filled in. Check it on the invoice.");
    }

    private static double closeness(BigDecimal total, JsonNode item) {
        BigDecimal qty = number(item, "qty"), rate = number(item, "sellRate");
        return qty == null || rate == null || qty.signum() <= 0 || rate.signum() <= 0 ? 9
                : Math.abs(total.doubleValue() / qty.multiply(rate).doubleValue() - 1);
    }

    /** Drops an HSN code that was read from the column beside the total. */
    private static BigDecimal notCode(BigDecimal value, JsonNode item) {
        if (value == null || value.signum() == 0) return value;
        String digits = value.toPlainString();
        return digits.matches("\\d{8,}") || digits.equals(code(text(item, "hsn"))) ? null : value;
    }

    /** True when the value can be this row's total after discount and tax (or when quantity or rate is unknown). */
    private static boolean fitsRow(BigDecimal value, JsonNode item) {
        BigDecimal qty = number(item, "qty"), rate = number(item, "sellRate");
        if (qty == null || rate == null || qty.signum() <= 0 || rate.signum() <= 0) return true;
        double ratio = value.doubleValue() / qty.multiply(rate).doubleValue();
        return ratio >= 0.5 && ratio <= 1.35;
    }

    private static final Pattern PACK_BEFORE_BATCH = Pattern.compile(
            "^(?:\\d{1,3}(?:\\s*[xX*]\\s*\\d{1,3})?(?:\\s*['`*]?\\s*S)?|\\d+(?:\\.\\d+)?\\s*(?:ML|LTR|GMS?|MG|KG)|VIAL|AMP|BOTTLE|TUBE)\\s+(?=\\S*\\d)(\\S{4,}.*)$",
            Pattern.CASE_INSENSITIVE);

    /** "10 DXLF26078" and "100ML ML01426": the pack column was read together with the batch. */
    static String withoutPack(String batch) {
        if (batch == null) return null;
        Matcher m = PACK_BEFORE_BATCH.matcher(batch.trim());
        return m.matches() ? m.group(1) : batch;
    }

    /**
     * Quantity decides the stock. The first reading is kept, as in Medora AI, unless the printed row total only fits the second
     * one (the free quantity beside it is sometimes read as the quantity). Every difference is pointed out.
     */
    static void chooseQuantities(JsonNode items, JsonNode quantities, JsonNode rows, Set<String> warnings) {
        if (items.isEmpty()) return;
        if (quantities.size() != items.size()) {
            warnings.add("Quantities could not be double-checked on this scan. Compare every Qty with the invoice.");
            return;
        }
        List<ObjectNode> list = new ArrayList<>();
        for (JsonNode n : items) if (n instanceof ObjectNode item) list.add(item);
        if (list.size() != items.size()) return;
        int[] match = matchRows(list, rows);
        for (int i = 0; i < list.size(); i++) {
            ObjectNode item = list.get(i);
            BigDecimal qty = number(item, "qty"), again = number(quantities.get(i), "qty");
            if (same(qty, again)) continue;
            if (again != null && again.signum() > 0) {
                BigDecimal total = match[i] < 0 ? null : notCode(money(text(rows.get(match[i]), "lineTotal")), item);
                ObjectNode other = item.deepCopy();
                other.put("qty", again);
                if (qty == null || (total != null && !fitsRow(total, item) && fitsRow(total, other))) item.put("qty", again);
            }
            warnings.add("Row " + (i + 1) + " (" + text(item, "itemName") + "): quantity was read as " + shown(qty) + " and as "
                    + shown(again) + "; " + shown(number(item, "qty")) + " is filled in. Check it on the invoice.");
        }
    }

    /** What only the pharmacy import needs to put the bill into stock: pack size, free quantity and GST rate. */
    static void addPackFreeAndGst(JsonNode items, JsonNode left, JsonNode gst, Set<String> warnings) {
        Set<String> rates = gstRates(gst);
        for (int i = 0; i < items.size(); i++) {
            if (!(items.get(i) instanceof ObjectNode item)) continue;
            BigDecimal rate = rates.size() > 1 && gst.size() == items.size() ? gstRate(gst.get(i).asText("")) : null;
            if (rate == null && rates.size() == 1) rate = new BigDecimal(rates.iterator().next());
            if (rate != null) item.put("gst", rate.toPlainString());
            if (left.size() != items.size()) continue;
            if (text(left.get(i), "pack") != null) item.put("pack", text(left.get(i), "pack"));
            BigDecimal free = number(item, "freeQty"), again = number(left.get(i), "freeQty");
            BigDecimal first = free == null ? BigDecimal.ZERO : free, second = again == null ? BigDecimal.ZERO : again;
            if (same(first, second)) continue;
            // the enlarged look is right more often; a pack size read as free quantity is not accepted
            if (!second.toPlainString().equals(text(left.get(i), "pack"))) item.put("freeQty", second);
            warnings.add("Row " + (i + 1) + " (" + text(item, "itemName") + "): free quantity was read as " + shown(first) + " and as "
                    + shown(second) + "; " + shown(number(item, "freeQty")) + " is filled in. Check it on the invoice.");
        }
    }

    private static Set<String> gstRates(JsonNode gst) {
        Set<String> rates = new LinkedHashSet<>();
        for (JsonNode rate : gst) if (gstRate(rate.asText("")) != null) rates.add(gstRate(rate.asText("")).toPlainString());
        return rates;
    }

    /** "5", "5%", "2.5 2.5" (SGST and CGST) and a lone half such as "2.5" as one Indian GST rate, or null. */
    static BigDecimal gstRate(String printed) {
        Matcher m = FIRST_NUMBER.matcher(printed == null ? "" : printed);
        BigDecimal sum = BigDecimal.ZERO;
        boolean any = false;
        while (m.find()) { sum = sum.add(new BigDecimal(m.group())); any = true; }
        // 2.5, 6, 9 and 14 are never full GST rates, only the SGST or CGST half
        if (Set.of("2.5", "6", "9", "14").contains(sum.stripTrailingZeros().toPlainString())) sum = sum.add(sum);
        String rate = sum.stripTrailingZeros().toPlainString();
        return any && Set.of("0", "5", "12", "18", "28", "40").contains(rate) ? new BigDecimal(rate) : null;
    }

    /**
     * Loose units in one sold pack: 10 and 15'S as printed, 10X20 = strips of 20, liquids, creams and vials = 1.
     * Null when unknown, or for a big box such as 100'S where the quantity may count single pieces.
     */
    static Integer unitsPerPack(String pack) {
        String p = pack == null ? "" : pack.toUpperCase(Locale.ROOT).replaceAll("[\\s'`*’.]+$", "").trim();
        if (p.isEmpty()) return null;
        if (p.matches(".*\\d\\s*(ML|LTR|L|GMS?|G|MG|KG|MCG)\\b.*") || p.matches("(1\\s*)?(VIAL|AMP|AMPOULE|BOTTLE|BOT|TUBE|PCS?|NOS?|KIT|INJ|UNIT|SACHET|JAR)S?")) return 1;
        Matcher m = Pattern.compile("^(?:\\d{1,3}\\s*[X*]\\s*)?(\\d{1,3})(?:\\s*['`*’]?\\s*(?:S|TABS?|CAPS?|T|C))?$").matcher(p);
        if (!m.matches()) return null;
        int units = Integer.parseInt(m.group(1));
        return units < 1 || units >= 50 ? null : units;
    }

    private static String printedPack(String pack) {
        if (pack == null || pack.isBlank()) return null;
        String p = pack.trim().replaceAll("\\s+", " ");
        return p.length() > 40 ? p.substring(0, 40) : p;
    }

    private static String shown(BigDecimal value) { return value == null ? "blank" : value.stripTrailingZeros().toPlainString(); }

    /** Which second-reading row belongs to each item: the best top-to-bottom pairing by batch, HSN and expiry. */
    private static int[] matchRows(List<ObjectNode> items, JsonNode rows) {
        int n = items.size(), m = rows.size();
        int[] match = new int[n];
        java.util.Arrays.fill(match, -1);
        int[][] score = new int[n + 1][m + 1], best = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--)
            for (int r = m - 1; r >= 0; r--) {
                score[i][r] = likeness(items.get(i), rows.get(r)) + (n == m && i == r ? 1 : 0);
                best[i][r] = Math.max(Math.max(best[i + 1][r], best[i][r + 1]),
                        score[i][r] > 0 ? score[i][r] + best[i + 1][r + 1] : 0);
            }
        for (int i = 0, r = 0; i < n && r < m; ) {
            if (score[i][r] > 0 && best[i][r] == score[i][r] + best[i + 1][r + 1]) match[i++] = r++;
            else if (best[i][r] == best[i + 1][r]) i++;
            else r++;
        }
        return match;
    }

    private static int likeness(JsonNode item, JsonNode row) {
        String a = code(withoutPack(text(item, "batchNo"))), b = code(withoutPack(text(row, "batchNo")));
        if (!a.isEmpty() && a.equals(b)) return 20;
        int score = 0;
        if (Math.min(a.length(), b.length()) >= 4 && (a.endsWith(b) || b.endsWith(a) || oneOrTwoLettersOff(a, b))) score += 10;
        LocalDate expiry = expiry(text(item, "expiryDate"));
        boolean sameExpiry = expiry != null && expiry.equals(expiry(text(row, "expiry")));
        String hsn = code(text(item, "hsn"));
        boolean sameHsn = !hsn.isEmpty() && hsn.equals(code(text(row, "hsn")));
        if (sameExpiry && sameHsn) score += 4; // many rows share one of them, so one alone proves nothing
        return score;
    }

    private static boolean oneOrTwoLettersOff(String a, String b) {
        if (a.length() != b.length() || a.length() < 5) return false;
        int off = 0;
        for (int i = 0; i < a.length(); i++) if (a.charAt(i) != b.charAt(i)) off++;
        return off <= 2;
    }

    /** Where the product rows start in the column reading (it may begin with a stray line). */
    private static int bestOffset(JsonNode rows, List<BigDecimal> column) {
        int best = 0, most = -1;
        for (int offset = 0; offset <= Math.max(0, column.size() - rows.size()); offset++) {
            int same = 0;
            for (int r = 0; r < rows.size() && r + offset < column.size(); r++) {
                BigDecimal a = money(rows.get(r).path("lineTotal").asText("")), b = column.get(r + offset);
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
        BigDecimal total = number(bill, "invoiceTotal");
        if (total != null && !numbers.contains(total.stripTrailingZeros())) ((ObjectNode) bill).putNull("invoiceTotal");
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
            Integer freeQty = free == null || free.signum() < 0 || free.stripTrailingZeros().scale() > 0
                    || free.compareTo(BigDecimal.valueOf(1_000_000)) >= 0 ? null : free.intValue();
            Integer units = unitsPerPack(text(n, "pack"));
            if (units == null)
                warnings.add(label + ": the pack " + (text(n, "pack") == null ? "was not read" : "\"" + text(n, "pack") + "\" does not show how many pieces one Qty has")
                        + ". Enter the pieces in 1 pack (1 for a bottle, tube, vial or single piece).");
            String hsn = text(n, "hsn");
            hsn = hsn == null ? null : hsn.replaceAll("[^0-9]", "");
            lines.add(new SupplierPdfLine(item, qty, text(n, "batchNo"), expiry, number(n, "mrp"),
                    number(n, "sellRate"), hsn == null || hsn.isEmpty() ? null : hsn, amount,
                    freeQty, units, gstRate(text(n, "gst")), printedPack(text(n, "pack"))));
        }
        if (lines.isEmpty()) warnings.add("No item rows could be read from this invoice. Try a clearer scan.");
        // an empty expiry cell is sometimes filled with the expiry of another row
        if (lines.size() > 1 && lines.get(0).expiryDate() != null
                && lines.stream().allMatch(l -> lines.get(0).expiryDate().equals(l.expiryDate())))
            warnings.add("Every row has the same expiry. Check each one on the invoice; clear it where none is printed.");
        if (missingAmount > 0)
            warnings.add(missingAmount + " row(s) have no Total Amount. Enter them from the invoice.");
        BigDecimal grandTotal = grandTotal(bill, lines, warnings);
        LocalDate invoiceDate = parseDate(text(bill, "invoiceDate"));
        LocalDate today = LocalDate.now(InventoryService.IST);
        if (invoiceDate != null && (invoiceDate.isAfter(today.plusDays(1)) || invoiceDate.isBefore(today.minusYears(1)))) {
            warnings.add("Invoice date was read as " + invoiceDate + ", which does not look right, so it is left blank. Enter it from the invoice.");
            invoiceDate = null;
        }
        warnings.add("Read by local AI (Ollama) from " + pages + " page(s). Verify every value against the original invoice.");
        return new SupplierPdfInvoice(text(bill, "invoiceNo"),
                invoiceDate,
                List.copyOf(lines), List.copyOf(warnings), false, true, grandTotal);
    }

    /**
     * The bill total as read (the same value Medora AI shows). Bills also print the customer's old dues ("Total Bills 7, Total Amount
     * 20734.00", "Outs ... Bill Amt"), so a total that cannot belong to these rows is reported instead of filled in.
     */
    private static BigDecimal grandTotal(JsonNode bill, List<SupplierPdfLine> lines, Set<String> warnings) {
        BigDecimal total = number(bill, "invoiceTotal");
        if (total == null || total.signum() <= 0) {
            warnings.add("Grand Total could not be read. Enter it from the invoice.");
            return null;
        }
        double rows = 0;
        int found = 0;
        for (SupplierPdfLine line : lines)
            if (line.totalAmount() != null) { rows += line.totalAmount().doubleValue(); found++; }
        double ratio = found == 0 ? 1 : total.doubleValue() / (rows * lines.size() / found);
        if (ratio < (found == lines.size() ? 0.75 : 0.4) || ratio > (found == lines.size() ? 1.35 : 2.5)) {
            warnings.add("Grand Total was read as " + total.toPlainString() + ", which does not fit the row totals, so it is left blank. Enter it from the invoice.");
            return null;
        }
        if (found > 0 && found == lines.size() && Math.abs(ratio - 1) < 0.02 && Math.abs(total.doubleValue() - rows) > 1)
            warnings.add("The row totals add up to " + String.format(Locale.ROOT, "%.2f", rows) + ", but Grand Total was read as " + total.toPlainString()
                    + ". One of them may be misread or cut off at the edge of the scan. Check them on the paper invoice.");
        warnings.add("Grand Total was read as " + total.toPlainString() + ". Compare it with the invoice before saving.");
        return total;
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
