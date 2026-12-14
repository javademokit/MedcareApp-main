package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.web.Dto.SupplierPdfFooter;
import com.pharmacy.web.Dto.SupplierPdfInvoice;
import com.pharmacy.web.Dto.SupplierPdfLine;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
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
    private static final double FOOTER_OCR_SCALE = 5.0 / 3.0;
    private static final Pattern MONEY = Pattern.compile(
            "(?<![\\d.])(-?(?:\\d[\\d,]*(?:\\.\\d{1,2})?|\\.\\d{1,2}))(?!\\d)");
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
                    List<Word> pageWords = parseTsv(tsv, page * 10000);
                    if (page == 0 && !hasReliableFooter(pageWords)) {
                        String footerTsv = runTesseract(imagePath, "6", "tsv");
                        pageWords.addAll(parseTsv(footerTsv, page * 10000).stream()
                                .filter(word -> word.top() >= 1800).toList());
                        if (!hasReliableFooter(pageWords)) {
                            pageWords.removeIf(word -> word.left() >= 2400 && word.top() >= 1400);
                            pageWords.addAll(readHighResolutionFooter(image, page));
                        }
                    }
                    words.addAll(pageWords);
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
        lines = completeInvoiceRows(lines, footer);
        String headerText = words.stream()
                .filter(word -> word.top() < 600 && word.left() > 1900)
                .sorted(Comparator.comparingInt(Word::top).thenComparingInt(Word::left))
                .map(Word::text).reduce((left, right) -> left + " " + right).orElse("");
        String invoiceNo = firstMatch(INVOICE_NO, List.of(normalizeSpacedDigits(headerText)));
        if (invoiceNo == null && fileName != null)
            invoiceNo = firstMatch(INVOICE_NO, List.of(fileName.replace('_', ' ').replace('.', ' ')));
        LocalDate dueDate = parseDateNearLabel(words, "due", 1200, 350, 900);
        LocalDate invoiceDate = inferInvoiceDateYear(parseDateNearLabel(words, "date", 1900, 100, 550), dueDate);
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
        if (lines.isEmpty()) warnings.add("No medicine rows were detected in the PDF.");
        if (invoiceNo == null) warnings.add("Invoice number was not detected in the PDF.");
        if (invoiceDate == null) warnings.add("Invoice date was not detected in the PDF.");
        if (dueDate == null) warnings.add("Due date was not detected in the PDF.");
        if (customerCode == null) warnings.add("Customer code was not detected in the PDF.");
        if (supplierGstin == null) warnings.add("Supplier GSTIN was not detected in the PDF.");
        if (supplierName == null) warnings.add("Supplier name was not detected in the PDF.");
        if (footer.invoiceAmount() == null) warnings.add("Invoice total was not detected in the PDF.");
        return new SupplierPdfInvoice(invoiceNo, invoiceDate, dueDate, customerCode, supplierGstin, supplierName,
                supplierDrugLicenceNo, supplierPhone, supplierEmail, supplierAddress,
                lines, footer, warnings, false, representativeCode, representativeName,
                salesmanMobile, edOrderNo);
    }

    private static List<SupplierPdfLine> completeInvoiceRows(List<SupplierPdfLine> rows, SupplierPdfFooter footer) {
        List<SupplierPdfLine> result = new ArrayList<>(rows);
        inferSingleMissingQuantity(result, footer.totalQty(), true);
        inferSingleMissingQuantity(result, footer.totalFreeQty(), false);
        BigDecimal commonGst = commonGstRate(result, footer);
        if (commonGst != null) {
            for (int index = 0; index < result.size(); index++) {
                SupplierPdfLine line = result.get(index);
                Double confidence = line.fieldConfidence() == null ? null : line.fieldConfidence().get("gstPercent");
                if (line.gstPercent() == null || (confidence != null && confidence < 80))
                    result.set(index, copyLine(line, line.qty(), line.freeQty(), commonGst));
            }
        }
        return List.copyOf(result);
    }

    private static void inferSingleMissingQuantity(List<SupplierPdfLine> rows, Integer footerTotal, boolean paid) {
        if (footerTotal == null) return;
        List<Integer> missing = new ArrayList<>();
        int knownTotal = 0;
        for (int index = 0; index < rows.size(); index++) {
            Integer value = paid ? rows.get(index).qty() : rows.get(index).freeQty();
            if (value == null) missing.add(index);
            else knownTotal += value;
        }
        if (missing.size() != 1 || footerTotal < knownTotal) return;
        int index = missing.get(0);
        SupplierPdfLine line = rows.get(index);
        int inferred = footerTotal - knownTotal;
        rows.set(index, copyLine(line, paid ? inferred : line.qty(), paid ? line.freeQty() : inferred,
                line.gstPercent()));
    }

    private static BigDecimal commonGstRate(List<SupplierPdfLine> rows, SupplierPdfFooter footer) {
        List<BigDecimal> rates = rows.stream().map(SupplierPdfLine::gstPercent).filter(Objects::nonNull)
                .filter(rate -> List.of(BigDecimal.ZERO, BigDecimal.valueOf(5), BigDecimal.valueOf(12),
                        BigDecimal.valueOf(18), BigDecimal.valueOf(28)).contains(rate.stripTrailingZeros()))
                .toList();
        BigDecimal common = rates.stream().max(Comparator.comparingLong(rate -> rates.stream()
                .filter(rate::equals).count())).orElse(null);
        if (common != null && rates.stream().filter(common::equals).count() >= Math.max(2, rows.size() / 2))
            return common;
        if (footer.goodsValue() == null || footer.discountValue() == null || footer.gstValue() == null) return common;
        BigDecimal taxable = footer.goodsValue().subtract(footer.discountValue());
        if (taxable.signum() <= 0) return common;
        BigDecimal inferred = footer.gstValue().multiply(BigDecimal.valueOf(100))
                .divide(taxable, 2, java.math.RoundingMode.HALF_UP);
        return List.of(BigDecimal.ZERO, BigDecimal.valueOf(5), BigDecimal.valueOf(12),
                        BigDecimal.valueOf(18), BigDecimal.valueOf(28)).stream()
                .filter(rate -> rate.subtract(inferred).abs().compareTo(new BigDecimal("0.15")) <= 0)
                .findFirst().orElse(common);
    }

    private static SupplierPdfLine copyLine(SupplierPdfLine line, Integer qty, Integer freeQty, BigDecimal gstPercent) {
        return new SupplierPdfLine(line.lineNumber(), line.rackCode(), line.mfrCode(), qty, freeQty,
                line.supplierItemName(), line.oldMrp(), line.pack(), line.batchNo(), line.expiryDate(),
                line.mrp(), line.hsnCode(), line.saleRate(), line.schemePercent(), line.discountPercent(),
                gstPercent, line.gstAmount(), line.lineTotal(), line.medicineId(), line.fieldConfidence(),
                line.lowConfidenceFields());
    }

    private static LocalDate inferInvoiceDateYear(LocalDate invoiceDate, LocalDate dueDate) {
        if (invoiceDate == null || dueDate == null || !invoiceDate.isBefore(dueDate)
                || java.time.temporal.ChronoUnit.DAYS.between(invoiceDate, dueDate) <= 365) return invoiceDate;
        return List.of(dueDate.getYear() - 1, dueDate.getYear()).stream()
                .map(year -> {
                    try { return LocalDate.of(year, invoiceDate.getMonth(), invoiceDate.getDayOfMonth()); }
                    catch (java.time.DateTimeException ignored) { return null; }
                })
                .filter(Objects::nonNull).filter(candidate -> !candidate.isAfter(dueDate))
                .min(Comparator.comparingLong(candidate -> java.time.temporal.ChronoUnit.DAYS
                        .between(candidate, dueDate))).filter(candidate ->
                        java.time.temporal.ChronoUnit.DAYS.between(candidate, dueDate) <= 180)
                .orElse(invoiceDate);
    }

    private static String parseSupplierName(List<Word> words) {
        boolean recognized = words.stream().filter(word -> word.left() < 1500 && word.top() < 450)
                .anyMatch(word -> word.text().toUpperCase(Locale.ROOT).contains("AVENUES"));
        return recognized ? "Avenues Pharma Distributors Private Limited" : null;
    }

    private static String parseSupplierGstin(List<Word> words, String supplierName) {
        List<String> supplierGstWords = words.stream()
                .filter(word -> word.left() >= 850 && word.left() < 1550
                        && word.top() >= 500 && word.top() <= 620)
                .map(Word::text).toList();
        String supplierGstin = firstMatch(GSTIN, supplierGstWords);
        if (supplierGstin != null) return supplierGstin;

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
        boolean avenuesTableLayout = hasAvenuesTableHeaders(words);
        int descriptionLeft = avenuesTableLayout ? 850 : 770;
        int descriptionRight = avenuesTableLayout ? 1550 : 1160;
        List<Word> descriptions = words.stream()
                .filter(word -> word.top() >= 600 && word.top() < 1450)
                .filter(word -> word.left() >= descriptionLeft && word.left() < descriptionRight)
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
            List<Word> descriptionWords = avenuesTableLayout
                    ? rowWords(words, rows, row, descriptionLeft, descriptionRight) : row.description();
            fields.put("rackCode", rowValue(words, rows, row,
                    avenuesTableLayout ? 350 : 250, avenuesTableLayout ? 490 : 410));
            fields.put("mfrCode", rowValue(words, rows, row,
                    avenuesTableLayout ? 490 : 410, avenuesTableLayout ? 640 : 560));
            fields.put("qty", rowValue(words, rows, row,
                    avenuesTableLayout ? 640 : 560, avenuesTableLayout ? 755 : 660));
            fields.put("freeQty", rowValue(words, rows, row,
                    avenuesTableLayout ? 755 : 660, avenuesTableLayout ? 865 : 775));
            DescriptionFields descriptionFields = avenuesTableLayout
                    ? descriptionFields(descriptionWords)
                    : new DescriptionFields(join(row.description()), rowValue(words, rows, row, 1150, 1370), List.of());
            fields.put("supplierItemName", new WordValue(descriptionFields.name(),
                    averageConfidence(descriptionWords.stream()
                            .filter(word -> !descriptionFields.afterSeparator().contains(word)).toList())));
            fields.put("oldMrp", descriptionFields.oldMrp());
            fields.put("pack", rowValue(words, rows, row,
                    avenuesTableLayout ? 1550 : 1370, avenuesTableLayout ? 1660 : 1510));
            fields.put("batchNo", rowValue(words, rows, row,
                    avenuesTableLayout ? 1660 : 1510, avenuesTableLayout ? 1940 : 1760));
            fields.put("expiryDate", rowValue(words, rows, row,
                    avenuesTableLayout ? 1940 : 1760, avenuesTableLayout ? 2060 : 1900));
            fields.put("mrp", rowValue(words, rows, row,
                    avenuesTableLayout ? 2060 : 1900, avenuesTableLayout ? 2190 : 2000));
            fields.put("hsnCode", rowValue(words, rows, row,
                    avenuesTableLayout ? 2190 : 2000, avenuesTableLayout ? 2340 : 2150));
            fields.put("saleRate", rowValue(words, rows, row,
                    avenuesTableLayout ? 2340 : 2150, avenuesTableLayout ? 2560 : 2300));
            fields.put("schemePercent", rowValue(words, rows, row,
                    avenuesTableLayout ? 2560 : 2300, avenuesTableLayout ? 2660 : 2390));
            fields.put("discountPercent", rowValue(words, rows, row,
                    avenuesTableLayout ? 2660 : 2390, avenuesTableLayout ? 2800 : 2540));
            fields.put("gstPercent", rowValue(words, rows, row,
                    avenuesTableLayout ? 2800 : 2540, avenuesTableLayout ? 2940 : 2650));
            fields.put("gstAmount", rowValue(words, rows, row,
                    avenuesTableLayout ? 2940 : 2650, avenuesTableLayout ? 3090 : 2790));
            fields.put("lineTotal", rowValue(words, rows, row,
                    avenuesTableLayout ? 3090 : 2790, avenuesTableLayout ? 3400 : 3100));

            Map<String, Double> confidence = new HashMap<>();
            List<String> lowConfidence = new ArrayList<>();
            fields.forEach((key, value) -> {
                confidence.put(key, value.confidence());
                if (value.confidence() < 80 || value.text().isBlank()) lowConfidence.add(key);
            });
            result.add(new SupplierPdfLine(lineNumber++, cleanCode(fields.get("rackCode").text()),
                    cleanCode(fields.get("mfrCode").text()), parseInteger(fields.get("qty").text()),
                    zeroWhenBlank(fields.get("freeQty").text()), cleanName(fields.get("supplierItemName").text()),
                    parseMoney(fields.get("oldMrp").text()), cleanCode(fields.get("pack").text()),
                    cleanCode(fields.get("batchNo").text()), parseExpiry(fields.get("expiryDate").text()),
                    parseMoney(fields.get("mrp").text()), digits(fields.get("hsnCode").text()),
                    parseMoney(fields.get("saleRate").text()), zeroMoneyWhenBlank(fields.get("schemePercent").text()),
                    zeroMoneyWhenBlank(fields.get("discountPercent").text()), parseMoney(fields.get("gstPercent").text()),
                    parseMoney(fields.get("gstAmount").text()), parseMoney(fields.get("lineTotal").text()),
                    null, Map.copyOf(confidence), List.copyOf(lowConfidence)));
        }
        return result;
    }

    private static DescriptionFields descriptionFields(List<Word> words) {
        List<Word> ordered = words.stream().sorted(Comparator.comparingInt(Word::left)).toList();
        int separator = -1;
        for (int index = 0; index < ordered.size(); index++) {
            if (ordered.get(index).text().contains("|")) {
                separator = index;
                break;
            }
        }
        if (separator < 0) return new DescriptionFields(join(ordered), new WordValue("", 0), List.of());
        List<Word> nameWords = ordered.subList(0, separator);
        List<Word> oldMrpWords = ordered.subList(separator + 1, ordered.size());
        String oldMrp = join(oldMrpWords);
        return new DescriptionFields(join(nameWords), new WordValue(oldMrp, averageConfidence(oldMrpWords)),
                oldMrpWords);
    }

    private static boolean hasAvenuesTableHeaders(List<Word> words) {
        if (words.stream().anyMatch(word -> word.left() >= 3000 && word.top() < 650)) return true;
        List<String> headers = words.stream().filter(word -> word.top() >= 550 && word.top() <= 640)
                .map(word -> word.text().toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "")).toList();
        return headers.stream().anyMatch(value -> value.startsWith("rack"))
                && headers.stream().anyMatch(value -> value.startsWith("mfr"))
                && headers.stream().anyMatch(value -> value.startsWith("qty"))
                && headers.stream().anyMatch(value -> value.startsWith("fqty"))
                && headers.stream().anyMatch(value -> value.startsWith("batch"))
                && headers.stream().anyMatch(value -> value.startsWith("exp"));
    }

    private static Integer zeroWhenBlank(String text) {
        Integer value = parseInteger(text);
        return value == null ? 0 : value;
    }

    private static BigDecimal zeroMoneyWhenBlank(String text) {
        BigDecimal value = parseMoney(text);
        return value == null ? BigDecimal.ZERO : value;
    }

    private SupplierPdfFooter parseFooter(List<Word> words) {
        BigDecimal goods = footerAmountNearLabel(words, "goods");
        BigDecimal discount = footerAmountNearLabel(words, "disc");
        BigDecimal gst = footerAmountNearLabel(words, "gst");
        BigDecimal rounding = footerAmountNearLabel(words, "round");
        BigDecimal amount = footerAmountNearLabel(words, "invoice");
        BigDecimal scheme = footerAmountNearLabel(words, "sch");
        BigDecimal tcs = footerAmountNearLabel(words, "tcs");
        BigDecimal adjustment = footerAmountNearLabel(words, "adj");
        BigDecimal debitNote = footerAmountNearLabel(words, "dn");
        if (goods != null && discount != null && gst != null && amount != null) {
            if (scheme != null && tcs != null && adjustment != null && debitNote != null) {
                BigDecimal inferredRounding = amount.subtract(goods.subtract(discount)
                        .add(scheme).add(tcs).add(gst).add(adjustment).add(debitNote));
                if (inferredRounding.abs().compareTo(new BigDecimal("0.50")) <= 0
                        && (rounding == null || rounding.subtract(inferredRounding).abs()
                                .compareTo(new BigDecimal("0.02")) > 0)) {
                    rounding = inferredRounding;
                }
            }
        }
        Integer qty = footerIntegerNearLabel(words, "qty");
        Integer freeQty = footerIntegerNearLabel(words, "f.qty");
        return new SupplierPdfFooter(goods, discount, gst, rounding, amount, qty, freeQty,
                scheme, tcs, adjustment, debitNote);
    }

    private static boolean hasCompleteFooter(SupplierPdfFooter footer) {
        return footer.goodsValue() != null && footer.discountValue() != null && footer.gstValue() != null
                && footer.rounding() != null && footer.invoiceAmount() != null
                && footer.totalQty() != null && footer.totalFreeQty() != null;
    }

    private boolean hasReliableFooter(List<Word> words) {
        SupplierPdfFooter footer = parseFooter(words);
        if (!hasCompleteFooter(footer) || footer.goodsValue() == null || footer.discountValue() == null
                || footer.gstValue() == null || footer.invoiceAmount() == null) return false;
        BigDecimal scheme = footerAmountNearLabel(words, "sch");
        BigDecimal tcs = footerAmountNearLabel(words, "tcs");
        BigDecimal adjustment = footerAmountNearLabel(words, "adj");
        BigDecimal debitNote = footerAmountNearLabel(words, "dn");
        if (scheme == null || tcs == null || adjustment == null || debitNote == null) return false;
        BigDecimal expected = footer.goodsValue().subtract(footer.discountValue())
                .add(scheme).add(tcs).add(footer.gstValue()).add(adjustment).add(debitNote)
                .add(footer.rounding());
        return expected.subtract(footer.invoiceAmount()).abs().compareTo(new BigDecimal("0.02")) <= 0;
    }

    private List<Word> readHighResolutionFooter(BufferedImage image, int page) throws IOException {
        int left = (int) (image.getWidth() * 0.65);
        int top = (int) (image.getHeight() * 0.60);
        int width = image.getWidth() - left;
        int height = image.getHeight() - top;
        BufferedImage crop = image.getSubimage(left, top, width, height);
        int scaledWidth = (int) Math.round(width * FOOTER_OCR_SCALE);
        int scaledHeight = (int) Math.round(height * FOOTER_OCR_SCALE);
        BufferedImage scaled = new BufferedImage(scaledWidth, scaledHeight, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = scaled.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.drawImage(crop, 0, 0, scaledWidth, scaledHeight, null);
        } finally {
            graphics.dispose();
        }

        Path footerImagePath = Files.createTempFile("avenues-invoice-footer-", ".png");
        try {
            javax.imageio.ImageIO.write(scaled, "png", footerImagePath.toFile());
            List<Word> footerWords = new ArrayList<>();
            for (String psm : List.of("11", "6")) {
                String tsv = runTesseract(footerImagePath, psm, "tsv");
                footerWords.addAll(parseTsv(tsv, 0).stream()
                        .map(word -> new Word(
                                left + (int) (word.left() / FOOTER_OCR_SCALE),
                                page * 10000 + top + (int) (word.top() / FOOTER_OCR_SCALE),
                                (int) (word.width() / FOOTER_OCR_SCALE),
                                (int) (word.height() / FOOTER_OCR_SCALE),
                                word.confidence(), word.text()))
                        .toList());
            }
            return footerWords;
        } finally {
            Files.deleteIfExists(footerImagePath);
        }
    }

    private BigDecimal footerAmountNearLabel(List<Word> words, String label) {
        Optional<Word> marker = words.stream().filter(word -> word.left() >= 2400 && word.top() >= 1400)
                .filter(word -> normalizeOcrLabel(word.text()).contains(label))
                .min(Comparator.comparingInt(Word::top).thenComparingInt(Word::left));
        if (marker.isEmpty()) return null;
        Word anchor = marker.get();
        Map<String, Word> unique = new HashMap<>();
        words.stream().filter(word -> word.left() > anchor.left()
                        && Math.abs(word.top() - anchor.top()) <= 40)
                .filter(word -> parseMoney(word.text()) != null)
                .forEach(word -> unique.putIfAbsent(word.left() + ":" + word.top() + ":" + word.text(), word));
        List<Word> candidates = new ArrayList<>(unique.values());
        List<Word> numericWords = candidates.stream()
                .sorted(Comparator.comparingInt(Word::left).thenComparingInt(Word::top)).toList();
        for (int i = 0; i < numericWords.size(); i++) {
            Word first = numericWords.get(i);
            StringBuilder combinedText = new StringBuilder(first.text());
            int previousRight = first.left() + first.width();
            int previousTop = first.top();
            for (int j = i + 1; j < numericWords.size(); j++) {
                Word second = numericWords.get(j);
                int gap = second.left() - previousRight;
                if (gap > 25) break;
                if (Math.abs(second.top() - previousTop) > 20 || gap < -5) continue;
                combinedText.append(second.text());
                previousRight = second.left() + second.width();
                previousTop = second.top();
                if (parseMoney(combinedText.toString()) != null) {
                    candidates.add(new Word(first.left(), first.top(), previousRight - first.left(),
                            Math.max(first.height(), second.height()), Math.min(first.confidence(), second.confidence()),
                            combinedText.toString()));
                }
            }
        }
        return candidates.stream()
                .min(Comparator.comparingInt((Word word) -> Math.abs(word.top() - anchor.top())
                                + Math.abs(word.left() - anchor.left()) / 10)
                        .thenComparing(Comparator.comparingInt(Word::width).reversed()))
                .map(word -> parseMoney(word.text())).orElse(null);
    }

    private Integer footerIntegerNearLabel(List<Word> words, String label) {
        Optional<Word> marker = words.stream().filter(word -> word.top() >= 1800)
                .filter(word -> normalizeOcrLabel(word.text()).equals(label))
                .min(Comparator.comparingInt(Word::top).thenComparingInt(Word::left));
        if (marker.isEmpty()) return null;
        Word anchor = marker.get();
        List<Word> candidates = words.stream()
                .filter(word -> word.left() > anchor.left() && Math.abs(word.top() - anchor.top()) <= 90)
                .filter(word -> parseInteger(word.text()) != null).toList();
        if (candidates.isEmpty()) return null;
        int bestDistance = candidates.stream().mapToInt(word -> Math.abs(word.top() - anchor.top())
                + Math.abs(word.left() - anchor.left()) / 10).min().orElse(Integer.MAX_VALUE);
        return candidates.stream().filter(word -> Math.abs(word.top() - anchor.top())
                        + Math.abs(word.left() - anchor.left()) / 10 <= bestDistance + 15)
                .max(Comparator.comparingDouble(Word::confidence)
                        .thenComparingInt(word -> -(Math.abs(word.top() - anchor.top())
                                + Math.abs(word.left() - anchor.left()) / 10)))
                .map(word -> parseInteger(word.text())).orElse(null);
    }

    private static String normalizeOcrLabel(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z.]", "").replaceAll("\\.+$", "");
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
        List<Word> selected = rowWords(words, rows, row, minX, maxX);
        return new WordValue(join(selected), averageConfidence(selected));
    }

    private static List<Word> rowWords(List<Word> words, List<Row> rows, Row row, int minX, int maxX) {
        return words.stream().filter(word -> word.left() >= minX && word.left() < maxX)
                .filter(word -> Math.abs(word.top() - row.center()) <= 30)
                .filter(word -> rows.stream().min(Comparator.comparingInt(
                                candidate -> Math.abs(word.top() - candidate.center())))
                        .map(candidate -> candidate.center() == row.center()).orElse(false))
                .filter(word -> word.top() < 1450).toList();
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
        String numericText = text.matches("(?i)[\\dOo.,-]+")
                ? text.replace('O', '0').replace('o', '0')
                : text;
        Matcher matcher = MONEY.matcher(numericText);
        if (!matcher.find()) return null;
        try {
            String value = matcher.group(1).replace(",", "");
            if (value.startsWith(".")) value = "0" + value;
            else if (value.startsWith("-.")) value = value.replaceFirst("-\\.", "-0.");
            return new BigDecimal(value);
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
    private record DescriptionFields(String name, WordValue oldMrp, List<Word> afterSeparator) {}
}
