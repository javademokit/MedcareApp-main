package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.web.Dto.SupplierPdfFooter;
import com.pharmacy.web.Dto.SupplierPdfInvoice;
import com.pharmacy.web.Dto.SupplierPdfLine;
import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class AvenuesInvoiceOcrService {
    private static final long MAX_FILE_BYTES = 15L * 1024 * 1024;
    private static final int MAX_PAGES = 1;
    private static final Pattern MONEY = Pattern.compile("(?<!\\d)(\\d[\\d,]*(?:\\.\\d{1,2})?)(?!\\d)");
    private static final Pattern DATE = Pattern.compile(
            "(?i)(\\d{1,2}[-/]\\d{1,2}[-/]\\d{2,4}|\\d{1,2}[- ][A-Za-z]{3}[- ]\\d{4})");
    private static final Pattern EXPIRY = Pattern.compile("(?<!\\d)(\\d{1,2})\\s*[/.-]\\s*(\\d{2,4})(?!\\d)");
    private static final Pattern GSTIN = Pattern.compile("(?i)\\d{2}[A-Z]{5}\\d{4}[A-Z][A-Z0-9]Z[A-Z0-9]");
    private static final Pattern PAN = Pattern.compile("(?i)[A-Z]{5}\\d{4}[A-Z]");
    private static final Pattern DRUG_LICENCE = Pattern.compile("(?i)\\d{2}[A-Z]-[A-Z0-9-]{5,}");
    private static final Pattern EMAIL = Pattern.compile("(?i)[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}");
    private static final Pattern INVOICE_NO = Pattern.compile("(?i)\\b[A-Z]-\\d{2}-\\d{5,8}\\b");
    private static final Pattern REP_LABEL = Pattern.compile("(?i)\\bRep\\b");
    private static final Pattern SALESMAN_MOBILE_LABEL = Pattern.compile("(?i)\\bSman\\s*Mob\\s*\\.?");
    private static final Pattern ED_ORDER_LABEL = Pattern.compile("(?i)\\bED\\s*Order\\b");
    private final String tesseractCommand;

    public AvenuesInvoiceOcrService(
            @org.springframework.beans.factory.annotation.Value("${pharmacy.ocr.tesseract-command:tesseract}")
            String tesseractCommand) {
        this.tesseractCommand = tesseractCommand;
    }

    public SupplierPdfInvoice extract(MultipartFile upload) {
        if (upload == null || upload.isEmpty()) throw ApiException.bad("Choose a scanned supplier invoice PDF.");
        if (upload.getSize() > MAX_FILE_BYTES) throw ApiException.bad("PDF must be 15 MB or smaller.");
        String name = upload.getOriginalFilename();
        if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".pdf"))
            throw ApiException.bad("Only PDF invoices are supported in this import.");

        List<Word> words = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(upload.getBytes())) {
            if (document.getNumberOfPages() < 1 || document.getNumberOfPages() > MAX_PAGES)
                throw ApiException.bad("This fixed-format invoice import supports one-page PDFs.");
            var pageSize = document.getPage(0).getMediaBox();
            if (pageSize.getWidth() > 900 || pageSize.getHeight() > 900)
                throw ApiException.bad("Invoice PDF page dimensions are too large to process safely.");
            PDFRenderer renderer = new PDFRenderer(document);
            for (int page = 0; page < document.getNumberOfPages(); page++) {
                BufferedImage image = renderer.renderImageWithDPI(page, 300);
                Path imagePath = Files.createTempFile("avenues-invoice-", ".png");
                try {
                    javax.imageio.ImageIO.write(image, "png", imagePath.toFile());
                    if (page == 0) {
                        image = rotateIfReliable(image, imagePath);
                        javax.imageio.ImageIO.write(image, "png", imagePath.toFile());
                    }
                    String tsv = runTesseract(imagePath, "11", "tsv");
                    words.addAll(parseTsv(tsv, page * 10000));
                } finally {
                    Files.deleteIfExists(imagePath);
                }
            }
        } catch (ApiException exception) {
            throw exception;
        } catch (IOException exception) {
            throw ApiException.bad("Could not read the PDF. Check that it is a valid, unencrypted invoice.");
        }
        if (words.isEmpty()) throw ApiException.bad("No invoice text was detected. Use a clearer scanned PDF.");
        return parseInvoice(words, name);
    }

    SupplierPdfInvoice parseRecognizedText(String tsv) {
        return parseRecognizedText(tsv, null);
    }

    SupplierPdfInvoice parseRecognizedText(String tsv, String fileName) {
        return parseInvoice(parseTsv(tsv, 0), fileName);
    }

    private BufferedImage rotateIfReliable(BufferedImage image, Path imagePath) throws IOException {
        Path output = Files.createTempFile("avenues-orientation-", ".txt");
        try {
            runTesseractToFile(imagePath, output, "0");
            String result = Files.readString(output, StandardCharsets.UTF_8);
            Matcher orientation = Pattern.compile("Rotate:\\s*(\\d+)").matcher(result);
            Matcher confidence = Pattern.compile("Orientation confidence:\\s*([\\d.]+)").matcher(result);
            if (!orientation.find() || !confidence.find() || Double.parseDouble(confidence.group(1)) < 5)
                return image;
            int degrees = Integer.parseInt(orientation.group(1));
            if (degrees != 90 && degrees != 180 && degrees != 270) return image;
            int width = degrees % 180 == 0 ? image.getWidth() : image.getHeight();
            int height = degrees % 180 == 0 ? image.getHeight() : image.getWidth();
            BufferedImage rotated = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = rotated.createGraphics();
            AffineTransform transform = new AffineTransform();
            if (degrees == 90) {
                transform.translate(width, 0);
                transform.rotate(Math.PI / 2);
            } else if (degrees == 180) {
                transform.translate(width, height);
                transform.rotate(Math.PI);
            } else {
                transform.translate(0, height);
                transform.rotate(-Math.PI / 2);
            }
            graphics.drawImage(image, transform, null);
            graphics.dispose();
            return rotated;
        } finally {
            Files.deleteIfExists(output);
        }
    }

    private String runTesseract(Path image, String pageSegmentation, String outputFormat) throws IOException {
        Path output = Files.createTempFile("avenues-ocr-", ".txt");
        try {
            runTesseractToFile(image, output, pageSegmentation, outputFormat);
            return Files.readString(output, StandardCharsets.UTF_8);
        } finally {
            Files.deleteIfExists(output);
        }
    }

    private void runTesseractToFile(Path image, Path output, String pageSegmentation) throws IOException {
        runTesseractToFile(image, output, pageSegmentation, "txt");
    }

    private void runTesseractToFile(Path image, Path output, String pageSegmentation, String outputFormat)
            throws IOException {
        List<String> command = new ArrayList<>(List.of(tesseractCommand, image.toString(), "stdout",
                "--psm", pageSegmentation));
        if ("tsv".equals(outputFormat)) command.add("tsv");
        Path error = Files.createTempFile("avenues-ocr-error-", ".txt");
        try {
            Process process;
            try {
                process = new ProcessBuilder(command).redirectOutput(output.toFile())
                        .redirectError(error.toFile()).start();
            } catch (IOException exception) {
                throw ApiException.bad("Local OCR is unavailable. Install Tesseract and try again.");
            }
            boolean finished;
            try {
                finished = process.waitFor(60, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                process.destroyForcibly();
                throw new IOException("OCR interrupted", exception);
            }
            if (!finished) {
                process.destroyForcibly();
                throw ApiException.bad("Invoice OCR took too long. Try a smaller or clearer PDF.");
            }
            if (process.exitValue() != 0) {
                String detail = Files.readString(error, StandardCharsets.UTF_8).trim();
                if (detail.contains("not found") || detail.contains("No such file"))
                    throw ApiException.bad("Local OCR is unavailable. Install Tesseract and try again.");
                throw ApiException.bad("Invoice OCR failed. Check that Tesseract is installed and retry.");
            }
        } finally {
            Files.deleteIfExists(error);
        }
    }

    private SupplierPdfInvoice parseInvoice(List<Word> words, String fileName) {
        List<SupplierPdfLine> lines = parseLines(words);
        SupplierPdfFooter footer = parseFooter(words);
        String headerText = words.stream()
                .filter(word -> word.top() < 600 && word.left() > 1900)
                .sorted(Comparator.comparingInt(Word::top).thenComparingInt(Word::left))
                .map(Word::text).reduce((left, right) -> left + " " + right).orElse("");
        String invoiceNo = firstMatch(INVOICE_NO, List.of(normalizeSpacedDigits(headerText)));
        if (invoiceNo == null && fileName != null)
            invoiceNo = firstMatch(INVOICE_NO, List.of(fileName.replace('_', ' ').replace('.', ' ')));
        LocalDate invoiceDate = parseDateNearLabel(words, "date", 1900, 350, 520);
        LocalDate dueDate = parseDateNearLabel(words, "due", 1200, 350, 900);
        String customerCode = parseCustomerCode(words);
        String supplierName = parseSupplierName(words);
        String supplierGstin = parseSupplierGstin(words, supplierName);
        String supplierDrugLicenceNo = firstMatch(DRUG_LICENCE, words.stream()
                .filter(word -> word.left() >= 400 && word.left() < 1500 && word.top() >= 480 && word.top() <= 560)
                .map(Word::text).toList());
        String supplierPhone = words.stream()
                .filter(word -> word.left() >= 1600 && word.top() >= 390 && word.top() <= 455)
                .map(word -> word.text().replaceAll("\\D", ""))
                .filter(value -> value.matches("[6-9]\\d{9}")).findFirst().orElse(null);
        String supplierEmail = firstMatch(EMAIL, words.stream().map(Word::text).toList());
        String supplierAddress = join(words.stream()
                .filter(word -> word.left() >= 350 && word.left() < 1500
                        && word.top() >= 380 && word.top() <= 455).toList());
        String representativeValue = valueAfterHeaderLabel(words, REP_LABEL);
        Matcher representative = Pattern.compile("^\\s*(\\d{1,5})\\s*[-:]\\s*(.+)$")
                .matcher(representativeValue == null ? "" : representativeValue);
        String representativeCode = representative.find() ? representative.group(1) : null;
        String representativeName = representativeCode == null
                ? representativeValue : representative.group(2).trim();
        String salesmanMobile = digits(valueAfterHeaderLabel(words, SALESMAN_MOBILE_LABEL));
        if (salesmanMobile != null && !salesmanMobile.matches("\\d{10}")) salesmanMobile = null;
        String edOrderNo = digits(valueAfterHeaderLabel(words, ED_ORDER_LABEL));
        List<String> warnings = new ArrayList<>();
        if (lines.isEmpty()) warnings.add("No medicine rows could be identified. Add or correct rows before import.");
        if (invoiceNo == null) warnings.add("Invoice number needs manual review.");
        if (invoiceDate == null) warnings.add("Invoice date needs manual review.");
        if (dueDate == null) warnings.add("Due date needs manual review.");
        if (customerCode == null) warnings.add("Customer code needs manual review.");
        if (supplierGstin == null) warnings.add("Supplier GSTIN needs manual review.");
        if (supplierName == null) warnings.add("Supplier name needs manual review.");
        if (footer.invoiceAmount() == null) warnings.add("Invoice amount was not read; enter it from the bill.");
        warnings.add("Verify all header and footer values against the PDF; highlighted line fields have low OCR confidence.");
        return new SupplierPdfInvoice(invoiceNo, invoiceDate, dueDate, customerCode, supplierGstin, supplierName,
                supplierDrugLicenceNo, supplierPhone, supplierEmail, supplierAddress,
                lines, footer, warnings, false, representativeCode, representativeName,
                salesmanMobile, edOrderNo);
    }

    private static String parseSupplierName(List<Word> words) {
        boolean recognized = words.stream().filter(word -> word.left() < 1500 && word.top() < 450)
                .anyMatch(word -> word.text().toUpperCase(Locale.ROOT).contains("AVENUES"));
        return recognized ? "Avenues Pharma Distributors Private Limited" : null;
    }

    private static String parseSupplierGstin(List<Word> words, String supplierName) {
        List<String> gstWords = words.stream()
                .filter(word -> word.left() >= 1600 && word.top() >= 555 && word.top() <= 620)
                .map(Word::text).toList();
        String recognized = firstMatch(GSTIN, gstWords);
        if (recognized != null) return recognized;

        String pan = firstMatch(PAN, words.stream()
                .filter(word -> word.left() >= 1600 && word.top() >= 510 && word.top() <= 560)
                .map(Word::text).toList());
        if (pan == null || supplierName == null) return null;

        String header = words.stream()
                .filter(word -> word.left() >= 1600 && word.top() >= 555 && word.top() <= 620)
                .map(Word::text).reduce("", (left, right) -> left + right)
                .toUpperCase(Locale.ROOT);
        Matcher tail = Pattern.compile("([A-Z0-9])Z([A-Z0-9])").matcher(header);
        String entity = tail.find() ? tail.group(1) : "1";
        String stateCode = words.stream().map(Word::text).map(text ->
                        Pattern.compile("(?i)KARNATAKA[^0-9]*(\\d{2})").matcher(text))
                .filter(Matcher::find).map(matcher -> matcher.group(1)).findFirst().orElse("29");
        String body = stateCode + pan.toUpperCase(Locale.ROOT) + entity + "Z";
        String checksum = gstinChecksum(body);
        if (tail.find(0) && !tail.group(2).equals(checksum)) return null;
        return body + checksum;
    }

    private static String gstinChecksum(String body) {
        String alphabet = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        int total = 0;
        for (int index = 0; index < body.length(); index++) {
            int value = alphabet.indexOf(body.charAt(body.length() - 1 - index));
            int product = value * (index % 2 == 0 ? 2 : 1);
            total += product / 36 + product % 36;
        }
        return String.valueOf(alphabet.charAt((36 - total % 36) % 36));
    }

    private List<SupplierPdfLine> parseLines(List<Word> words) {
        List<Word> descriptions = words.stream()
                .filter(word -> word.top() >= 600 && word.top() < 1450)
                .filter(word -> word.left() >= 770 && word.left() < 1160)
                .filter(word -> word.text().matches("(?s).*[A-Za-z].*"))
                .sorted(Comparator.comparingInt(Word::top).thenComparingInt(Word::left)).toList();
        List<List<Word>> groups = new ArrayList<>();
        for (Word word : descriptions) {
            if (groups.isEmpty() || word.top() - groups.get(groups.size() - 1)
                    .stream().mapToInt(Word::top).max().orElse(word.top()) > 22) {
                groups.add(new ArrayList<>());
            }
            groups.get(groups.size() - 1).add(word);
        }
        List<Row> rows = groups.stream()
                .filter(group -> group.stream().map(Word::text).map(String::toLowerCase)
                        .noneMatch(text -> text.equals("description") || text.equals("item")))
                .map(group -> new Row(group, (int) Math.round(group.stream().mapToInt(Word::top).average().orElse(0))))
                .toList();
        List<SupplierPdfLine> result = new ArrayList<>();
        int lineNumber = 1;
        for (Row row : rows) {
            Map<String, WordValue> fields = new HashMap<>();
            fields.put("rackCode", rowValue(words, rows, row, 250, 410));
            fields.put("mfrCode", rowValue(words, rows, row, 410, 560));
            fields.put("qty", rowValue(words, rows, row, 560, 660));
            fields.put("freeQty", rowValue(words, rows, row, 660, 775));
            fields.put("supplierItemName", new WordValue(join(row.description()), averageConfidence(row.description())));
            fields.put("oldMrp", rowValue(words, rows, row, 1150, 1370));
            fields.put("pack", rowValue(words, rows, row, 1370, 1510));
            fields.put("batchNo", rowValue(words, rows, row, 1510, 1760));
            fields.put("expiryDate", rowValue(words, rows, row, 1760, 1900));
            fields.put("mrp", rowValue(words, rows, row, 1900, 2000));
            fields.put("hsnCode", rowValue(words, rows, row, 2000, 2150));
            fields.put("saleRate", rowValue(words, rows, row, 2150, 2300));
            fields.put("schemePercent", rowValue(words, rows, row, 2300, 2390));
            fields.put("discountPercent", rowValue(words, rows, row, 2390, 2540));
            fields.put("gstPercent", rowValue(words, rows, row, 2540, 2650));
            fields.put("gstAmount", rowValue(words, rows, row, 2650, 2790));
            fields.put("lineTotal", rowValue(words, rows, row, 2790, 3100));

            Map<String, Double> confidence = new HashMap<>();
            List<String> lowConfidence = new ArrayList<>();
            fields.forEach((key, value) -> {
                confidence.put(key, value.confidence());
                if (value.confidence() < 80 || value.text().isBlank()) lowConfidence.add(key);
            });
            result.add(new SupplierPdfLine(lineNumber++, cleanCode(fields.get("rackCode").text()),
                    cleanCode(fields.get("mfrCode").text()), parseInteger(fields.get("qty").text()),
                    parseInteger(fields.get("freeQty").text()), cleanName(fields.get("supplierItemName").text()),
                    parseMoney(fields.get("oldMrp").text()), cleanCode(fields.get("pack").text()),
                    cleanCode(fields.get("batchNo").text()), parseExpiry(fields.get("expiryDate").text()),
                    parseMoney(fields.get("mrp").text()), digits(fields.get("hsnCode").text()),
                    parseMoney(fields.get("saleRate").text()), parseMoney(fields.get("schemePercent").text()),
                    parseMoney(fields.get("discountPercent").text()), parseMoney(fields.get("gstPercent").text()),
                    parseMoney(fields.get("gstAmount").text()), parseMoney(fields.get("lineTotal").text()),
                    null, Map.copyOf(confidence), List.copyOf(lowConfidence)));
        }
        return result;
    }

    private SupplierPdfFooter parseFooter(List<Word> words) {
        BigDecimal goods = amountNearLabel(words, "goods", 1450, 2000);
        BigDecimal discount = amountNearLabel(words, "disc", 1450, 2000);
        BigDecimal cgst = amountNearLabel(words, "cgst", 1650, 2100);
        BigDecimal sgst = amountNearLabel(words, "sgst", 1650, 2100);
        BigDecimal gst = cgst != null && sgst != null ? cgst.add(sgst).setScale(2, java.math.RoundingMode.HALF_UP) : null;
        BigDecimal rounding = amountNearLabel(words, "round", 1700, 2250);
        BigDecimal amount = amountNearLabel(words, "invoice", 1850, 2450);
        Integer qty = integerNearLabel(words, "total", "qty", 1900, 2500);
        Integer freeQty = integerNearLabel(words, "f.qty", null, 1900, 2500);
        if (freeQty == null) freeQty = integerNearLabel(words, "fqty", null, 1900, 2500);
        return new SupplierPdfFooter(goods, discount, gst, rounding, amount, qty, freeQty);
    }

    private BigDecimal amountNearLabel(List<Word> words, String label, int minY, int maxY) {
        Optional<Word> marker = words.stream().filter(word -> word.top() >= minY && word.top() <= maxY)
                .filter(word -> word.text().toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "").contains(label))
                .min(Comparator.comparingInt(Word::left));
        if (marker.isEmpty()) return null;
        Word anchor = marker.get();
        return words.stream().filter(word -> word.left() > anchor.left() && Math.abs(word.top() - anchor.top()) <= 100)
                .filter(word -> parseMoney(word.text()) != null)
                .min(Comparator.comparingInt(word -> Math.abs(word.top() - anchor.top())
                        + Math.abs(word.left() - anchor.left()) / 10))
                .map(word -> parseMoney(word.text())).orElse(null);
    }

    private Integer integerNearLabel(List<Word> words, String first, String second, int minY, int maxY) {
        Optional<Word> marker = words.stream().filter(word -> word.top() >= minY && word.top() <= maxY)
                .filter(word -> word.text().toLowerCase(Locale.ROOT).replaceAll("[^a-z.]", "").contains(first))
                .min(Comparator.comparingInt(Word::left));
        if (marker.isEmpty()) return null;
        Word anchor = marker.get();
        if (second != null && words.stream().noneMatch(word -> word.top() >= anchor.top() - 20
                && word.top() <= anchor.top() + 40
                && word.text().toLowerCase(Locale.ROOT).contains(second))) return null;
        return words.stream().filter(word -> word.left() > anchor.left() && Math.abs(word.top() - anchor.top()) <= 90)
                .filter(word -> parseInteger(word.text()) != null)
                .min(Comparator.comparingInt(word -> Math.abs(word.top() - anchor.top())
                        + Math.abs(word.left() - anchor.left()) / 10))
                .map(word -> parseInteger(word.text())).orElse(null);
    }

    private LocalDate parseDateNearLabel(List<Word> words, String label, int minX, int minY, int maxY) {
        List<Word> anchors = words.stream().filter(word -> word.left() >= minX && word.top() >= minY && word.top() <= maxY)
                .filter(word -> word.text().toLowerCase(Locale.ROOT).contains(label)).toList();
        if (anchors.isEmpty()) return null;
        Word anchor = anchors.get(0);
        String rowText = words.stream().filter(word -> word.left() >= anchor.left()
                        && Math.abs(word.top() - anchor.top()) <= 20)
                .sorted(Comparator.comparingInt(Word::left))
                .map(Word::text).reduce((left, right) -> left + " " + right).orElse("");
        LocalDate rowDate = parseDate(rowText);
        if (rowDate != null) return rowDate;
        return words.stream().filter(word -> Math.abs(word.top() - anchor.top()) <= 100)
                .sorted(Comparator.comparingInt(word -> Math.abs(word.left() - anchor.left())))
                .map(word -> parseDate(word.text())).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private String parseCustomerCode(List<Word> words) {
        for (Word word : words) {
            Matcher bracket = Pattern.compile("\\[(\\d{4,8})\\]").matcher(word.text());
            if (bracket.find()) return bracket.group(1);
        }
        return words.stream().filter(word -> word.left() >= 1000 && word.left() <= 1900 && word.top() < 450)
                .map(word -> word.text().replaceAll("\\D", ""))
                .filter(value -> value.matches("\\d{4,8}")).findFirst().orElse(null);
    }

    private static WordValue rowValue(List<Word> words, List<Row> rows, Row row, int minX, int maxX) {
        List<Word> selected = words.stream().filter(word -> word.left() >= minX && word.left() < maxX)
                .filter(word -> Math.abs(word.top() - row.center()) <= 30)
                .filter(word -> rows.stream().min(Comparator.comparingInt(
                                candidate -> Math.abs(word.top() - candidate.center())))
                        .map(candidate -> candidate.center() == row.center()).orElse(false))
                .filter(word -> word.top() < 1450).toList();
        return new WordValue(join(selected), averageConfidence(selected));
    }

    private static List<Word> parseTsv(String tsv, int pageOffset) {
        List<Word> words = new ArrayList<>();
        String[] lines = tsv.split("\\R");
        for (int i = 1; i < lines.length; i++) {
            String[] columns = lines[i].split("\\t", 12);
            if (columns.length < 12 || columns[11].isBlank()) continue;
            try {
                double confidence = Double.parseDouble(columns[10]);
                if (confidence < 0) continue;
                words.add(new Word(Integer.parseInt(columns[6]), Integer.parseInt(columns[7]) + pageOffset,
                        Integer.parseInt(columns[8]), Integer.parseInt(columns[9]), confidence, columns[11].trim()));
            } catch (NumberFormatException ignored) {
                // Tesseract emits non-word rows with empty or non-numeric geometry.
            }
        }
        return words;
    }

    private static String join(List<Word> words) {
        return words.stream().sorted(Comparator.comparingInt(Word::top).thenComparingInt(Word::left))
                .map(Word::text).filter(text -> !text.equals("|"))
                .reduce((a, b) -> a + " " + b).orElse("");
    }

    private static double averageConfidence(List<Word> words) {
        return words.isEmpty() ? 0 : words.stream().mapToDouble(Word::confidence).average().orElse(0);
    }

    private static BigDecimal parseMoney(String text) {
        if (text == null) return null;
        Matcher matcher = MONEY.matcher(text.replace('O', '0').replace('o', '0'));
        if (!matcher.find()) return null;
        try {
            return new BigDecimal(matcher.group(1).replace(",", ""));
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static Integer parseInteger(String text) {
        if (text == null) return null;
        Matcher matcher = Pattern.compile("\\d{1,7}").matcher(text);
        if (!matcher.find()) return null;
        try {
            return Integer.valueOf(matcher.group());
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    static LocalDate parseExpiry(String text) {
        if (text == null) return null;
        Matcher matcher = EXPIRY.matcher(text);
        if (!matcher.find()) return parseDate(text);
        try {
            int month = Integer.parseInt(matcher.group(1));
            int year = Integer.parseInt(matcher.group(2));
            if (year < 100) year += year < 70 ? 2000 : 1900;
            return YearMonth.of(year, month).atEndOfMonth();
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static LocalDate parseDate(String text) {
        if (text == null) return null;
        Matcher matcher = DATE.matcher(normalizeSpacedDigits(text));
        if (!matcher.find()) return null;
        String value = matcher.group(1);
        for (DateTimeFormatter formatter : List.of(
                DateTimeFormatter.ofPattern("d-M-uuuu", Locale.ROOT),
                DateTimeFormatter.ofPattern("d/M/uuuu", Locale.ROOT),
                DateTimeFormatter.ofPattern("d-M-uu", Locale.ROOT),
                DateTimeFormatter.ofPattern("d/M/uu", Locale.ROOT),
                DateTimeFormatter.ofPattern("d-MMM-uuuu", Locale.ENGLISH),
                DateTimeFormatter.ofPattern("d MMM uuuu", Locale.ENGLISH))) {
            try {
                return LocalDate.parse(value.replace(' ', '-'), formatter);
            } catch (DateTimeParseException ignored) {
                // Try the next invoice date format.
            }
        }
        return null;
    }

    private static String normalizeSpacedDigits(String text) {
        return text.replaceAll("(?<=\\d)\\s+(?=\\d)", "")
                .replaceAll("\\s*([-/.])\\s*", "$1");
    }

    private static String valueAfterHeaderLabel(List<Word> words, Pattern label) {
        List<Word> sorted = words.stream()
                .sorted(Comparator.comparingInt(Word::top).thenComparingInt(Word::left)).toList();
        List<Word> row = new ArrayList<>();
        for (Word word : sorted) {
            if (!row.isEmpty() && word.top() - row.get(0).top() > 18) {
                String value = valueAfterLabel(join(row), label);
                if (value != null) return value;
                row.clear();
            }
            row.add(word);
        }
        return valueAfterLabel(join(row), label);
    }

    private static String valueAfterLabel(String text, Pattern label) {
        Matcher matcher = label.matcher(text);
        if (!matcher.find()) return null;
        String value = text.substring(matcher.end()).replaceFirst("^[\\s:.-]+", "").trim();
        return value.isBlank() ? null : value;
    }

    private static String firstMatch(Pattern pattern, List<String> texts) {
        return texts.stream().map(text -> pattern.matcher(text)).filter(Matcher::find)
                .map(matcher -> matcher.group().toUpperCase(Locale.ROOT)).findFirst().orElse(null);
    }

    private static String cleanCode(String value) {
        return value == null || value.isBlank() ? null : value.replaceAll("[^A-Za-z0-9./_-]", "").toUpperCase(Locale.ROOT);
    }

    private static String cleanName(String value) {
        return value == null || value.isBlank() ? null : value.replaceAll("\\s+", " ").trim();
    }

    private static String digits(String value) {
        String digits = value == null ? "" : value.replaceAll("\\D", "");
        return digits.isBlank() ? null : digits;
    }

    private record Word(int left, int top, int width, int height, double confidence, String text) {}
    private record Row(List<Word> description, int center) {}
    private record WordValue(String text, double confidence) {}
}
