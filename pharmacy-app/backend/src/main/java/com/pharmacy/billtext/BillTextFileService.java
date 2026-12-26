package com.pharmacy.billtext;

import com.pharmacy.bill.BillExtractionException;
import com.pharmacy.bill.BillTextReader;
import com.pharmacy.common.ApiException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Reads a supplier bill (PDF or photo) and stores its text in a text file. No AI is used:
 * a digital PDF gives its own text, a scan or photo is read with Tesseract OCR.
 * It never touches stock, purchases or the database.
 */
@Service
public class BillTextFileService {
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final BillTextReader textReader;
    private final BillOcr ocr;
    private final Path folder;

    BillTextFileService(BillTextReader textReader, BillOcr ocr, @Value("${pharmacy.bill-text.folder:bill-text}") String folder) {
        this.textReader = textReader;
        this.ocr = ocr;
        this.folder = Path.of(folder).toAbsolutePath().normalize();
    }

    /** The stored text file and what it holds. */
    public record Result(Path file, boolean exact, List<BillOcr.Read> pages) {}

    /** Extracts the text of the bill, writes it to a new text file and returns that file. */
    public Path extractToTextFile(MultipartFile file) {
        return extract(file).file();
    }

    /** The same, together with the item table for the screen. */
    public Result extract(MultipartFile file) {
        if (file == null || file.isEmpty()) throw ApiException.bad("Choose a supplier invoice PDF or photo.");
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw ApiException.bad("Could not read the uploaded file.");
        }
        String name = file.getOriginalFilename();
        boolean pdf = BillTextReader.isPdf(name, file.getContentType());
        String printed = pdf ? textReader.pdfTextLayer(bytes) : null; // null for a scan
        List<BillOcr.Read> pages = printed != null ? BillPdfText.read(ocr, bytes, printed) : ocr.read(bytes, pdf);
        if (pages.stream().allMatch(p -> p.text().isBlank()))
            throw new BillExtractionException(HttpStatus.UNPROCESSABLE_ENTITY, "No text was found on this bill. Take a clearer photo.");
        LocalDateTime now = LocalDateTime.now(INDIA);
        return new Result(write(baseName(name) + "_" + now.format(STAMP), BillTextFormatter.format(name, now, printed != null, pages)), printed != null, pages);
    }

    /** Never overwrites an earlier file. */
    private Path write(String base, String content) {
        try {
            Files.createDirectories(folder);
            for (int i = 1; ; i++) {
                Path target = folder.resolve(base + (i == 1 ? "" : "-" + i) + ".txt");
                try {
                    return Files.writeString(target, content, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
                } catch (FileAlreadyExistsException e) {
                    // same bill in the same second: try the next number
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("The bill text file could not be saved in " + folder, e);
        }
    }

    /** The uploaded file's name with only safe characters, so it can never point to another folder. */
    static String baseName(String fileName) {
        String base = fileName == null ? "" : fileName.replaceAll("\\.[A-Za-z0-9]+$", "")
                .replaceAll("[^A-Za-z0-9-]+", "-").replaceAll("^-+|-+$", "");
        if (base.isEmpty()) return "bill";
        return base.length() > 60 ? base.substring(0, 60) : base;
    }
}
