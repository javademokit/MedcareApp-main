package com.example.payroll.service;

import com.example.payroll.dto.Dtos.EmployeePayslipDto;
import com.example.payroll.dto.Dtos.LineDto;
import com.example.payroll.dto.Dtos.PayrollRow;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Component
public class PayslipPdfGenerator {
    private static final Font TITLE = new Font(Font.HELVETICA, 18, Font.BOLD);
    private static final Font SECTION = new Font(Font.HELVETICA, 12, Font.BOLD);
    private static final Font LABEL = new Font(Font.HELVETICA, 10, Font.BOLD);
    private static final Font BODY = new Font(Font.HELVETICA, 10);
    private static final DateTimeFormatter MONTH_FORMAT = DateTimeFormatter.ofPattern("MMMM yyyy");

    public byte[] generate(EmployeePayslipDto payslip) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4, 42, 42, 48, 42);
        try {
            PdfWriter.getInstance(document, output);
            document.open();
            PayrollRow row = payslip.row();
            document.add(new Paragraph("MEDCARE HOSPITAL", TITLE));
            document.add(new Paragraph(
                    "PAYSLIP FOR " + YearMonth.parse(payslip.month()).format(MONTH_FORMAT).toUpperCase(),
                    SECTION));
            document.add(new Paragraph(" "));

            PdfPTable employeeDetails = new PdfPTable(new float[] {1, 2, 1, 2});
            employeeDetails.setWidthPercentage(100);
            addPair(employeeDetails, "Employee", row.name());
            addPair(employeeDetails, "Employee code", row.code());
            addPair(employeeDetails, "Designation", row.role());
            addPair(employeeDetails, "Department", row.department());
            addPair(employeeDetails, "Paid days", format(row.paidDays()));
            addPair(employeeDetails, "Loss of pay days", format(row.lopDays()));
            document.add(employeeDetails);
            document.add(new Paragraph(" "));
            document.add(new Paragraph("Earnings and deductions", SECTION));

            List<LineDto> earnings = row.earnings() == null ? List.of() : row.earnings();
            List<LineDto> deductions = row.deductions() == null ? List.of() : row.deductions();
            PdfPTable payDetails = new PdfPTable(new float[] {3, 1.4f, 3, 1.4f});
            payDetails.setWidthPercentage(100);
            addHeader(payDetails, "Earning");
            addHeader(payDetails, "Amount (INR)");
            addHeader(payDetails, "Deduction");
            addHeader(payDetails, "Amount (INR)");
            int lineCount = Math.max(1, Math.max(earnings.size(), deductions.size()));
            for (int index = 0; index < lineCount; index++) {
                addCell(payDetails, index < earnings.size() ? earnings.get(index).name() : "");
                addCell(payDetails, index < earnings.size() ? format(earnings.get(index).amount()) : "");
                addCell(payDetails, index < deductions.size() ? deductions.get(index).name() : "");
                addCell(payDetails, index < deductions.size() ? format(deductions.get(index).amount()) : "");
            }
            addCell(payDetails, "Gross earnings", LABEL);
            addCell(payDetails, format(row.gross()), LABEL);
            addCell(payDetails, "Total deductions", LABEL);
            addCell(payDetails, format(row.totalDeductions()), LABEL);
            document.add(payDetails);
            document.add(new Paragraph(" "));

            PdfPTable netPay = new PdfPTable(new float[] {1, 3});
            netPay.setWidthPercentage(100);
            addPair(netPay, "NET PAY (INR)", format(row.net()));
            document.add(netPay);
            if (payslip.runAt() != null) {
                document.add(new Paragraph("Generated on " + payslip.runAt().toLocalDate(), BODY));
            }
            document.close();
            return output.toByteArray();
        } catch (DocumentException exception) {
            throw new IllegalStateException("Could not generate the payslip PDF", exception);
        }
    }

    private static void addPair(PdfPTable table, String label, String value) {
        addCell(table, label, LABEL);
        addCell(table, value, BODY);
    }

    private static void addHeader(PdfPTable table, String value) {
        PdfPCell cell = new PdfPCell(new Phrase(value, LABEL));
        cell.setHorizontalAlignment(Element.ALIGN_LEFT);
        table.addCell(cell);
    }

    private static void addCell(PdfPTable table, String value) {
        addCell(table, value, BODY);
    }

    private static void addCell(PdfPTable table, String value, Font font) {
        table.addCell(new PdfPCell(new Phrase(value == null ? "" : value, font)));
    }

    private static String format(BigDecimal amount) {
        return amount == null ? "0.00" : amount.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }
}
