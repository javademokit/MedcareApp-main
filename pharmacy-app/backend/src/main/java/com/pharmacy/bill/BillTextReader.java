package com.pharmacy.bill;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Gets the text out of a bill.
 * PDF with a text layer -> PDFBox. Scanned PDF or photo -> Tesseract OCR (brew install tesseract).
 */
@Component
public class BillTextReader {
	private static final Logger log = LoggerFactory.getLogger(BillTextReader.class);
	public static final int MAX_PDF_PAGES = 6;
	private static final int MIN_TEXT_CHARS = 40;

	@Value("${pharmacy.ocr.tesseract-command:}")
	private String tesseractPath;

	public record Result(String text, String method, int pages) {}

	public static boolean isPdf(String fileName, String contentType) {
		String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
		return name.endsWith(".pdf") || "application/pdf".equalsIgnoreCase(contentType);
	}

	/** Number of pages, so a long invoice is refused instead of silently cut short. */
	public int pageCount(byte[] bytes) {
		try (PDDocument doc = Loader.loadPDF(bytes)) {
			return doc.getNumberOfPages();
		} catch (IOException e) {
			throw new BillExtractionException(HttpStatus.BAD_REQUEST, "This PDF could not be opened. It may be damaged or password protected.");
		}
	}

	/** Text of a PDF that has a real text layer, or null for a scanned PDF / unreadable file. */
	public String pdfTextLayer(byte[] bytes) {
		try (PDDocument doc = Loader.loadPDF(bytes)) {
			PDFTextStripper stripper = new PDFTextStripper();
			stripper.setSortByPosition(true);
			stripper.setStartPage(1);
			stripper.setEndPage(Math.min(doc.getNumberOfPages(), MAX_PDF_PAGES));
			String text = stripper.getText(doc);
			return text != null && text.replaceAll("\\s+", "").length() >= MIN_TEXT_CHARS ? text.trim() : null;
		} catch (IOException e) {
			return null;
		}
	}

	/**
	 * The bill as JPEG images for a vision model: the photo itself, or each page of a PDF.
	 * Scaled so the long side is at most 1600 px (enough to read small print, fast to process).
	 */
	public List<byte[]> pageImages(byte[] bytes, String fileName, String contentType, int maxPages) {
		return pageImages(bytes, fileName, contentType, maxPages, 0, 0, 1, 1);
	}

	/** The same part of every page (fractions of width and height), rendered larger so small print is clearer. */
	public List<byte[]> pageImages(byte[] bytes, String fileName, String contentType, int maxPages,
			double left, double top, double right, double bottom) {
		boolean whole = left == 0 && top == 0 && right == 1 && bottom == 1;
		List<BufferedImage> pages = new ArrayList<>();
		try {
			if (isPdf(fileName, contentType)) {
				try (PDDocument doc = Loader.loadPDF(bytes)) {
					PDFRenderer renderer = new PDFRenderer(doc);
					int n = Math.min(doc.getNumberOfPages(), maxPages);
					for (int i = 0; i < n; i++) pages.add(renderer.renderImageWithDPI(i, whole ? 170 : 250, ImageType.RGB));
				}
			} else {
				BufferedImage img = ImageIO.read(new java.io.ByteArrayInputStream(bytes));
				if (img == null) {
					throw new BillExtractionException(HttpStatus.BAD_REQUEST,
							"This image format can't be read. Upload a PDF, JPG or PNG (HEIC photos: export as JPG first).");
				}
				pages.add(img);
			}
			List<byte[]> out = new ArrayList<>();
			for (BufferedImage p : pages) {
				int x = (int) (p.getWidth() * left), y = (int) (p.getHeight() * top);
				int w = Math.max(1, (int) (p.getWidth() * right) - x), h = Math.max(1, (int) (p.getHeight() * bottom) - y);
				out.add(jpeg(scale(whole ? p : p.getSubimage(x, y, w, h), 1600)));
			}
			return out;
		} catch (IOException e) {
			throw new BillExtractionException(HttpStatus.BAD_REQUEST, "This file could not be opened as a bill image.");
		}
	}

	/** Whole pages with the printed rows levelled; on a tilted photo the model otherwise slips into the next row. */
	public List<byte[]> straightPages(byte[] bytes, String fileName, String contentType, int maxPages) {
		List<byte[]> out = new ArrayList<>();
		try {
			for (byte[] page : pageImages(bytes, fileName, contentType, maxPages)) out.add(jpeg(straight(page)));
		} catch (IOException e) {
			throw new BillExtractionException(HttpStatus.BAD_REQUEST, "This file could not be opened as a bill image.");
		}
		return out;
	}

	/** One page's item table, straightened: left part (quantities), right part (batch to total), and the last column alone. */
	public record TableImages(byte[] left, byte[] rows, byte[] lastColumn) {}

	public List<TableImages> tableImages(byte[] bytes, String fileName, String contentType, int maxPages) {
		List<TableImages> out = new ArrayList<>();
		try {
			List<byte[]> left = pageImages(bytes, fileName, contentType, maxPages, 0, 0.10, 0.60, 0.999);
			List<byte[]> right = pageImages(bytes, fileName, contentType, maxPages, 0.40, 0.10, 1, 0.999);
			for (int i = 0; i < right.size(); i++) {
				BufferedImage table = straight(right.get(i));
				int x = table.getWidth() / 2; // wide enough when HSN follows the total, or the photo has background
				out.add(new TableImages(jpeg(straight(left.get(i))), jpeg(table), jpeg(table.getSubimage(x, 0, table.getWidth() - x, table.getHeight()))));
			}
		} catch (IOException e) {
			throw new BillExtractionException(HttpStatus.BAD_REQUEST, "This file could not be opened as a bill image.");
		}
		return out;
	}

	/** The batch, expiry and MRP columns of one page, straightened; a narrow part, so the print is larger. */
	public byte[] middleImage(byte[] bytes, String fileName, String contentType, int maxPages, int page) {
		try {
			BufferedImage part = straight(pageImages(bytes, fileName, contentType, maxPages, 0.40, 0.10, 0.80, 0.65).get(page));
			return jpeg(part.getWidth() >= 1200 ? part : enlarge(part, 1200.0 / part.getWidth()));
		} catch (IOException e) {
			throw new BillExtractionException(HttpStatus.BAD_REQUEST, "This file could not be opened as a bill image.");
		}
	}

	private static BufferedImage enlarge(BufferedImage src, double by) {
		BufferedImage dst = new BufferedImage((int) (src.getWidth() * by), (int) (src.getHeight() * by), BufferedImage.TYPE_INT_RGB);
		java.awt.Graphics2D g = dst.createGraphics();
		g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		g.drawImage(src, 0, 0, dst.getWidth(), dst.getHeight(), null);
		g.dispose();
		return dst;
	}

	private static BufferedImage straight(byte[] jpg) throws IOException {
		BufferedImage image = ImageIO.read(new java.io.ByteArrayInputStream(jpg));
		return rotate(image, tilt(image));
	}

	/** Slope of the printed rows in degrees: the angle at which the lines of text stack up most sharply. */
	static double tilt(BufferedImage src) {
		int w = 700, h = Math.max(1, (int) Math.round(src.getHeight() * 700.0 / src.getWidth())), k = 10;
		BufferedImage small = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
		java.awt.Graphics2D g = small.createGraphics();
		g.drawImage(src.getScaledInstance(w, h, java.awt.Image.SCALE_AREA_AVERAGING), 0, 0, null);
		g.dispose();
		var px = small.getRaster();
		long[][] sum = new long[h + 1][w + 1];
		for (int y = 0; y < h; y++)
			for (int x = 0; x < w; x++)
				sum[y + 1][x + 1] = px.getSample(x, y, 0) + sum[y][x + 1] + sum[y + 1][x] - sum[y][x];
		List<int[]> ink = new ArrayList<>();
		for (int y = Math.max(k, h * TILT_TOP / 100); y < Math.min(h - k, h * TILT_BOTTOM / 100); y++)
			for (int x = k; x < w * 9 / 10; x++) {
				double mean = (sum[y + k][x + k] - sum[y - k][x + k] - sum[y + k][x - k] + sum[y - k][x - k]) / (4.0 * k * k);
				if (mean > 90 && px.getSample(x, y, 0) < mean * 0.85) ink.add(new int[]{x, y});
			}
		double best = 0, bestScore = -1;
		for (int step = -60; step <= 60; step++) {
			double slope = Math.tan(Math.toRadians(step / 10.0));
			int[] rows = new int[2 * h];
			for (int[] p : ink) {
				int r = (int) Math.round(p[1] - (p[0] - w / 2.0) * slope) + h / 2;
				if (r >= 0 && r < rows.length) rows[r]++;
			}
			double score = 0;
			for (int i = 1; i < rows.length; i++) score += Math.pow(rows[i] - rows[i - 1], 2);
			if (score > bestScore) { bestScore = score; best = step / 10.0; }
		}
		return best;
	}

	private static final int TILT_TOP = 16, TILT_BOTTOM = 45;

	private static BufferedImage rotate(BufferedImage src, double degrees) {
		BufferedImage dst = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_RGB);
		java.awt.Graphics2D g = dst.createGraphics();
		g.setColor(java.awt.Color.WHITE);
		g.fillRect(0, 0, dst.getWidth(), dst.getHeight());
		g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		g.rotate(Math.toRadians(-degrees), src.getWidth() / 2.0, src.getHeight() / 2.0);
		g.drawImage(src, 0, 0, null);
		g.dispose();
		return dst;
	}

	private static BufferedImage scale(BufferedImage src, int maxSide) {
		int w = src.getWidth(), h = src.getHeight();
		double f = Math.min(1.0, (double) maxSide / Math.max(w, h));
		int nw = Math.max(1, (int) Math.round(w * f)), nh = Math.max(1, (int) Math.round(h * f));
		BufferedImage dst = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
		java.awt.Graphics2D g = dst.createGraphics();
		g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		g.setColor(java.awt.Color.WHITE);
		g.fillRect(0, 0, nw, nh);
		g.drawImage(src, 0, 0, nw, nh, null);
		g.dispose();
		return dst;
	}

	private static byte[] jpeg(BufferedImage img) throws IOException {
		java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
		ImageIO.write(img, "jpg", out);
		return out.toByteArray();
	}

	public Result read(byte[] bytes, String fileName, String contentType) {
		String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
		boolean pdf = name.endsWith(".pdf") || "application/pdf".equalsIgnoreCase(contentType);
		return pdf ? readPdf(bytes) : readImage(bytes, name);
	}

	private Result readPdf(byte[] bytes) {
		try (PDDocument doc = Loader.loadPDF(bytes)) {
			int pages = Math.min(doc.getNumberOfPages(), MAX_PDF_PAGES);
			PDFTextStripper stripper = new PDFTextStripper();
			stripper.setSortByPosition(true);
			stripper.setStartPage(1);
			stripper.setEndPage(pages);
			String text = stripper.getText(doc);
			if (text != null && text.replaceAll("\\s+", "").length() >= MIN_TEXT_CHARS) {
				return new Result(text.trim(), "PDF text", pages);
			}
			// scanned PDF: render each page and OCR it
			PDFRenderer renderer = new PDFRenderer(doc);
			StringBuilder all = new StringBuilder();
			for (int i = 0; i < pages; i++) {
				BufferedImage img = renderer.renderImageWithDPI(i, 250, ImageType.GRAY);
				all.append(ocr(img)).append('\n');
			}
			return new Result(all.toString().trim(), "OCR (scanned PDF)", pages);
		} catch (IOException e) {
			throw new BillExtractionException(HttpStatus.BAD_REQUEST, "This PDF could not be opened. It may be damaged or password protected.");
		}
	}

	private Result readImage(byte[] bytes, String name) {
		try {
			BufferedImage img = ImageIO.read(new java.io.ByteArrayInputStream(bytes));
			if (img == null) {
				throw new BillExtractionException(HttpStatus.BAD_REQUEST,
						"This image format can't be read. Upload a PDF, JPG or PNG (HEIC photos: export as JPG first).");
			}
			return new Result(ocr(img).trim(), "OCR (image)", 1);
		} catch (IOException e) {
			throw new BillExtractionException(HttpStatus.BAD_REQUEST, "This image could not be read.");
		}
	}

	private String ocr(BufferedImage img) {
		Path tmp = null;
		try {
			tmp = Files.createTempFile("pharmacy-bill-", ".png");
			ImageIO.write(img, "png", tmp.toFile());
			ProcessBuilder pb = new ProcessBuilder(tesseract(), tmp.toString(), "stdout", "--psm", "6");
			pb.redirectErrorStream(false);
			Process p = pb.start();
			byte[] out = p.getInputStream().readAllBytes();
			if (!p.waitFor(90, TimeUnit.SECONDS)) {
				p.destroyForcibly();
				throw new BillExtractionException(HttpStatus.GATEWAY_TIMEOUT, "Reading the image took too long. Try a smaller or clearer photo.");
			}
			return new String(out, StandardCharsets.UTF_8);
		} catch (IOException e) {
			log.warn("Tesseract OCR failed", e);
			throw new BillExtractionException(HttpStatus.SERVICE_UNAVAILABLE,
					"Text recognition (Tesseract) is not available. Install it with: brew install tesseract");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new BillExtractionException(HttpStatus.SERVICE_UNAVAILABLE, "Reading the image was interrupted.");
		} finally {
			if (tmp != null) try { Files.deleteIfExists(tmp); } catch (IOException ignored) { }
		}
	}

	/** Configured path, else the usual Homebrew / Linux locations, else whatever is on PATH. */
	private String tesseract() {
		if (tesseractPath != null && !tesseractPath.isBlank() && !"tesseract".equals(tesseractPath.trim())) return tesseractPath;
		List<String> candidates = new ArrayList<>(List.of("/opt/homebrew/bin/tesseract", "/usr/local/bin/tesseract", "/usr/bin/tesseract"));
		for (String c : candidates) if (new File(c).canExecute()) return c;
		return "tesseract";
	}
}
