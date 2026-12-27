package com.pharmacy.billtext;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Collection;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The registered supplier ({@code supplierId}), invoice number, date and total as far as the text of the bill shows them; empty when it does not. */
public record BillDetails(String supplierId, String invoiceNo, LocalDate invoiceDate, String billTotal) {
    private static final Pattern NUMBER = Pattern.compile("INV(?:OICE)?[. ]{0,2}(?:NO|NUMBER|#)\\b[^A-Z0-9\\n]{0,6}([A-Z0-9][A-Z0-9/-]{2,24})"),
            FILE_NUMBER = Pattern.compile("INVOICE[-_ ]+([A-Z0-9-]*\\d[A-Z0-9-]{2,})"),
            DATE = Pattern.compile("(?:INV|VOICE)[A-Z]*[. ]{0,2}(?:DATE|DT)\\b[^0-9\\n]{0,6}(\\d{1,2})[-/.](\\d{1,2})[-/.](\\d{4}|\\d{2})\\b"),
            TOTAL = Pattern.compile("(?:GRAND TOTAL|NET (?:TOTAL|AMOUNT|AMT|PAYABLE)|INVOICE (?:VALUE|AMOUNT|TOTAL)|BILL AMOUNT)[^0-9\\n]{0,6}([0-9,]+\\.\\d{2})"),
            GSTIN = Pattern.compile("\\b[0-9O]{2}[A-Z0-9]{12,14}\\b");

    /** A supplier that is already registered. */
    record Known(String id, String gstin) {}

    static BillDetails find(String text, String fileName, Collection<Known> suppliers) {
        String upper = text.toUpperCase();
        String number = "";
        for (Matcher m = NUMBER.matcher(upper); m.find() && number.isEmpty(); ) if (m.group(1).matches(".*\\d.*") && !m.group(1).matches("\\d{1,2}[-/]\\d{1,2}[-/]\\d{2,4}")) number = m.group(1);
        if (number.isEmpty() && fileName != null) {
            Matcher m = FILE_NUMBER.matcher(fileName.toUpperCase().replaceAll("\\.[A-Z0-9]+$", ""));
            if (m.find()) number = m.group(1);
        }
        LocalDate date = null;
        for (Matcher m = DATE.matcher(upper); m.find() && date == null; ) {
            try {
                int year = Integer.parseInt(m.group(3));
                date = LocalDate.of(year < 100 ? 2000 + year : year, Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)));
            } catch (DateTimeException e) {
                // misread: leave it to the person
            }
        }
        String total = "";
        for (String wanted : new String[]{"GRAND", ""})
            for (Matcher m = TOTAL.matcher(upper); m.find() && total.isEmpty(); ) if (m.group().startsWith(wanted)) total = m.group(1).replace(",", "");
        return new BillDetails(supplier(upper, suppliers), number.replaceAll("[-/]+$", ""), date, total);
    }

    /** A registered supplier is known by its GST number, even with a letter or two misread; otherwise the person selects it. */
    private static String supplier(String text, Collection<Known> suppliers) {
        String id = "";
        int least = 3;
        for (Matcher m = GSTIN.matcher(text); m.find(); )
            for (Known s : suppliers) {
                if (s.gstin() == null || s.gstin().length() != 15) continue;
                int apart = BillTable.apart(alike(m.group()), alike(s.gstin().toUpperCase()));
                if (apart < least) {
                    least = apart;
                    id = s.id();
                }
            }
        return id;
    }

    /** Letters and digits that a reader mixes up count as the same. */
    private static String alike(String gstin) {
        StringBuilder out = new StringBuilder();
        for (char c : gstin.toCharArray()) {
            int i = "OQDILZSBG".indexOf(c);
            out.append(i < 0 ? c : "000112586".charAt(i));
        }
        return out.toString();
    }
}
