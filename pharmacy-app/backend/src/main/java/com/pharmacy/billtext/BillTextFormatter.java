package com.pharmacy.billtext;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/** Lays the bill out for a text file: first the items as a table, then every line of the bill as it was read. */
final class BillTextFormatter {
    private static final String NL = "\r\n"; // opens correctly in every Windows Notepad
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm");

    private BillTextFormatter() {}

    static String format(String fileName, LocalDateTime readAt, boolean printedText, List<BillOcr.Read> pages) {
        StringBuilder out = new StringBuilder("SUPPLIER BILL").append(NL).append(NL)
                .append("File    : ").append(fileName == null ? "-" : fileName.replaceAll("\\s+", " ").trim()).append(NL)
                .append("Read on : ").append(readAt.format(TIME)).append(NL)
                .append("Method  : ").append(printedText ? "text stored in the PDF (exact)"
                        : "OCR of a scan or photo. Letters and numbers can be misread: check them with the bill.").append(NL);
        for (int i = 0; i < pages.size(); i++) {
            if (pages.size() > 1) out.append(NL).append("---------- PAGE ").append(i + 1).append(" ----------").append(NL);
            if (pages.get(i).table() != null) {
                out.append(NL).append("ITEMS").append(NL);
                table(out, pages.get(i).table());
            }
            if (pages.get(i).text().isBlank()) continue;
            out.append(NL).append("ALL TEXT ON THE BILL").append(NL);
            pages.get(i).text().lines().map(String::stripTrailing).filter(line -> !line.isBlank()).forEach(line -> out.append(line).append(NL));
        }
        return out.toString();
    }

    private static void table(StringBuilder out, BillTable table) {
        List<List<String>> lines = new ArrayList<>();
        List<String> head = new ArrayList<>(table.headings());
        head.add("Check");
        lines.add(head);
        for (BillTable.Row row : table.rows()) {
            List<String> line = new ArrayList<>();
            for (int c = 0; c < row.cells().size(); c++) line.add(row.cells().get(c) + (row.doubtful().contains(c) ? " ?" : ""));
            line.add(row.correct() == null ? "-" : row.correct() ? "OK" : "CHECK");
            lines.add(line);
        }
        int[] wide = new int[head.size()];
        for (List<String> line : lines) for (int c = 0; c < wide.length; c++) wide[c] = Math.max(wide[c], line.get(c).length());
        StringBuilder rule = new StringBuilder("+");
        for (int w : wide) rule.append("-".repeat(w + 2)).append("+");
        for (int i = 0; i < lines.size(); i++) {
            if (i < 2) out.append(rule).append(NL);
            out.append("|");
            for (int c = 0; c < wide.length; c++) {
                String cell = lines.get(i).get(c), space = " ".repeat(wide[c] - cell.length());
                boolean right = c < table.kinds().size() && table.kinds().get(c).figure();
                out.append(" ").append(right ? space + cell : cell + space).append(" |");
            }
            out.append(NL);
        }
        out.append(rule).append(NL)
                .append("OK = quantity x rate gives the printed amount.  CHECK = it does not, compare this row with the bill.  ? = not read clearly.").append(NL);
    }
}
