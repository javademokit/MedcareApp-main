package com.pharmacy.billtext;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Upload a bill, get its details as a text file. The same file is kept in the bill-text folder on this computer. */
@RestController
@RequestMapping("/api/v1/bill-text")
@RequiredArgsConstructor
public class BillTextController {
    private final BillTextFileService service;

    /** One value of the table; {@code doubtful} when it was not read the same way each time. */
    public record Cell(String text, boolean doubtful) {}

    /** {@code check}: OK when quantity x rate gives the printed amounts, WRONG when not, NONE when the bill has too few figures. */
    public record Line(List<Cell> cells, String check) {}

    public record Table(List<String> headings, List<Boolean> figures, List<Line> rows) {}

    public record Bill(String fileName, boolean exact, List<Table> tables, String text) {}

    /** The bill as a table for the screen. */
    @PostMapping(value = "/table", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
    public Bill table(@RequestParam("file") MultipartFile file) throws IOException {
        BillTextFileService.Result result = service.extract(file);
        List<Table> tables = result.pages().stream().map(BillOcr.Read::table).filter(Objects::nonNull).map(t -> new Table(t.headings(),
                t.kinds().stream().map(BillTable.Kind::figure).toList(), t.rows().stream().map(r -> new Line(
                IntStream.range(0, r.cells().size()).mapToObj(c -> new Cell(r.cells().get(c), r.doubtful().contains(c))).toList(),
                r.correct() == null ? "NONE" : r.correct() ? "OK" : "WRONG")).toList())).toList();
        return new Bill(result.file().getFileName().toString(), result.exact(), tables, Files.readString(result.file()));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
    public ResponseEntity<byte[]> extract(@RequestParam("file") MultipartFile file) throws IOException {
        Path saved = service.extractToTextFile(file);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(saved.getFileName().toString()).build().toString())
                .contentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8))
                .body(Files.readAllBytes(saved));
    }
}
