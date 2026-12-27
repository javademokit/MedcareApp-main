package com.pharmacy.billtext;

import com.pharmacy.bill.BillExtractionException;
import com.pharmacy.bill.BillTextReader;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Reads the text of a scanned PDF or photo with Tesseract only (no AI, no internet).
 * Shadows are removed, the page is levelled, flattened and enlarged first; without that, most of a photographed bill is misread.
 */
@Component
@Slf4j
class BillOcr {
    private static final int WIDTH = 3200;
    /** Amounts, HSN codes, dates and expiries: the reading that finds most of them is the best one. */
    private static final Pattern BILL_VALUE = Pattern.compile("\\b(\\d+\\.\\d{2}|\\d{8}|\\d{1,2}[/-]\\d{2}([/-]\\d{2,4})?)\\b");

    private final String command;

    BillOcr(@Value("${pharmacy.ocr.tesseract-command:tesseract}") String command) {
        this.command = command;
    }

    /** What was read on one page: its text line by line, and its item table (null when none was found). */
    record Read(String text, BillTable table) {}

    /** One result per page. */
    List<Read> read(byte[] bytes, boolean pdf) {
        List<Read> out = new ArrayList<>();
        for (BufferedImage page : pages(bytes, pdf)) out.add(readPage(page));
        return out;
    }

    static BufferedImage cleaned(BufferedImage page) {
        BufferedImage gray = new BufferedImage(page.getWidth(), page.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = gray.createGraphics();
        g.drawImage(page, 0, 0, Color.WHITE, null);
        g.dispose();
        return level(onlyPaper(page, withoutShadows(gray)));
    }

    private Read readPage(BufferedImage page) {
        BufferedImage clean = cleaned(page);
        BillPage flat = BillPage.of(clean).flat();
        List<String> texts = Stream.of(clean, flat.image()).parallel().map(image -> tesseract(image, image == clean ? 6 : 4)).toList();
        flat.eraseRowLines(0, flat.h, 150);
        BillTable table = null;
        try {
            table = BillTable.read(this, flat, words(flat.image(), 6, null), false);
        } catch (IndexOutOfBoundsException | IllegalArgumentException | ArithmeticException e) {
            log.warn("The item table of this bill could not be laid out; its text is still returned", e);
        }
        return new Read(values(texts.get(0)) > values(texts.get(1)) ? texts.get(0) : texts.get(1), table);
    }

    private static long values(String text) {
        return BILL_VALUE.matcher(text).results().count();
    }

    static List<BufferedImage> pages(byte[] bytes, boolean pdf) {
        List<BufferedImage> out = new ArrayList<>();
        try {
            if (!pdf) {
                BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
                if (image == null)
                    throw new BillExtractionException(HttpStatus.BAD_REQUEST, "This file can't be read. Upload a PDF, JPG or PNG.");
                out.add(image);
                return out;
            }
            try (PDDocument doc = Loader.loadPDF(bytes)) {
                if (doc.getNumberOfPages() > BillTextReader.MAX_PDF_PAGES)
                    throw new BillExtractionException(HttpStatus.BAD_REQUEST, "This PDF has " + doc.getNumberOfPages()
                            + " pages; up to " + BillTextReader.MAX_PDF_PAGES + " can be read. Split it and upload the parts.");
                PDFRenderer renderer = new PDFRenderer(doc);
                for (int i = 0; i < doc.getNumberOfPages(); i++) {
                    BufferedImage photo = onlyPhoto(doc.getPage(i));
                    out.add(photo != null ? photo : renderer.renderImageWithDPI(i, 250, ImageType.RGB));
                }
            }
            return out;
        } catch (IOException e) {
            throw new BillExtractionException(HttpStatus.BAD_REQUEST, "This file could not be opened. It may be damaged or password protected.");
        }
    }

    /** The photo itself when a page holds nothing but one photo: redrawing it on the page would only blur it. */
    private static BufferedImage onlyPhoto(PDPage page) throws IOException {
        if (page.getRotation() != 0 || page.getResources() == null) return null;
        PDImageXObject photo = null;
        for (COSName name : page.getResources().getXObjectNames()) {
            PDXObject object = page.getResources().getXObject(name);
            if (!(object instanceof PDImageXObject image) || photo != null) return null;
            photo = image;
        }
        if (photo == null || photo.getWidth() < 1000) return null;
        BufferedImage in = photo.getImage(), out = new BufferedImage(in.getWidth(), in.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(in, 0, 0, Color.WHITE, null);
        g.dispose();
        return out;
    }

    /** Divides every point by the brightness of the paper around it, so the paper becomes evenly white. */
    static BufferedImage withoutShadows(BufferedImage gray) {
        int w = gray.getWidth(), h = gray.getHeight(), k = Math.max(4, w / 200);
        int bw = (w + k - 1) / k, bh = (h + k - 1) / k;
        int[] px = gray.getRaster().getSamples(0, 0, w, h, 0, (int[]) null);
        double[][] paper = new double[bh][bw];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) paper[y / k][x / k] = Math.max(paper[y / k][x / k], px[y * w + x]);
        paper = around(around(paper, 1, true), 2, false);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                double fy = Math.max(0, Math.min(bh - 1, (y + 0.5) / k - 0.5)), fx = Math.max(0, Math.min(bw - 1, (x + 0.5) / k - 0.5));
                int y0 = (int) fy, x0 = (int) fx, y1 = Math.min(bh - 1, y0 + 1), x1 = Math.min(bw - 1, x0 + 1);
                double light = (paper[y0][x0] * (x0 + 1 - fx) + paper[y0][x1] * (fx - x0)) * (y0 + 1 - fy)
                        + (paper[y1][x0] * (x0 + 1 - fx) + paper[y1][x1] * (fx - x0)) * (fy - y0);
                px[y * w + x] = (int) Math.min(255, px[y * w + x] * 255 / Math.max(1, light));
            }
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        out.getRaster().setSamples(0, 0, w, h, 0, px);
        return out;
    }

    /** Whitens the table, cloth or hand around a photographed bill: paper is bright in red, green and blue, those are not. */
    static BufferedImage onlyPaper(BufferedImage page, BufferedImage clean) {
        int w = page.getWidth(), h = page.getHeight(), k = Math.max(4, w / 100);
        int bw = (w + k - 1) / k, bh = (h + k - 1) / k;
        double[][] light = new double[bh][bw];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int rgb = page.getRGB(x, y);
                int least = Math.min(rgb >> 16 & 255, Math.min(rgb >> 8 & 255, rgb & 255));
                light[y / k][x / k] = Math.max(light[y / k][x / k], least);
            }
        light = around(light, 1, false);
        double[] sorted = java.util.Arrays.stream(light).flatMapToDouble(java.util.Arrays::stream).sorted().toArray();
        double paper = sorted[sorted.length * 9 / 10] * 0.62;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) if (light[y / k][x / k] < paper) clean.getRaster().setSample(x, y, 0, 255);
        return clean;
    }

    /** The highest or the average value of the neighbouring blocks. */
    private static double[][] around(double[][] in, int r, boolean highest) {
        int h = in.length, w = in[0].length;
        double[][] out = new double[h][w];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                double max = 0, sum = 0;
                int n = 0;
                for (int j = Math.max(0, y - r); j <= Math.min(h - 1, y + r); j++)
                    for (int i = Math.max(0, x - r); i <= Math.min(w - 1, x + r); i++) {
                        max = Math.max(max, in[j][i]);
                        sum += in[j][i];
                        n++;
                    }
                out[y][x] = highest ? max : sum / n;
            }
        return out;
    }

    /** Turns the page so the printed rows are level, and enlarges it. */
    private static BufferedImage level(BufferedImage src) {
        double by = Math.max(1, (double) WIDTH / src.getWidth()), angle = tilt(src);
        BufferedImage out = new BufferedImage((int) (src.getWidth() * by), (int) (src.getHeight() * by), BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = out.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, out.getWidth(), out.getHeight());
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.rotate(Math.toRadians(-angle), out.getWidth() / 2.0, out.getHeight() / 2.0);
        g.scale(by, by);
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return out;
    }

    /** Slope of the printed rows in degrees (-6 to 6): at the right angle the rows of ink stack up most sharply. */
    static double tilt(BufferedImage clean) {
        int w = clean.getWidth(), h = clean.getHeight();
        List<int[]> ink = new ArrayList<>();
        int step = Math.max(1, w / 1600);
        for (int y = h * 12 / 100; y < h * 60 / 100; y += step)
            for (int x = w * 12 / 100; x < w * 90 / 100; x += step)
                if (clean.getRaster().getSample(x, y, 0) < 150) ink.add(new int[]{x, y});
        double best = 0, bestScore = -1;
        for (int tenth = -60; tenth <= 60; tenth++) {
            double slope = Math.tan(Math.toRadians(tenth / 10.0));
            int[] rows = new int[2 * h / step + 2];
            for (int[] p : ink) {
                int r = (int) Math.round((p[1] - (p[0] - w / 2.0) * slope + h / 2.0) / step);
                if (r >= 0 && r < rows.length) rows[r]++;
            }
            double score = 0;
            for (int i = 1; i < rows.length; i++) score += Math.pow(rows[i] - rows[i - 1], 2);
            if (score > bestScore) {
                bestScore = score;
                best = tenth / 10.0;
            }
        }
        return best;
    }

    /** One printed word and where it stands. */
    record Word(String text, int x0, int y0, int x1, int y1, double sure, int line) {
        double middle() {
            return (y0 + y1) / 2.0;
        }
    }

    List<Word> words(BufferedImage image, int layout, String onlyThese) {
        List<Word> out = new ArrayList<>();
        for (String row : tesseract(image, layout, onlyThese, true).split("\n")) {
            String[] f = row.split("\t", -1);
            if (f.length < 12 || !"5".equals(f[0]) || f[11].isBlank()) continue;
            int x = Integer.parseInt(f[6]), y = Integer.parseInt(f[7]);
            out.add(new Word(f[11].strip(), x, y, x + Integer.parseInt(f[8]), y + Integer.parseInt(f[9]), Double.parseDouble(f[10]),
                    Integer.parseInt(f[2]) * 1_000_000 + Integer.parseInt(f[3]) * 1000 + Integer.parseInt(f[4])));
        }
        return out;
    }

    private String tesseract(BufferedImage image, int layout) {
        return tesseract(image, layout, null, false);
    }

    private String tesseract(BufferedImage image, int layout, String onlyThese, boolean places) {
        Path picture = null, text = null;
        try {
            picture = Files.createTempFile("bill-text-", ".png");
            text = Files.createTempFile("bill-text-", ".txt");
            ImageIO.write(image, "png", picture.toFile());
            List<String> call = new ArrayList<>(List.of(program(), picture.toString(), "stdout", "--dpi", "300", "--psm", String.valueOf(layout)));
            if (onlyThese != null) call.addAll(List.of("-c", "tessedit_char_whitelist=" + onlyThese));
            if (places) call.add("tsv");
            ProcessBuilder start = new ProcessBuilder(call);
            start.environment().put("OMP_THREAD_LIMIT", "1"); // several readings run side by side
            Process p = start.redirectOutput(text.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (!p.waitFor(90, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new BillExtractionException(HttpStatus.GATEWAY_TIMEOUT, "Reading the bill took too long. Try a smaller or clearer photo.");
            }
            if (p.exitValue() != 0) throw new BillExtractionException(HttpStatus.BAD_GATEWAY, "Tesseract could not read this bill.");
            return Files.readString(text, StandardCharsets.UTF_8).replace("\f", "").replace("\r", "").strip(); // Windows ends lines with \r\n
        } catch (IOException e) {
            throw new BillExtractionException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Text recognition (Tesseract) is not installed. On Windows run the Zavetra patch again; on a Mac run: brew install tesseract");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BillExtractionException(HttpStatus.SERVICE_UNAVAILABLE, "Reading the bill was interrupted.");
        } finally {
            for (Path file : new Path[]{picture, text})
                if (file != null) try { Files.deleteIfExists(file); } catch (IOException ignored) { }
        }
    }

    /** The configured program, else the usual Mac and Linux places (IntelliJ does not know the Homebrew folder). */
    private String program() {
        if (!command.isBlank() && !"tesseract".equals(command.trim())) return command.trim();
        for (String path : List.of("/opt/homebrew/bin/tesseract", "/usr/local/bin/tesseract", "/usr/bin/tesseract"))
            if (new File(path).canExecute()) return path;
        return "tesseract";
    }
}
