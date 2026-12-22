package com.medora.kafka.medoraAI.bill;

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
	private static final int MAX_PDF_PAGES = 5;
	private static final int MIN_TEXT_CHARS = 40;

	@Value("${medora.bill.tesseract-path:}")
	private String tesseractPath;

	public record Result(String text, String method, int pages) {}

	public static boolean isPdf(String fileName, String contentType) {
		String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
		return name.endsWith(".pdf") || "application/pdf".equalsIgnoreCase(contentType);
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
		List<BufferedImage> pages = new ArrayList<>();
		try {
			if (isPdf(fileName, contentType)) {
				try (PDDocument doc = Loader.loadPDF(bytes)) {
					PDFRenderer renderer = new PDFRenderer(doc);
					int n = Math.min(doc.getNumberOfPages(), maxPages);
					for (int i = 0; i < n; i++) pages.add(renderer.renderImageWithDPI(i, 170, ImageType.RGB));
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
			for (BufferedImage p : pages) out.add(jpeg(scale(p, 1600)));
			return out;
		} catch (IOException e) {
			throw new BillExtractionException(HttpStatus.BAD_REQUEST, "This file could not be opened as a bill image.");
		}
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
			tmp = Files.createTempFile("medora-bill-", ".png");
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
		if (tesseractPath != null && !tesseractPath.isBlank()) return tesseractPath;
		List<String> candidates = new ArrayList<>(List.of("/opt/homebrew/bin/tesseract", "/usr/local/bin/tesseract", "/usr/bin/tesseract"));
		for (String c : candidates) if (new File(c).canExecute()) return c;
		return "tesseract";
	}
}
