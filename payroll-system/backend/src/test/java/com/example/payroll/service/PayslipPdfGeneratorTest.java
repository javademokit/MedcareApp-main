package com.example.payroll.service;

import com.example.payroll.dto.Dtos.EmployeePayslipDto;
import com.example.payroll.dto.Dtos.LineDto;
import com.example.payroll.dto.Dtos.PayrollRow;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PayslipPdfGeneratorTest {
    @Test
    void createsAnEmployeePayslipPdfWithoutPatientInformation() throws Exception {
        PayrollRow row = new PayrollRow(
                12L, "DT-000012", "Dr. Example", "Cardiology", "Doctor", null, "Standard",
                new BigDecimal("80000"), 31, new BigDecimal("31"), BigDecimal.ZERO,
                new BigDecimal("9"), List.of(new LineDto("Basic salary", new BigDecimal("80000"))),
                List.of(), new BigDecimal("80000"), BigDecimal.ZERO, new BigDecimal("80000"), false);
        EmployeePayslipDto payslip = new EmployeePayslipDto("2026-10",
                LocalDateTime.parse("2026-11-01T10:00:00"), row);

        byte[] pdf = new PayslipPdfGenerator().generate(payslip);
        PdfReader reader = new PdfReader(pdf);
        String text = new PdfTextExtractor(reader).getTextFromPage(1);

        assertEquals(1, reader.getNumberOfPages());
        assertTrue(text.contains("Dr. Example"));
        assertTrue(text.contains("Basic salary"));
        assertTrue(text.contains("MEDORA AI"));
        assertTrue(text.contains("MEDCARE HOSPITAL"));
        assertTrue(text.contains("PAYSLIP FOR THE MONTH OF OCTOBER 2026"));
        assertTrue(text.contains("Days in month"));
        assertTrue(text.contains("Weekly offs"));
        assertTrue(text.contains("GROSS EARNINGS"));
        assertTrue(text.contains("TOTAL DEDUCTIONS"));
        assertTrue(text.contains("INR 80,000"));
        assertTrue(text.contains("In words"));
        assertTrue(text.contains("Rupees Eighty Thousand Only"));
        assertTrue(text.contains("EMPLOYER CONTRIBUTIONS"));
        assertTrue(text.contains("LEAVE BALANCE"));
        assertTrue(text.contains("YEAR-TO-DATE"));
        assertTrue(text.contains("Payment mode"));
        assertTrue(text.contains("Authorized signature"));
        assertTrue(text.contains("01/11/2026"));
        assertFalse(text.toLowerCase().contains("patient"));
        reader.close();
    }
}
