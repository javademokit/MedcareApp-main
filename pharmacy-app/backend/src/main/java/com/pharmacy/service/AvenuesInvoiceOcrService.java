package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.service.SupplierInvoiceColumnConfig.Column;
import com.pharmacy.web.Dto.SupplierPdfInvoice;
import com.pharmacy.web.Dto.SupplierPdfLine;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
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
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class AvenuesInvoiceOcrService {
    private static final long MAX_FILE_BYTES = 15L * 1024 * 1024;
    private static final int MAX_PAGES = 1;
    private static final int MIN_HEADER_FIELDS = 3;
    private static final int MAX_ITEM_ROW_GAP = 55;
    private static final double MIN_FIELD_CONFIDENCE = 35.0;
    private static final double MIN_VALUE_CONFIDENCE = 60.0;
    private static final Pattern EXPIRY = Pattern.compile("^(\\d{1,2})\\s*[/.-]\\s*(\\d{2}|\\d{4})$");
    private static final Pattern FULL_DATE = Pattern.compile("^(\\d{1,2})[-/]([0-9]{1,2})[-/]([0-9]{2,4})$");
    private static final Pattern HSN = Pattern.compile("^\\d{4,10}$");
    private static final Pattern REFERENCE_DATE = Pattern.compile(
            "(?i)^[A-Z]{2}\\d{6}\\s+\\d{1,2}[-/]\\d{1,2}[-/]\\d{2,4}$");
    private static final Pattern TESSERACT_ORIENTATION = Pattern.compile(
            "(?m)^Rotate:\\s*(\\d+)\\s*$");
    private static final Pattern TESSERACT_ORIENTATION_CONFIDENCE = Pattern.compile(
            "(?m)^Orientation confidence:\\s*([\\d.]+)\\s*$");

    private final String tesseractCommand;
    private final SupplierInvoiceAiFallback aiFallback;

    @Autowired
    public AvenuesInvoiceOcrService(
            @Value("${pharmacy.ocr.tesseract-command:tesseract}") String tesseractCommand,
            SupplierInvoiceAiFallback aiFallback) {
        this.tesseractCommand = tesseractCommand;
        this.aiFallback = aiFallback;
    }

    AvenuesInvoiceOcrService(String tesseractCommand) {
        this(tesseractCommand, null);
    }

    public SupplierPdfInvoice extract(MultipartFile upload) {
        if (upload == null || upload.isEmpty()) throw ApiException.bad("Choose a supplier invoice PDF.");
        if (upload.getSize() > MAX_FILE_BYTES) throw ApiException.bad("PDF must be 15 MB or smaller.");
        String name = upload.getOriginalFilename();
        if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".pdf"))
            throw ApiException.bad("Only PDF invoices are supported in this import.");

        BufferedImage aiPage;
        SupplierPdfInvoice invoice;
        try (PDDocument document = Loader.loadPDF(upload.getBytes())) {
            if (document.getNumberOfPages() != MAX_PAGES)
                throw ApiException.bad("Supplier PDF import currently supports one-page invoices.");
            var pageSize = document.getPage(0).getMediaBox();
            if (pageSize.getWidth() > 900 || pageSize.getHeight() > 900)
                throw ApiException.bad("Invoice PDF page dimensions are too large to process safely.");
            BufferedImage image = pageImage(document);
            image = orientIfReliable(image);
            image = deskewIfReliable(image);
            aiPage = image;
            String primaryTsv = runTesseract(image, "6", "tsv");
            String alternateTsv = runTesseract(image, "11", "tsv");
            invoice = parseRecognizedText(primaryTsv, alternateTsv);
        } catch (ApiException exception) {
            throw exception;
        } catch (IOException exception) {
            throw ApiException.bad("Could not read the PDF. Check that it is a valid, unencrypted invoice.");
        }

        if (aiFallback == null || !aiFallback.shouldRun(invoice)) return invoice;
        try (var image = new java.io.ByteArrayOutputStream()) {
            if (!javax.imageio.ImageIO.write(aiPage, "png", image))
                throw ApiException.bad("Could not prepare the invoice page for AI extraction.");
            return aiFallback.enrich(invoice, image.toByteArray());
        } catch (IOException exception) {
            throw ApiException.bad("Could not prepare the invoice page for AI extraction.");
        }
    }

    private static BufferedImage pageImage(PDDocument document) throws IOException {
        PDPage page = document.getPage(0);
        PDImageXObject scannedPage = largestImage(page.getResources(), 0);
        if (scannedPage != null && isFullPageImage(scannedPage, page.getCropBox()))
            return embeddedImage(scannedPage);
        return new PDFRenderer(document).renderImageWithDPI(0, 300);
    }

    private static BufferedImage embeddedImage(PDImageXObject image) throws IOException {
        try (InputStream raw = image.getCOSObject().createRawInputStream()) {
            BufferedImage decoded = javax.imageio.ImageIO.read(new ByteArrayInputStream(raw.readAllBytes()));
            return decoded == null ? image.getImage() : decoded;
        }
    }

    private static PDImageXObject largestImage(PDResources resources, int depth) throws IOException {
        if (resources == null || depth > 5) return null;
        PDImageXObject largest = null;
        for (COSName name : resources.getXObjectNames()) {
            PDXObject object = resources.getXObject(name);
            PDImageXObject candidate = object instanceof PDImageXObject image ? image
                    : object instanceof PDFormXObject form ? largestImage(form.getResources(), depth + 1) : null;
            if (candidate != null && (largest == null
                    || (long) candidate.getWidth() * candidate.getHeight()
                    > (long) largest.getWidth() * largest.getHeight()))
                largest = candidate;
        }
        return largest;
    }

    private static boolean isFullPageImage(PDImageXObject image, PDRectangle pageBounds) {
        double pageAspect = pageBounds.getWidth() / pageBounds.getHeight();
        double imageAspect = (double) image.getWidth() / image.getHeight();
        return image.getWidth() >= pageBounds.getWidth() * 1.2
                && image.getHeight() >= pageBounds.getHeight() * 1.2
                && Math.abs(imageAspect - pageAspect) <= pageAspect * 0.2;
    }

    SupplierPdfInvoice parseRecognizedText(String tsv) {
        return parseRecognizedText(tsv, "");
    }

    SupplierPdfInvoice parseRecognizedText(String primaryTsv, String alternateTsv) {
        List<Word> primaryWords = parseTsv(primaryTsv);
        List<Word> alternateWords = parseTsv(alternateTsv);
        ParsedTable primary = parseLines(primaryWords);
        ParsedTable alternate = parseLines(alternateWords);
        ParsedTable combined = parseLines(mergeWords(primaryWords, alternateWords));
        ParsedTable selected;
        if (!primary.lines().isEmpty() && primary.lines().size() == alternate.lines().size()) {
            ParsedTable separatePasses = mergeTables(primary, alternate);
            selected = separatePasses.lines().size() == combined.lines().size()
                    ? mergeTables(separatePasses, combined) : separatePasses;
        } else {
            ParsedTable bestSeparatePass = alternate.lines().size() > primary.lines().size()
                    ? alternate : primary;
            selected = bestSeparatePass.lines().size() == combined.lines().size()
                    ? mergeTables(bestSeparatePass, combined) : bestSeparatePass;
        }

        List<String> warnings = selected.lines().isEmpty()
                ? List.of("No item table with recognized column headers was detected. Review this PDF manually.")
                : List.of();
        return new SupplierPdfInvoice(null, null,
                selected.lines().stream().map(ParsedLine::line).toList(), warnings, false, false);
    }

    private BufferedImage orientIfReliable(BufferedImage image) throws IOException {
        String orientation = runTesseract(image, "0", "txt");
        Matcher degrees = TESSERACT_ORIENTATION.matcher(orientation);
        Matcher confidence = TESSERACT_ORIENTATION_CONFIDENCE.matcher(orientation);
        if (!degrees.find() || !confidence.find() || Double.parseDouble(confidence.group(1)) < 5)
            return image;
        int angle = Integer.parseInt(degrees.group(1));
        return angle == 0 ? image : rotate(image, angle);
    }

    private static BufferedImage deskewIfReliable(BufferedImage image) {
        double skew = estimateSkewDegrees(image);
        return Math.abs(skew) < 0.75 ? image : rotate(image, -skew);
    }

    static double estimateSkewDegrees(BufferedImage source) {
        int width = Math.min(800, source.getWidth());
        int height = Math.max(1, source.getHeight() * width / source.getWidth());
        BufferedImage sample = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D graphics = sample.createGraphics();
        try {
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }

        double bestAngle = 0;
        double bestScore = projectionScore(sample, 0);
        for (double angle = -5; angle <= 5.001; angle += 0.25) {
            double score = projectionScore(sample, angle);
            if (score > bestScore) {
                bestScore = score;
                bestAngle = angle;
            }
        }
        double baseline = projectionScore(sample, 0);
        return bestScore > baseline * 1.01 ? bestAngle : 0;
    }

    private static double projectionScore(BufferedImage image, double angleDegrees) {
        double angle = Math.toRadians(angleDegrees);
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        double cx = image.getWidth() / 2.0;
        double cy = image.getHeight() / 2.0;
        int[] rows = new int[image.getHeight() + image.getWidth()];
        int rowOffset = image.getWidth() / 2;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (((image.getRGB(x, y) >>> 16) & 0xff) > 170) continue;
                int rotatedY = (int) Math.round(-(x - cx) * sin + (y - cy) * cos) + rowOffset;
                if (rotatedY >= 0 && rotatedY < rows.length) rows[rotatedY]++;
            }
        }
        double score = 0;
        for (int count : rows) score += (double) count * count;
        return score;
    }

    private static BufferedImage rotate(BufferedImage source, double degrees) {
        double radians = Math.toRadians(degrees);
        double sin = Math.abs(Math.sin(radians));
        double cos = Math.abs(Math.cos(radians));
        int width = (int) Math.ceil(source.getWidth() * cos + source.getHeight() * sin);
        int height = (int) Math.ceil(source.getHeight() * cos + source.getWidth() * sin);
        BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = result.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            AffineTransform transform = new AffineTransform();
            transform.translate((width - source.getWidth()) / 2.0, (height - source.getHeight()) / 2.0);
            transform.rotate(radians, source.getWidth() / 2.0, source.getHeight() / 2.0);
            graphics.drawImage(source, transform, null);
        } finally {
            graphics.dispose();
        }
        return result;
    }

    private String runTesseract(BufferedImage image, String pageSegmentation, String outputFormat)
            throws IOException {
        try (var imageBytes = new java.io.ByteArrayOutputStream()) {
            if (!javax.imageio.ImageIO.write(image, "png", imageBytes))
                throw new IOException("PNG encoder is unavailable.");
            Path output = Files.createTempFile("supplier-invoice-ocr-", ".txt");
            Path error = Files.createTempFile("supplier-invoice-ocr-error-", ".txt");
            try {
                List<String> command = new ArrayList<>(List.of(
                        tesseractCommand, "stdin", "stdout", "--psm", pageSegmentation));
                if ("tsv".equals(outputFormat)) command.add("tsv");
                Process process;
                try {
                    process = new ProcessBuilder(command).redirectOutput(output.toFile())
                            .redirectError(error.toFile()).start();
                    try (OutputStream input = process.getOutputStream()) {
                        input.write(imageBytes.toByteArray());
                    }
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
                return Files.readString(output, StandardCharsets.UTF_8);
            } finally {
                Files.deleteIfExists(output);
                Files.deleteIfExists(error);
            }
        }
    }

    private static ParsedTable parseLines(List<Word> words) {
        Header header = detectHeader(words);
        if (header == null) return new ParsedTable(List.of(), 0);
        Map<Column, int[]> bounds = columnBounds(header);
        HeaderCell itemNameHeader = header.cells().get(Column.ITEM_NAME);
        double rowSlope = headerTrend(header.physical())[0];
        int firstItemTop = alignedTop(itemNameHeader.top(), itemNameHeader.center(), rowSlope) + 35;
        List<Word> alignedWords = words.stream().map(word -> align(word, rowSlope)).toList();
        List<Word> descriptionWords = alignedWords.stream()
                .filter(word -> word.top() >= firstItemTop)
                .filter(word -> word.confidence() >= MIN_FIELD_CONFIDENCE)
                .filter(word -> inside(word, bounds.get(Column.ITEM_NAME)))
                .filter(word -> word.text().matches("(?s).*[A-Za-z].*"))
                .sorted(Comparator.comparingInt(Word::top).thenComparingInt(Word::left)).toList();
        List<RowAnchor> groupedAnchors = groupDescriptionRows(descriptionWords);
        List<RowAnchor> anchors = new ArrayList<>();
        int typicalGap = typicalRowGap(groupedAnchors);
        for (RowAnchor anchor : groupedAnchors) {
            if (!anchors.isEmpty() && anchor.top() - anchors.get(anchors.size() - 1).top()
                    > Math.max(MAX_ITEM_ROW_GAP, typicalGap * 2.5))
                break;
            anchors.add(anchor);
        }
        List<ParsedLine> lines = new ArrayList<>();
        for (int index = 0; index < anchors.size(); index++) {
            RowAnchor anchor = anchors.get(index);
            int rowStart = index == 0 ? firstItemTop
                    : midpoint(anchors.get(index - 1).lastTop(), anchor.top());
            int rowEnd = index + 1 < anchors.size()
                    ? midpoint(anchor.lastTop(), anchors.get(index + 1).top()) : 2300;
            Map<Column, CellValue> values = new EnumMap<>(Column.class);
            for (Column column : Column.values()) {
                int[] columnBounds = bounds.get(column);
                List<Word> cellWords = alignedWords.stream()
                        .filter(word -> word.top() >= rowStart && word.top() < rowEnd)
                        .filter(word -> word.confidence() >= MIN_FIELD_CONFIDENCE)
                        .filter(word -> inside(word, columnBounds))
                        .sorted(Comparator.comparingInt(Word::top).thenComparingInt(Word::left)).toList();
                values.put(column, new CellValue(joinCell(cellWords), averageConfidence(cellWords)));
            }
            CellValue nameValue = values.get(Column.ITEM_NAME);
            String detectedItemName = itemName(nameValue.text());
            if (detectedItemName == null || REFERENCE_DATE.matcher(detectedItemName).matches()) continue;
            String normalizedItemName = nameValue.confidence() < MIN_VALUE_CONFIDENCE ? null : detectedItemName;
            SupplierPdfLine line = new SupplierPdfLine(
                    normalizedItemName,
                    parseInteger(trustedText(values.get(Column.QTY))),
                    parseCode(trustedText(values.get(Column.BATCH_NO))),
                    parseExpiry(trustedText(values.get(Column.EXPIRY_DATE))),
                    parseAmount(trustedText(values.get(Column.MRP))),
                    parseAmount(trustedText(values.get(Column.RATE))),
                    parseHsn(trustedText(values.get(Column.HSN_CODE))),
                    parseAmount(trustedText(values.get(Column.TOTAL_AMOUNT))));
            Map<Column, Double> confidence = new EnumMap<>(Column.class);
            values.forEach((column, value) -> confidence.put(column, value.confidence()));
            lines.add(new ParsedLine(line, confidence));
        }
        return new ParsedTable(List.copyOf(lines), header.score());
    }

    private static Header detectHeader(List<Word> words) {
        List<Word> candidates = words.stream().filter(word -> word.top() >= 250 && word.top() <= 1500)
                .sorted(Comparator.comparingInt(Word::top).thenComparingInt(Word::left)).toList();
        Header best = null;
        for (Word anchor : candidates) {
            List<Word> band = candidates.stream()
                    .filter(word -> word.top() >= anchor.top() - 12 && word.top() <= anchor.top() + 130)
                    .toList();
            HeaderCells headerCells = headerCells(band);
            int score = headerCells.mapped().size();
            if (!headerCells.mapped().containsKey(Column.ITEM_NAME) || score < MIN_HEADER_FIELDS) continue;
            if (best == null || score > best.score())
                best = new Header(headerCells.mapped(), headerCells.physical(), score);
        }
        return best;
    }

    private static HeaderCells headerCells(List<Word> words) {
        List<Word> segments = words.stream().flatMap(word -> splitHeaderWord(word).stream())
                .sorted(Comparator.comparingInt(Word::left)).toList();
        Map<Column, HeaderCell> result = new EnumMap<>(Column.class);
        List<HeaderCell> ignored = new ArrayList<>();
        for (int start = 0; start < segments.size(); start++) {
            StringBuilder combined = new StringBuilder();
            int right = 0;
            int top = Integer.MAX_VALUE;
            double confidence = 0;
            for (int end = start; end < Math.min(segments.size(), start + 5); end++) {
                Word word = segments.get(end);
                if (end > start && (word.left() - right > 90
                        || Math.abs(word.top() - segments.get(start).top()) > 60)) break;
                if (end > start) combined.append(' ');
                combined.append(word.text());
                right = word.left() + word.width();
                top = Math.min(top, word.top());
                confidence += word.confidence();
                String normalized = SupplierInvoiceColumnConfig.normalize(combined.toString());
                Column column = SupplierInvoiceColumnConfig.match(normalized);
                boolean ignoredHeader = SupplierInvoiceColumnConfig.isIgnoredHeader(normalized);
                if (column == null && !ignoredHeader) continue;
                if (confidence / (end - start + 1) < MIN_FIELD_CONFIDENCE) continue;
                if (column != null && forbiddenHeaderQualifier(segments, start, column)) continue;
                HeaderCell candidate = new HeaderCell(column, segments.get(start).left(), right,
                        (segments.get(start).left() + right) / 2, top, confidence / (end - start + 1));
                if (ignoredHeader) {
                    ignored.add(candidate);
                    continue;
                }
                HeaderCell current = result.get(column);
                if (current == null || (candidate.right() - candidate.left() > current.right() - current.left())
                        || (candidate.right() - candidate.left() == current.right() - current.left()
                        && candidate.confidence() > current.confidence()))
                    result.put(column, candidate);
            }
        }
        List<HeaderCell> physical = new ArrayList<>(result.values());
        physical.addAll(ignored);
        int top = physical.stream().mapToInt(HeaderCell::top).min().orElse(0) - 20;
        int bottom = physical.stream().mapToInt(HeaderCell::top).max().orElse(0) + 20;
        int left = physical.stream().mapToInt(HeaderCell::left).min().orElse(0) - 300;
        int right = physical.stream().mapToInt(HeaderCell::right).max().orElse(0) + 100;
        double[] trend = headerTrend(physical);
        for (Word word : words) {
            int center = word.left() + word.width() / 2;
            if (word.top() < top || word.top() > bottom || center < left || center > right
                    || word.text().equals("|") || Math.abs(word.top() - (trend[0] * center + trend[1])) > 30)
                continue;
            boolean covered = physical.stream().anyMatch(cell -> center >= cell.left() && center <= cell.right());
            boolean headerFragment = result.values().stream()
                    .anyMatch(cell -> center >= cell.left() - 40 && center <= cell.right() + 40);
            if (!covered && !headerFragment)
                physical.add(new HeaderCell(null, word.left(), word.left() + word.width(), center,
                        word.top(), word.confidence()));
        }
        return new HeaderCells(Map.copyOf(result), List.copyOf(physical));
    }

    private static double[] headerTrend(List<HeaderCell> cells) {
        double meanX = cells.stream().mapToDouble(HeaderCell::center).average().orElse(0);
        double meanY = cells.stream().mapToDouble(HeaderCell::top).average().orElse(0);
        double numerator = 0;
        double denominator = 0;
        for (HeaderCell cell : cells) {
            numerator += (cell.center() - meanX) * (cell.top() - meanY);
            denominator += (cell.center() - meanX) * (cell.center() - meanX);
        }
        double slope = denominator == 0 ? 0 : numerator / denominator;
        return new double[] {slope, meanY - slope * meanX};
    }

    private static boolean forbiddenHeaderQualifier(List<Word> segments, int start, Column column) {
        if (start == 0) return false;
        Word previous = segments.get(start - 1);
        Word current = segments.get(start);
        if (current.left() - (previous.left() + previous.width()) > 75
                || Math.abs(current.top() - previous.top()) > 55) return false;
        String qualifier = SupplierInvoiceColumnConfig.normalize(previous.text());
        return column == Column.MRP && qualifier.equals("old")
                || column == Column.QTY && List.of("free", "f", "total").contains(qualifier);
    }

    private static List<Word> splitHeaderWord(Word word) {
        if (!word.text().contains("|")) return List.of(word);
        String[] parts = word.text().split("\\|", -1);
        int textLength = word.text().length();
        int offset = 0;
        List<Word> result = new ArrayList<>();
        for (String part : parts) {
            if (!part.isBlank()) {
                int left = word.left() + word.width() * offset / textLength;
                int width = Math.max(1, word.width() * part.length() / textLength);
                result.add(new Word(left, word.top(), width, word.height(), word.confidence(), part));
            }
            offset += part.length() + 1;
        }
        return result;
    }

    private static Map<Column, int[]> columnBounds(Header header) {
        List<HeaderCell> cells = header.physical().stream()
                .sorted(Comparator.comparingInt(HeaderCell::center)).toList();
        Map<Column, int[]> result = new EnumMap<>(Column.class);
        for (HeaderCell cell : header.cells().values()) {
            int previous = cells.stream().filter(candidate -> candidate.center() < cell.center())
                    .mapToInt(HeaderCell::center).max().orElse(cell.center()
                            - Math.max(60, cell.right() - cell.left()));
            int next = cells.stream().filter(candidate -> candidate.center() > cell.center())
                    .mapToInt(HeaderCell::center).min().orElse(cell.center() + (cell.center() - previous));
            result.put(cell.column(), new int[]{(previous + cell.center()) / 2, (cell.center() + next) / 2});
        }
        return result;
    }

    private static Word align(Word word, double rowSlope) {
        int center = word.left() + word.width() / 2;
        return new Word(word.left(), alignedTop(word.top(), center, rowSlope), word.width(),
                word.height(), word.confidence(), word.text());
    }

    private static int alignedTop(int top, int center, double rowSlope) {
        return (int) Math.round(top - rowSlope * center);
    }

    private static int midpoint(int first, int second) {
        return first + (second - first) / 2;
    }

    private static int typicalRowGap(List<RowAnchor> anchors) {
        List<Integer> gaps = new ArrayList<>();
        for (int index = 1; index < anchors.size(); index++) {
            int gap = anchors.get(index).top() - anchors.get(index - 1).top();
            if (gap > 0 && gap <= MAX_ITEM_ROW_GAP * 4) gaps.add(gap);
        }
        if (gaps.isEmpty()) return MAX_ITEM_ROW_GAP;
        gaps.sort(Integer::compareTo);
        return gaps.get(gaps.size() / 2);
    }

    private static List<RowAnchor> groupDescriptionRows(List<Word> words) {
        List<RowAnchor> anchors = new ArrayList<>();
        for (Word word : words) {
            if (anchors.isEmpty() || word.top() - anchors.get(anchors.size() - 1).lastTop() > 18) {
                anchors.add(new RowAnchor(new ArrayList<>(List.of(word)), word.top(), word.top()));
                continue;
            }
            RowAnchor previous = anchors.remove(anchors.size() - 1);
            List<Word> group = new ArrayList<>(previous.words());
            group.add(word);
            anchors.add(new RowAnchor(group, previous.top(), word.top()));
        }
        return List.copyOf(anchors);
    }

    private static String itemName(List<Word> words) {
        return itemName(join(words));
    }

    private static String itemName(String text) {
        String value = text == null ? "" : text.replaceAll("\\s+", " ").replaceAll("^[|\\s]+|[|\\s]+$", "").trim();
        int separator = value.lastIndexOf('|');
        if (separator > 0 && parseAmount(value.substring(separator + 1)) != null)
            value = value.substring(0, separator).trim();
        return value.isBlank() ? null : value;
    }

    private static boolean inside(Word word, int[] bounds) {
        return bounds != null && word.left() + word.width() / 2 >= bounds[0]
                && word.left() + word.width() / 2 < bounds[1];
    }

    private static ParsedTable mergeTables(ParsedTable preferred, ParsedTable alternate) {
        List<ParsedLine> result = new ArrayList<>();
        for (int index = 0; index < preferred.lines().size(); index++) {
            ParsedLine first = preferred.lines().get(index);
            ParsedLine second = alternate.lines().get(index);
            SupplierPdfLine a = first.line();
            SupplierPdfLine b = second.line();
            Map<Column, Double> confidence = new EnumMap<>(Column.class);
            SupplierPdfLine merged = new SupplierPdfLine(
                    choose(a.itemName(), b.itemName(), Column.ITEM_NAME, first, second, confidence),
                    choose(a.qty(), b.qty(), Column.QTY, first, second, confidence),
                    choose(a.batchNo(), b.batchNo(), Column.BATCH_NO, first, second, confidence),
                    choose(a.expiryDate(), b.expiryDate(), Column.EXPIRY_DATE, first, second, confidence),
                    choose(a.mrp(), b.mrp(), Column.MRP, first, second, confidence),
                    choose(a.rate(), b.rate(), Column.RATE, first, second, confidence),
                    choose(a.hsnCode(), b.hsnCode(), Column.HSN_CODE, first, second, confidence),
                    choose(a.totalAmount(), b.totalAmount(), Column.TOTAL_AMOUNT, first, second, confidence));
            result.add(new ParsedLine(merged, confidence));
        }
        return new ParsedTable(List.copyOf(result), preferred.score());
    }

    private static List<Word> mergeWords(List<Word> preferred, List<Word> alternate) {
        List<Word> result = new ArrayList<>(preferred);
        for (Word candidate : alternate) {
            int overlap = -1;
            for (int index = 0; index < result.size(); index++) {
                Word current = result.get(index);
                boolean sameRegion = Math.abs(current.top() - candidate.top())
                        <= Math.max(12, Math.min(current.height(), candidate.height()));
                boolean sameColumn = Math.abs((current.left() + current.width() / 2)
                        - (candidate.left() + candidate.width() / 2))
                        <= Math.max(12, Math.min(current.width(), candidate.width()) / 2);
                if (sameRegion && sameColumn) {
                    overlap = index;
                    break;
                }
            }
            if (overlap < 0) {
                result.add(candidate);
            } else if (candidate.confidence() > result.get(overlap).confidence()) {
                result.set(overlap, candidate);
            }
        }
        return List.copyOf(result);
    }

    private static <T> T choose(
            T firstValue, T secondValue, Column column, ParsedLine first, ParsedLine second,
            Map<Column, Double> resultConfidence) {
        double firstConfidence = first.confidence().getOrDefault(column, 0.0);
        double secondConfidence = second.confidence().getOrDefault(column, 0.0);
        boolean useSecond = firstValue == null || (secondValue != null && secondConfidence > firstConfidence);
        resultConfidence.put(column, useSecond ? secondConfidence : firstConfidence);
        return useSecond ? secondValue : firstValue;
    }

    private static List<Word> parseTsv(String tsv) {
        List<Word> words = new ArrayList<>();
        String[] lines = tsv.split("\\R");
        for (int index = 1; index < lines.length; index++) {
            String[] columns = lines[index].split("\\t", 12);
            if (columns.length < 12 || !"5".equals(columns[0]) || columns[11].isBlank()) continue;
            try {
                double confidence = Double.parseDouble(columns[10]);
                if (confidence < 0) continue;
                words.add(new Word(Integer.parseInt(columns[6]), Integer.parseInt(columns[7]),
                        Integer.parseInt(columns[8]), Integer.parseInt(columns[9]), confidence,
                        columns[11].trim()));
            } catch (NumberFormatException ignored) {
                continue;
            }
        }
        return List.copyOf(words);
    }

    private static String join(List<Word> words) {
        return words.stream().sorted(Comparator.comparingInt(Word::top).thenComparingInt(Word::left))
                .map(Word::text)
                .reduce((first, second) -> first + " " + second).orElse("");
    }

    private static String joinCell(List<Word> words) {
        return words.stream().sorted(Comparator.comparingInt(Word::left).thenComparingInt(Word::top))
                .map(Word::text)
                .reduce((first, second) -> first + " " + second).orElse("");
    }

    private static String trustedText(CellValue value) {
        return value.confidence() < MIN_VALUE_CONFIDENCE ? "" : value.text();
    }

    private static double averageConfidence(List<Word> words) {
        return words.stream().filter(word -> !word.text().matches("\\p{Punct}+"))
                .mapToDouble(Word::confidence).average().orElse(0);
    }

    private static Integer parseInteger(String text) {
        if (text == null) return null;
        String value = text.replaceAll("[\\s|]", "");
        if (!value.matches("\\d{1,7}")) return null;
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static String parseCode(String text) {
        String value = text == null ? "" : text.replaceAll("[\\s|]", "");
        return value.isBlank() ? null : value;
    }

    private static String parseHsn(String text) {
        String value = text == null ? "" : text.replaceAll("\\s", "").replaceAll("^[|]+|[|]+$", "");
        return HSN.matcher(value).matches() ? value : null;
    }

    private static BigDecimal parseAmount(String text) {
        if (text == null) return null;
        String value = text.replaceAll("[\\s|₹]", "");
        if (value.matches("-?\\d{1,3}(,\\d{3})+(\\.\\d+)?"))
            value = value.replace(",", "");
        else if (value.matches("-?\\d+,\\d{1,2}"))
            value = value.replace(',', '.');
        else if (value.matches("-?\\d+:\\d{1,2}"))
            value = value.replace(':', '.');
        else if (!value.matches("-?\\d+(\\.\\d+)?"))
            return null;
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    static LocalDate parseExpiry(String text) {
        if (text == null) return null;
        String value = text.replaceAll("[\\s|]", "");
        Matcher expiry = EXPIRY.matcher(value);
        if (expiry.matches()) {
            try {
                int month = Integer.parseInt(expiry.group(1));
                int year = Integer.parseInt(expiry.group(2));
                if (year < 100) year += year < 70 ? 2000 : 1900;
                return YearMonth.of(year, month).atEndOfMonth();
            } catch (RuntimeException exception) {
                return null;
            }
        }
        Matcher fullDate = FULL_DATE.matcher(value);
        if (!fullDate.matches()) return null;
        int year = Integer.parseInt(fullDate.group(3));
        if (year < 100) year += year < 70 ? 2000 : 1900;
        for (DateTimeFormatter formatter : List.of(
                DateTimeFormatter.ofPattern("d-M-uuuu", Locale.ROOT),
                DateTimeFormatter.ofPattern("d/M/uuuu", Locale.ROOT))) {
            try {
                return LocalDate.parse(fullDate.group(1) + "-" + fullDate.group(2) + "-" + year, formatter);
            } catch (DateTimeParseException ignored) {
                continue;
            }
        }
        return null;
    }

    private record Word(int left, int top, int width, int height, double confidence, String text) {}
    private record HeaderCell(Column column, int left, int right, int center, int top, double confidence) {}
    private record Header(Map<Column, HeaderCell> cells, List<HeaderCell> physical, int score) {}
    private record HeaderCells(Map<Column, HeaderCell> mapped, List<HeaderCell> physical) {}
    private record RowAnchor(List<Word> words, int top, int lastTop) {}
    private record CellValue(String text, double confidence) {}
    private record ParsedLine(SupplierPdfLine line, Map<Column, Double> confidence) {}
    private record ParsedTable(List<ParsedLine> lines, int score) {}
}
