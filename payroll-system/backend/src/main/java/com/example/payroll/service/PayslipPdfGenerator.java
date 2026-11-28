package com.example.payroll.service;

import com.example.payroll.dto.Dtos.EmployeePayslipDto;
import com.example.payroll.dto.Dtos.LineDto;
import com.example.payroll.dto.Dtos.PayrollRow;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.Image;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfTemplate;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Component
public class PayslipPdfGenerator {
    private static final com.lowagie.text.pdf.BaseFont FONT_BASE = createBaseFont();
    private static final Color INK = color(20, 34, 43);
    private static final Color MUTED = color(93, 107, 115);
    private static final Color LINE = color(197, 208, 207);
    private static final Color LIGHT = color(241, 245, 244);
    private static final Color TEAL = color(14, 124, 123);
    private static final Color NET_BACKGROUND = color(223, 242, 240);
    private static final Font TITLE = font(12, Font.BOLD, INK);
    private static final Font SUBTITLE = font(8, Font.NORMAL, MUTED);
    private static final Font SECTION = font(7.5f, Font.BOLD, TEAL);
    private static final Font LABEL = font(7, Font.BOLD, MUTED);
    private static final Font BODY = font(7.5f, Font.NORMAL, INK);
    private static final Font BODY_BOLD = font(7.5f, Font.BOLD, INK);
    private static final Font SMALL = font(6.5f, Font.NORMAL, MUTED);
    private static final Font WHITE_HEADER = font(7, Font.BOLD, Color.WHITE);
    private static final DateTimeFormatter MONTH_FORMAT =
            DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ENGLISH);
    private static final BigInteger ONE_HUNDRED = BigInteger.valueOf(100);
    private static final String[] SMALL_NUMBERS = {
            "Zero", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine",
            "Ten", "Eleven", "Twelve", "Thirteen", "Fourteen", "Fifteen", "Sixteen",
            "Seventeen", "Eighteen", "Nineteen"
    };
    private static final String[] TENS = {
            "", "", "Twenty", "Thirty", "Forty", "Fifty", "Sixty", "Seventy", "Eighty", "Ninety"
    };
    private static final String[] INDIAN_UNITS = {"", "Thousand", "Lakh", "Crore"};

    public byte[] generate(EmployeePayslipDto payslip) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4, 40, 40, 40, 40);
        try {
            PdfWriter writer = PdfWriter.getInstance(document, output);
            document.open();
            PdfPTable slip = new PdfPTable(1);
            slip.setWidthPercentage(100);
            slip.setKeepTogether(true);

            PdfPCell page = new PdfPCell();
            page.setBorderColor(INK);
            page.setBorderWidth(0.7f);
            page.setPadding(16);

            PayrollRow row = payslip.row();
            addHeader(page, writer, payslip.month());
            addGap(page, 8);
            page.addElement(employeeDetails(row));
            addGap(page, 7);
            page.addElement(attendanceSummary(row));
            addGap(page, 7);
            page.addElement(payDetails(row));
            addGap(page, 7);
            page.addElement(netPay(row));
            addGap(page, 7);
            page.addElement(otherInformation(payslip.month()));
            addGap(page, 5);
            page.addElement(paymentDetails());
            addGap(page, 24);
            page.addElement(footer(payslip));

            slip.addCell(page);
            document.add(slip);
            document.close();
            return output.toByteArray();
        } catch (DocumentException exception) {
            throw new IllegalStateException("Could not generate the payslip PDF", exception);
        }
    }

    private static void addHeader(PdfPCell page, PdfWriter writer, String month) throws DocumentException {
        PdfPTable brand = new PdfPTable(new float[] {1, 5});
        brand.setWidthPercentage(100);

        PdfPCell logoCell = new PdfPCell();
        logoCell.setBorder(PdfPCell.NO_BORDER);
        logoCell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        logoCell.addElement(brandMark(writer));
        brand.addCell(logoCell);

        PdfPCell brandDetails = new PdfPCell();
        brandDetails.setBorder(PdfPCell.NO_BORDER);
        brandDetails.setVerticalAlignment(Element.ALIGN_MIDDLE);
        brandDetails.addElement(new Paragraph("MEDORA AI", font(9, Font.BOLD, TEAL)));
        brandDetails.addElement(new Paragraph("Intelligent care, simplified", SMALL));
        brandDetails.addElement(new Paragraph("MEDCARE HOSPITAL", font(9, Font.BOLD, INK)));
        brandDetails.addElement(new Paragraph("Employer registration details not provided", SUBTITLE));
        brand.addCell(brandDetails);
        page.addElement(brand);

        Paragraph heading = new Paragraph(
                "PAYSLIP FOR THE MONTH OF " + YearMonth.parse(month).format(MONTH_FORMAT).toUpperCase(Locale.ENGLISH),
                font(8, Font.BOLD, TEAL));
        heading.setAlignment(Element.ALIGN_CENTER);
        heading.setSpacingBefore(9);
        heading.setSpacingAfter(8);
        page.addElement(heading);
        addHorizontalRule(page);
    }

    private static Image brandMark(PdfWriter writer) throws DocumentException {
        PdfContentByte canvas = writer.getDirectContent();
        PdfTemplate mark = canvas.createTemplate(40, 40);
        mark.setColorFill(color(15, 157, 138));
        mark.roundRectangle(3, 3, 34, 34, 7);
        mark.fill();
        mark.setColorFill(Color.WHITE);
        mark.roundRectangle(16, 9, 8, 22, 2);
        mark.fill();
        mark.roundRectangle(9, 16, 22, 8, 2);
        mark.fill();
        mark.setColorFill(color(15, 157, 138));
        mark.circle(20, 20, 2);
        mark.fill();
        Image logo = Image.getInstance(mark);
        logo.scaleAbsolute(30, 30);
        return logo;
    }

    private static PdfPTable employeeDetails(PayrollRow row) {
        PdfPTable table = new PdfPTable(new float[] {22, 28, 22, 28});
        table.setWidthPercentage(100);
        addIdentityPair(table, "Employee Code", row.code());
        addIdentityPair(table, "Date of Joining", "Not provided");
        addIdentityPair(table, "Employee Name", row.name());
        addIdentityPair(table, "Designation", row.role());
        addIdentityPair(table, "Department", row.department());
        addIdentityPair(table, "Work Location", "Not provided");
        addIdentityPair(table, "PAN", "Not provided");
        addIdentityPair(table, "UAN", "Not provided");
        addIdentityPair(table, "PF A/C No.", "Not provided");
        addIdentityPair(table, "ESIC IP No.", "Not provided");
        addIdentityPair(table, "Bank A/C No.", "Not provided");
        addIdentityPair(table, "IFSC", "Not provided");
        return table;
    }

    private static PdfPTable attendanceSummary(PayrollRow row) {
        PdfPTable table = new PdfPTable(5);
        table.setWidthPercentage(100);
        String[] labels = {"Days in month", "Paid days", "LOP days", "Weekly offs", "OT hours"};
        for (String label : labels) {
            addCell(table, label, LABEL, LIGHT, Element.ALIGN_CENTER);
        }
        String[] values = {
                Integer.toString(row.totalDays()),
                formatMetric(row.paidDays()),
                formatMetric(row.lopDays()),
                formatMetric(row.weeklyOffDays()),
                "Not recorded"
        };
        for (String value : values) {
            addCell(table, value, BODY_BOLD, Color.WHITE, Element.ALIGN_CENTER);
        }
        return table;
    }

    private static PdfPTable payDetails(PayrollRow row) {
        List<LineDto> earnings = row.earnings() == null ? List.of() : row.earnings();
        List<LineDto> deductions = row.deductions() == null ? List.of() : row.deductions();
        PdfPTable table = new PdfPTable(new float[] {30, 20, 30, 20});
        table.setWidthPercentage(100);
        addHeaderCell(table, "EARNINGS");
        addHeaderCell(table, "AMOUNT (INR)");
        addHeaderCell(table, "DEDUCTIONS");
        addHeaderCell(table, "AMOUNT (INR)");

        int lineCount = Math.max(7, Math.max(earnings.size(), deductions.size()));
        for (int index = 0; index < lineCount; index++) {
            boolean shaded = index % 2 == 1;
            Color background = shaded ? LIGHT : Color.WHITE;
            LineDto earning = index < earnings.size() ? earnings.get(index) : null;
            LineDto deduction = index < deductions.size() ? deductions.get(index) : null;
            addCell(table, name(earning), BODY, background, Element.ALIGN_LEFT);
            addCell(table, earning == null ? "" : formatMoney(earning.amount()), BODY,
                    background, Element.ALIGN_RIGHT);
            addCell(table, name(deduction), BODY, background, Element.ALIGN_LEFT);
            addCell(table, deduction == null ? "" : formatMoney(deduction.amount()), BODY,
                    background, Element.ALIGN_RIGHT);
        }
        addCell(table, "GROSS EARNINGS", LABEL, LIGHT, Element.ALIGN_LEFT);
        addCell(table, formatMoney(row.gross()), BODY_BOLD, LIGHT, Element.ALIGN_RIGHT);
        addCell(table, "TOTAL DEDUCTIONS", LABEL, LIGHT, Element.ALIGN_LEFT);
        addCell(table, formatMoney(row.totalDeductions()), BODY_BOLD, LIGHT, Element.ALIGN_RIGHT);
        return table;
    }

    private static PdfPTable netPay(PayrollRow row) {
        PdfPTable table = new PdfPTable(new float[] {14, 25, 14, 47});
        table.setWidthPercentage(100);
        addCell(table, "NET PAY", LABEL, NET_BACKGROUND, Element.ALIGN_LEFT);
        addCell(table, formatMoney(row.net()), font(11, Font.BOLD, TEAL), NET_BACKGROUND, Element.ALIGN_LEFT);
        addCell(table, "In words", LABEL, NET_BACKGROUND, Element.ALIGN_LEFT);
        addCell(table, amountInWords(row.net()), BODY_BOLD, NET_BACKGROUND, Element.ALIGN_LEFT);
        return table;
    }

    private static PdfPTable otherInformation(String month) {
        String year = month.matches("\\d{4}-\\d{2}") ? month.substring(0, 4) : "Not provided";
        String displayMonth = YearMonth.parse(month).format(MONTH_FORMAT).toUpperCase(Locale.ENGLISH);
        PdfPTable table = new PdfPTable(new float[] {26, 24, 26, 24});
        table.setWidthPercentage(100);
        addCell(table, "EMPLOYER CONTRIBUTIONS", LABEL, LIGHT, Element.ALIGN_LEFT);
        addCell(table, "Not available from saved payroll data.", BODY, Color.WHITE,
                Element.ALIGN_LEFT, 3);
        addCell(table, "LEAVE BALANCE", LABEL, LIGHT, Element.ALIGN_LEFT);
        addCell(table, "Not available from saved leave-balance data.", BODY, Color.WHITE,
                Element.ALIGN_LEFT);
        addCell(table, "YEAR-TO-DATE (APR " + year + " - " + displayMonth + ")", LABEL, LIGHT,
                Element.ALIGN_LEFT);
        addCell(table, "Not available from saved payroll data.", BODY, Color.WHITE,
                Element.ALIGN_LEFT);
        return table;
    }

    private static PdfPTable paymentDetails() {
        PdfPTable table = new PdfPTable(new float[] {18, 32, 18, 32});
        table.setWidthPercentage(100);
        addCell(table, "Payment mode", LABEL, LIGHT, Element.ALIGN_LEFT);
        addCell(table, "Not provided", BODY, Color.WHITE, Element.ALIGN_LEFT);
        addCell(table, "Paid on", LABEL, LIGHT, Element.ALIGN_LEFT);
        addCell(table, "Not recorded", BODY, Color.WHITE, Element.ALIGN_LEFT);
        return table;
    }

    private static PdfPTable footer(EmployeePayslipDto payslip) {
        PdfPTable table = new PdfPTable(new float[] {1, 1});
        table.setWidthPercentage(100);
        PdfPCell signature = new PdfPCell();
        signature.setBorder(PdfPCell.NO_BORDER);
        signature.setHorizontalAlignment(Element.ALIGN_CENTER);
        Paragraph line = new Paragraph("____________________________", BODY);
        line.setAlignment(Element.ALIGN_CENTER);
        signature.addElement(line);
        Paragraph signatureLabel = new Paragraph("Authorized signature", SMALL);
        signatureLabel.setAlignment(Element.ALIGN_CENTER);
        signature.addElement(signatureLabel);
        table.addCell(signature);

        PdfPCell date = new PdfPCell();
        date.setBorder(PdfPCell.NO_BORDER);
        date.setHorizontalAlignment(Element.ALIGN_RIGHT);
        String dateText = payslip.runAt() == null
                ? "Not generated"
                : payslip.runAt().toLocalDate().format(DATE_FORMAT);
        Paragraph dateParagraph = new Paragraph("Date: " + dateText, BODY_BOLD);
        dateParagraph.setAlignment(Element.ALIGN_RIGHT);
        date.addElement(dateParagraph);
        table.addCell(date);
        return table;
    }

    private static void addIdentityPair(PdfPTable table, String label, String value) {
        addCell(table, label, LABEL, LIGHT, Element.ALIGN_LEFT);
        addCell(table, display(value), BODY, Color.WHITE, Element.ALIGN_LEFT);
    }

    private static void addHeaderCell(PdfPTable table, String value) {
        addCell(table, value, WHITE_HEADER, TEAL, Element.ALIGN_LEFT);
    }

    private static void addCell(PdfPTable table, String value, Font font,
                                Color background, int alignment) {
        addCell(table, value, font, background, alignment, 1);
    }

    private static void addCell(PdfPTable table, String value, Font font,
                                Color background, int alignment, int colspan) {
        PdfPCell cell = new PdfPCell(new Phrase(value == null ? "" : value, font));
        cell.setBorderColor(LINE);
        cell.setPadding(4);
        cell.setBackgroundColor(background);
        cell.setHorizontalAlignment(alignment);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        cell.setColspan(colspan);
        table.addCell(cell);
    }

    private static void addGap(PdfPCell cell, float height) {
        Paragraph gap = new Paragraph(" ");
        gap.setLeading(height);
        cell.addElement(gap);
    }

    private static void addHorizontalRule(PdfPCell cell) {
        PdfPTable rule = new PdfPTable(1);
        rule.setWidthPercentage(100);
        PdfPCell line = new PdfPCell(new Phrase(" "));
        line.setBorderColor(LINE);
        line.setBorderWidthTop(0.7f);
        line.setBorderWidthBottom(0);
        line.setBorderWidthLeft(0);
        line.setBorderWidthRight(0);
        line.setPadding(0);
        line.setFixedHeight(1);
        rule.addCell(line);
        cell.addElement(rule);
    }

    private static String formatMoney(BigDecimal amount) {
        BigDecimal value = amount == null ? BigDecimal.ZERO : amount;
        BigInteger rounded = value.setScale(0, RoundingMode.HALF_UP).toBigInteger();
        boolean negative = rounded.signum() < 0;
        String digits = rounded.abs().toString();
        String grouped;
        if (digits.length() <= 3) {
            grouped = digits;
        } else {
            int lastThreeStart = digits.length() - 3;
            StringBuilder result = new StringBuilder(digits.substring(lastThreeStart));
            int index = lastThreeStart;
            while (index > 0) {
                int start = Math.max(0, index - 2);
                result.insert(0, digits.substring(start, index) + ",");
                index = start;
            }
            grouped = result.toString();
        }
        return "INR " + (negative ? "-" : "") + grouped;
    }

    private static String formatMetric(BigDecimal value) {
        return value == null ? "Not recorded" : value.stripTrailingZeros().toPlainString();
    }

    private static String amountInWords(BigDecimal amount) {
        BigDecimal value = amount == null ? BigDecimal.ZERO : amount;
        BigInteger totalPaise = value.abs().movePointRight(2).setScale(0, RoundingMode.HALF_UP).toBigInteger();
        BigInteger[] units = totalPaise.divideAndRemainder(ONE_HUNDRED);
        String sign = value.signum() < 0 ? "Minus " : "";
        String paise = units[1].signum() == 0 ? " Only"
                : " and " + indianNumberWords(units[1]) + " Paise Only";
        return "Rupees " + sign + indianNumberWords(units[0]) + paise;
    }

    private static String indianNumberWords(BigInteger number) {
        if (number.signum() == 0) return SMALL_NUMBERS[0];
        List<String> groups = new ArrayList<>();
        BigInteger remainder = number;
        int groupSize = 3;
        int unitIndex = 0;
        while (remainder.signum() > 0) {
            BigInteger divisor = BigInteger.TEN.pow(groupSize);
            BigInteger[] division = remainder.divideAndRemainder(divisor);
            int part = division[1].intValue();
            if (part > 0) {
                String unit = INDIAN_UNITS[Math.min(unitIndex, INDIAN_UNITS.length - 1)];
                groups.add(wordsBelowThousand(part) + (unit.isEmpty() ? "" : " " + unit));
            }
            remainder = division[0];
            groupSize = 2;
            unitIndex++;
        }
        java.util.Collections.reverse(groups);
        return String.join(" ", groups);
    }

    private static String wordsBelowThousand(int value) {
        List<String> words = new ArrayList<>();
        if (value >= 100) {
            words.add(SMALL_NUMBERS[value / 100] + " Hundred");
            value %= 100;
        }
        if (value >= 20) {
            words.add(TENS[value / 10]);
            value %= 10;
        }
        if (value > 0) words.add(SMALL_NUMBERS[value]);
        return String.join(" ", words);
    }

    private static String name(LineDto line) {
        return line == null || line.name() == null ? "" : line.name();
    }

    private static String display(String value) {
        return value == null || value.isBlank() ? "Not provided" : value;
    }

    private static Font font(float size, int style, Color color) {
        return new Font(FONT_BASE, size, style, color);
    }

    private static com.lowagie.text.pdf.BaseFont createBaseFont() {
        try {
            return com.lowagie.text.pdf.BaseFont.createFont(
                    com.lowagie.text.pdf.BaseFont.HELVETICA,
                    com.lowagie.text.pdf.BaseFont.WINANSI,
                    com.lowagie.text.pdf.BaseFont.NOT_EMBEDDED);
        } catch (DocumentException | java.io.IOException exception) {
            throw new IllegalStateException("Could not initialize the payslip font", exception);
        }
    }

    private static Color color(int red, int green, int blue) {
        return new Color(red, green, blue);
    }
}
