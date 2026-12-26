package com.pharmacy.billtext;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** Lays the bill text out for a text file. The lines are kept exactly as they were read; nothing is calculated or corrected. */
final class BillTextFormatter {
    private static final String NL = "\r\n"; // opens correctly in every Windows Notepad
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm");

    private BillTextFormatter() {}

    static String format(String fileName, LocalDateTime readAt, boolean printedText, List<String> pages) {
        StringBuilder out = new StringBuilder("SUPPLIER BILL").append(NL).append(NL)
                .append("File    : ").append(fileName == null ? "-" : fileName.replaceAll("\\s+", " ").trim()).append(NL)
                .append("Read on : ").append(readAt.format(TIME)).append(NL)
                .append("Method  : ").append(printedText ? "text stored in the PDF (exact)"
                        : "OCR of a scan or photo. Letters and numbers can be misread: check them with the bill.").append(NL);
        for (int i = 0; i < pages.size(); i++) {
            out.append(NL).append(pages.size() > 1 ? "---------- PAGE " + (i + 1) + " ----------" : "------------------------------").append(NL);
            pages.get(i).lines().map(String::stripTrailing).filter(line -> !line.isBlank()).forEach(line -> out.append(line).append(NL));
        }
        return out.toString();
    }
}
