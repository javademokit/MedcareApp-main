package com.pharmacy.billtext;

import com.pharmacy.model.Grn;
import com.pharmacy.web.Dto.SupplierPdfImportRequest;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Upload a bill, get its details as a text file. The same file is kept in the bill-text folder on this computer. */
@RestController
@RequestMapping("/api/v1/bill-text")
@RequiredArgsConstructor
public class BillTextController {
    private final BillTextFileService service;
    private final SavedBillService saved;

    /** The bill as a table for the screen. Nothing goes into the database yet. */
    @PostMapping(value = "/table", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
    public BillView.Read table(@RequestParam("file") MultipartFile file) throws IOException {
        BillTextFileService.Result result = service.extract(file);
        String text = result.pages().stream().map(BillOcr.Read::text).collect(Collectors.joining("\n"));
        return new BillView.Read(result.file().getFileName().toString(), result.exact(), saved.details(text, file.getOriginalFilename()),
                result.pages().stream().map(BillOcr.Read::table).filter(Objects::nonNull).map(BillView.Table::of).toList(), Files.readString(result.file()));
    }

    /** Stores the checked bill and its original file in the database. */
    @PostMapping(value = "/bills", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
    public BillView.Saved save(@RequestPart("file") MultipartFile file, @RequestPart("bill") BillView.Save bill, Authentication auth) {
        return saved.save(bill, file, auth.getName());
    }

    @GetMapping("/bills")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
    public BillView.Page list(@RequestParam(defaultValue = "") String search, @RequestParam(defaultValue = "0") int page,
                              @RequestParam(defaultValue = "") String supplier,
                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return saved.list(search, page, supplier, from, to);
    }

    @GetMapping("/bills/choices")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
    public List<BillView.Choice> choices() {
        return saved.choices();
    }

    @GetMapping("/bills/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
    public BillView.Saved one(@PathVariable String id) {
        return saved.one(id);
    }

    /** The lines of a saved bill, ready to be checked before they go into stock. */
    @GetMapping("/bills/{id}/stock")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
    public BillStock.Draft stockDraft(@PathVariable String id) {
        return saved.stockDraft(id);
    }

    @PostMapping("/bills/{id}/stock")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
    public Grn addStock(@PathVariable String id, @Valid @RequestBody SupplierPdfImportRequest request) {
        return saved.addStock(id, request);
    }

    @GetMapping("/bills/{id}/file")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','STOREKEEPER')")
    public ResponseEntity<byte[]> original(@PathVariable String id) {
        SavedBillService.File file = saved.original(id);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.type()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(file.name(), StandardCharsets.UTF_8).build().toString()).body(file.content());
    }

    @DeleteMapping("/bills/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER')")
    public void delete(@PathVariable String id) {
        saved.delete(id);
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
