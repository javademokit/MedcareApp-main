package com.pharmacy.web;

import com.pharmacy.model.AuditException;
import com.pharmacy.model.AuditRun;
import com.pharmacy.model.AuditStockLine;
import com.pharmacy.service.AuditRunService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/audit-runs")
@RequiredArgsConstructor
public class AuditRunController {
    private static final String RUN = "hasAnyRole('ADMIN','MANAGER','AUDITOR')";
    private static final String APPROVE = "hasAnyRole('ADMIN','MANAGER')";
    private final AuditRunService svc;

    @GetMapping @PreAuthorize(RUN) public List<AuditRun> list() { return svc.list(); }
    @PostMapping @PreAuthorize(RUN) public AuditRun create(@RequestBody AuditRunService.CreateReq r) { return svc.create(r); }
    @GetMapping("/notifications") @PreAuthorize(RUN) public List<AuditRun> notifications() { return svc.notifications(); }
    @GetMapping("/{id}") @PreAuthorize(RUN) public AuditRun get(@PathVariable String id) { return svc.get(id); }
    @PostMapping("/{id}/rerun") @PreAuthorize(RUN) public AuditRun rerun(@PathVariable String id) { return svc.rerun(id); }
    @PostMapping("/{id}/review") @PreAuthorize(RUN) public AuditRun review(@PathVariable String id) { return svc.review(id); }
    @PostMapping("/{id}/approve") @PreAuthorize(APPROVE) public AuditRun approve(@PathVariable String id) { return svc.approve(id); }
    @PostMapping("/{id}/lock") @PreAuthorize(APPROVE) public AuditRun lock(@PathVariable String id) { return svc.lock(id); }
    @PostMapping("/{id}/unlock") @PreAuthorize("hasRole('ADMIN')")
    public AuditRun unlock(@PathVariable String id, @RequestBody AuditRunService.ReasonReq r) { return svc.unlock(id, r.reason()); }
    @PostMapping("/{id}/seen") @PreAuthorize(RUN) public void seen(@PathVariable String id) { svc.markSeen(id); }

    @GetMapping("/{id}/exceptions") @PreAuthorize(RUN)
    public Page<AuditException> exceptions(@PathVariable String id, @RequestParam(required = false) String severity,
            @RequestParam(required = false) String category, @RequestParam(required = false) String supplierId,
            @RequestParam(required = false) String q, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return svc.exceptions(id, severity, category, supplierId, q, page, size);
    }

    @GetMapping("/{id}/stock") @PreAuthorize(RUN)
    public Page<AuditStockLine> stock(@PathVariable String id, @RequestParam(defaultValue = "true") boolean onlyVariance,
            @RequestParam(required = false) String q, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return svc.stock(id, onlyVariance, q, page, size);
    }

    @GetMapping("/{id}/export.xlsx") @PreAuthorize(RUN)
    public ResponseEntity<byte[]> xlsx(@PathVariable String id) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=audit-" + id + ".xlsx")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).body(svc.exportXlsx(id));
    }

    @GetMapping("/{id}/export.pdf") @PreAuthorize(RUN)
    public ResponseEntity<byte[]> pdf(@PathVariable String id) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=audit-" + id + ".pdf")
                .contentType(MediaType.APPLICATION_PDF).body(svc.exportPdf(id));
    }
}
