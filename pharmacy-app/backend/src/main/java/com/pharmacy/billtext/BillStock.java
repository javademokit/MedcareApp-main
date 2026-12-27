package com.pharmacy.billtext;

import com.pharmacy.billtext.BillTable.Kind;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns the rows of a saved bill into lines for the stock form. It only suggests: a person checks every line before stock is added. */
public final class BillStock {
    private BillStock() {}

    /** Empty values are left for the person; {@code unsure} names the fields that were not read clearly. */
    public record Line(String itemName, Integer qty, Integer freeQty, String pack, String batchNo, String hsnCode, LocalDate expiryDate,
                       BigDecimal mrp, BigDecimal rate, BigDecimal gstPercent, BigDecimal totalAmount, List<String> unsure) {}

    public record Draft(String supplierId, String supplierName, String invoiceNo, LocalDate invoiceDate, BigDecimal grandTotal, List<Line> lines) {}

    private static final Pattern EXPIRY = Pattern.compile("(\\d{1,2})[/-](\\d{4}|\\d{2})"), NUMBER = Pattern.compile("\\d*\\.?\\d+");

    static Draft draft(SavedBill bill) {
        List<Line> lines = new ArrayList<>();
        for (BillView.Table t : bill.getTables() == null ? List.<BillView.Table>of() : bill.getTables())
            for (BillView.Line row : t.rows()) lines.add(line(t.kinds(), row.cells()));
        return new Draft(bill.getSupplierId(), bill.getSupplierName(), bill.getInvoiceNo(), bill.getInvoiceDate(), number(bill.getBillTotal()), lines);
    }

    private static Line line(List<String> kinds, List<BillView.Cell> cells) {
        List<String> unsure = new ArrayList<>();
        String item = cell(kinds, cells, Kind.ITEM, "itemName", unsure), total = cell(kinds, cells, Kind.TOTAL, "totalAmount", unsure);
        return new Line(item == null ? null : item.replaceAll("\\s*[|!]\\s*\\$?[\\d.,]*\\s*$", "").trim(), // the old MRP printed behind the name
                whole(cell(kinds, cells, Kind.QTY, "qty", unsure)), whole(cell(kinds, cells, Kind.FREE, "freeQty", unsure)),
                cell(kinds, cells, Kind.PACK, "pack", unsure), cell(kinds, cells, Kind.BATCH, "batchNo", unsure), cell(kinds, cells, Kind.HSN, "hsnCode", unsure),
                expiry(cell(kinds, cells, Kind.EXP, "expiryDate", unsure)), number(cell(kinds, cells, Kind.MRP, "mrp", unsure)),
                number(cell(kinds, cells, Kind.RATE, "rate", unsure)), gst(cell(kinds, cells, Kind.GST, "gstPercent", unsure)), number(total), unsure);
    }

    private static String cell(List<String> kinds, List<BillView.Cell> cells, Kind kind, String field, List<String> unsure) {
        int c = kinds.indexOf(kind.name());
        if (c < 0 || c >= cells.size()) return null;
        if (cells.get(c).doubtful()) unsure.add(field);
        return cells.get(c).text().isBlank() ? null : cells.get(c).text().trim();
    }

    /** A month without a day means its last day. */
    static LocalDate expiry(String text) {
        Matcher m = EXPIRY.matcher(text == null ? "" : text.trim());
        if (!m.matches()) return null;
        int month = Integer.parseInt(m.group(1)), year = Integer.parseInt(m.group(2));
        return month < 1 || month > 12 ? null : YearMonth.of(year < 100 ? year + 2000 : year, month).atEndOfMonth();
    }

    /** "2.5 2.5" (SGST and CGST) and a lone half such as "2.5" are 5 percent; anything that is not a GST rate stays empty. */
    static BigDecimal gst(String text) {
        BigDecimal sum = BigDecimal.ZERO;
        Matcher m = NUMBER.matcher(text == null ? "" : text);
        boolean any = false;
        while (m.find()) {
            sum = sum.add(new BigDecimal(m.group()));
            any = true;
        }
        if (Set.of("2.5", "6", "9", "14").contains(sum.stripTrailingZeros().toPlainString())) sum = sum.add(sum);
        String rate = sum.stripTrailingZeros().toPlainString();
        return any && Set.of("0", "5", "12", "18", "28").contains(rate) ? new BigDecimal(rate) : null;
    }

    private static BigDecimal number(String text) {
        String t = text == null ? "" : text.replace(",", "").trim();
        return NUMBER.matcher(t).matches() ? new BigDecimal(t) : null;
    }

    private static Integer whole(String text) {
        BigDecimal n = number(text);
        return n == null || n.stripTrailingZeros().scale() > 0 || n.compareTo(BigDecimal.valueOf(100_000)) > 0 ? null : n.intValue();
    }
}
