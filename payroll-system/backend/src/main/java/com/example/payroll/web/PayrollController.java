package com.example.payroll.web;

import com.example.payroll.dto.Dtos.*;
import com.example.payroll.model.RunMode;
import com.example.payroll.security.PayrollSessionAccessService;
import com.example.payroll.service.PayrollService;
import com.example.payroll.service.PayslipPdfGenerator;
import com.example.payroll.service.SettingsService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api")
public class PayrollController {
    private final PayrollService payroll;
    private final SettingsService settings;
    private final PayrollSessionAccessService sessionAccess;
    private final PayslipPdfGenerator payslipPdfGenerator;

    public PayrollController(PayrollService payroll, SettingsService settings,
                             PayrollSessionAccessService sessionAccess, PayslipPdfGenerator payslipPdfGenerator) {
        this.payroll = payroll;
        this.settings = settings;
        this.sessionAccess = sessionAccess;
        this.payslipPdfGenerator = payslipPdfGenerator;
    }

    @GetMapping(value = "/payroll/me/payslip", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> myPayslip(@RequestParam String month, HttpServletRequest request) {
        String email = sessionAccess.requireDoctorPayslipAccess(request);
        var payslip = payroll.myPayslip(email, month);
        byte[] pdf = payslipPdfGenerator.generate(payslip);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename("payslip-" + payslip.month() + ".pdf")
                .build();
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(pdf);
    }

    @GetMapping("/payroll/runs") public List<RunDto> runs() { return payroll.history(); }
    @GetMapping("/payroll/{month}") public PayrollMonth get(@PathVariable String month) { return payroll.get(month); }
    @PostMapping("/payroll/{month}/run") public PayrollMonth run(@PathVariable String month) { return payroll.run(month, RunMode.MANUAL); }

    @GetMapping("/settings/auto-run") public Toggle autoRun() { return new Toggle(settings.autoRun()); }
    @PutMapping("/settings/auto-run") public Toggle setAutoRun(@RequestBody Toggle t) { settings.setAutoRun(t.enabled()); return t; }
}
