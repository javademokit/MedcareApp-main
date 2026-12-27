package com.pharmacy.billtext;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.IntStream;

/** What the screen and the database see of a bill. */
public final class BillView {
    private BillView() {}

    /** One value of the table; {@code doubtful} when it was not read the same way each time. */
    public record Cell(String text, boolean doubtful) {}

    /** {@code check}: OK when quantity x rate gives the printed amounts, WRONG when not, NONE when the bill has too few figures. */
    public record Line(List<Cell> cells, String check) {}

    /** {@code kinds}: what each column holds (QTY, BATCH, ...), OTHER when unknown; {@code figures}: columns of numbers. */
    public record Table(List<String> headings, List<String> kinds, List<Boolean> figures, List<Line> rows) {
        static Table of(BillTable t) {
            return new Table(t.headings(), t.kinds().stream().map(Enum::name).toList(), t.kinds().stream().map(BillTable.Kind::figure).toList(),
                    t.rows().stream().map(r -> new Line(IntStream.range(0, r.cells().size())
                            .mapToObj(c -> new Cell(r.cells().get(c), r.doubtful().contains(c))).toList(), check(r.correct()))).toList());
        }
    }

    static String check(Boolean correct) {
        return correct == null ? "NONE" : correct ? "OK" : "WRONG";
    }

    /** A bill that was just read. The details are a first guess for the person to check. */
    public record Read(String fileName, boolean exact, BillDetails details, List<Table> tables, String text) {}

    /** What the person confirmed. */
    public record Save(String supplierId, String invoiceNo, LocalDate invoiceDate, String billTotal, List<Table> tables, String text) {}

    /** {@code inStock}: its medicines are in stock, so they can be billed. */
    public record Saved(String id, String supplierId, String supplierName, String invoiceNo, LocalDate invoiceDate, String billTotal, String fileName, int medicines,
                        List<Table> tables, String createdBy, LocalDateTime createdAt, boolean inStock) {
        static Saved of(SavedBill b, boolean inStock) {
            return new Saved(b.getId(), b.getSupplierId(), b.getSupplierName(), b.getInvoiceNo(), b.getInvoiceDate(), b.getBillTotal(), b.getFileName(), b.getMedicines(),
                    b.getTables(), b.getCreatedBy(), b.getCreatedAt(), inStock);
        }
    }

    /** An invoice in the list to choose from. */
    public record Choice(String id, String invoiceNo, String supplierName, LocalDate invoiceDate) {}

    /** {@code purchased}: the bill totals of all matching invoices, not only of this page; {@code withoutTotal}: invoices that have none. */
    public record Page(List<Saved> bills, long total, BigDecimal purchased, long withoutTotal) {}
}
