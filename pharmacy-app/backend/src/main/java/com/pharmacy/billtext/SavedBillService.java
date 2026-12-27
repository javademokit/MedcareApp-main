package com.pharmacy.billtext;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.bill.BillTextReader;
import com.pharmacy.common.ApiException;
import com.pharmacy.model.Grn;
import com.pharmacy.model.Supplier;
import com.pharmacy.service.BranchContext;
import com.pharmacy.service.SupplierPdfImportService;
import com.pharmacy.web.Dto.SupplierPdfImportRequest;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/** Keeps supplier bills in the database exactly as the person confirmed them, for the branch that is logged in. */
@Service
@RequiredArgsConstructor
public class SavedBillService {
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final int PAGE = 20;
    private static final String FROM_FILE = "PDF_IMPORT"; // shown as PDF in the purchase list
    private static final Update UPLOADED = new Update().set("source", FROM_FILE);

    private final MongoTemplate mongo;
    private final SupplierPdfImportService purchases;

    @PostConstruct
    void oneCopyPerInvoice() {
        mongo.indexOps(SavedBill.class).ensureIndex(new Index().named("one_copy_per_invoice").unique()
                .on("branchId", Sort.Direction.ASC).on("supplierKey", Sort.Direction.ASC).on("invoiceKey", Sort.Direction.ASC));
    }

    /** Purchases made from an uploaded bill before they were marked as such still say "Manual". */
    @PostConstruct
    void markUploadedBills() {
        List<String> made = mongo.find(query(where("stockPurchaseId").ne(null)), SavedBill.class).stream().map(SavedBill::getStockPurchaseId).toList();
        if (!made.isEmpty()) mongo.updateMulti(query(where("_id").in(made).and("source").is("MANUAL")), UPLOADED, Grn.class);
    }

    /** First guess of the details of a bill that was just read. */
    BillDetails details(String text, String fileName) {
        Query q = new Query();
        q.fields().include("gstin");
        return BillDetails.find(text, fileName, mongo.find(q, Supplier.class).stream()
                .map(s -> new BillDetails.Known(s.getId(), s.getGstin())).toList());
    }

    public BillView.Saved save(BillView.Save in, MultipartFile file, String user) {
        String branch = BranchContext.requireBranchId();
        if (in.supplierId() == null || in.supplierId().isBlank()) throw ApiException.bad("Select the supplier.");
        Supplier registered = mongo.findById(in.supplierId(), Supplier.class);
        if (registered == null) throw ApiException.bad("This supplier is not registered. Select another one.");
        if (Boolean.FALSE.equals(registered.getActive())) throw ApiException.bad("This supplier is not active. Select another one.");
        String supplier = line(registered.getName(), 150), number = line(in.invoiceNo(), 60);
        if (key(number).isEmpty()) throw ApiException.bad("Enter the invoice number.");
        if (in.invoiceDate() == null) throw ApiException.bad("Enter the invoice date.");
        if (in.invoiceDate().isAfter(LocalDate.now(INDIA))) throw ApiException.bad("The invoice date can't be in the future.");
        String total = line(in.billTotal(), 20).replace(",", "");
        if (!total.isEmpty() && !total.matches("\\d{1,10}(\\.\\d{1,2})?")) throw ApiException.bad("The bill total must be a number.");
        if (file == null || file.isEmpty()) throw ApiException.bad("Choose a supplier invoice PDF or photo.");
        List<BillView.Table> tables = tables(in.tables() == null ? List.of() : in.tables());
        String text = in.text() == null ? "" : in.text();
        int medicines = tables.stream().mapToInt(t -> t.rows().size()).sum();
        if (medicines == 0 && text.isBlank()) throw ApiException.bad("There is nothing to save on this bill.");
        if (text.length() > 300_000) throw ApiException.bad("The text of this bill is too long.");
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw ApiException.bad("Could not read the uploaded file.");
        }
        StringBuilder search = new StringBuilder(supplier + " " + number);
        tables.forEach(t -> t.rows().forEach(r -> r.cells().forEach(c -> search.append(' ').append(c.text()))));
        SavedBill bill;
        try {
            bill = mongo.insert(SavedBill.builder().branchId(branch).supplierId(registered.getId()).supplierName(supplier).supplierKey(key(supplier)).invoiceNo(number).invoiceKey(key(number))
                    .invoiceDate(in.invoiceDate()).billTotal(total).fileName(line(file.getOriginalFilename(), 150)).fileType(type(file, content)).medicines(medicines)
                    .tables(tables).text(text).search(search.toString().toLowerCase()).createdBy(user).createdAt(LocalDateTime.now(INDIA)).build());
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("Invoice " + number + " of " + supplier + " is already saved. Open it in Saved invoices.");
        }
        try {
            mongo.insert(new SavedBill.Original(bill.getId(), content));
        } catch (RuntimeException e) {
            mongo.remove(bill); // never a bill without its picture
            throw e;
        }
        return BillView.Saved.of(bill, inStock(List.of(bill)).contains(bill.getId()));
    }

    /**
     * Newest first, for one supplier and between two invoice dates if given. A whole invoice number shows that invoice;
     * other words are looked for in the supplier, the number and all rows.
     */
    public BillView.Page list(String search, int page, String supplier, LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) throw ApiException.bad("The from date must be before the to date.");
        String number = key(line(search, 100));
        if (!number.isEmpty()) {
            Query exact = query(new Criteria().andOperator(filter(supplier, from, to), where("invoiceKey").is(number)));
            if (mongo.exists(exact, SavedBill.class)) return page(exact, page);
        }
        List<Criteria> all = new ArrayList<>(List.of(filter(supplier, from, to)));
        for (String word : line(search, 100).toLowerCase().split(" ")) if (!word.isEmpty()) all.add(where("search").regex(Pattern.quote(word)));
        return page(query(new Criteria().andOperator(all)), page);
    }

    private static Criteria filter(String supplier, LocalDate from, LocalDate to) {
        Criteria c = where("branchId").is(BranchContext.requireBranchId());
        String name = key(line(supplier, 150));
        if (!name.isEmpty()) c = c.and("supplierKey").is(name);
        if (from != null || to != null) {
            c = c.and("invoiceDate");
            if (from != null) c = c.gte(from);
            if (to != null) c = c.lte(to);
        }
        return c;
    }

    private BillView.Page page(Query found, int page) {
        Query totals = Query.of(found);
        totals.fields().include("billTotal");
        List<String> amounts = mongo.find(totals, SavedBill.class).stream().map(SavedBill::getBillTotal).toList();
        BigDecimal purchased = amounts.stream().filter(t -> t != null && !t.isBlank()).map(BigDecimal::new).reduce(BigDecimal.ZERO, BigDecimal::add);
        Query q = Query.of(found).with(Sort.by(Sort.Direction.DESC, "createdAt")).skip((long) PAGE * Math.max(0, page)).limit(PAGE);
        q.fields().exclude("text", "search");
        List<SavedBill> bills = mongo.find(q, SavedBill.class);
        Set<String> stocked = inStock(bills);
        return new BillView.Page(bills.stream().map(b -> BillView.Saved.of(b, stocked.contains(b.getId()))).toList(), amounts.size(), purchased,
                amounts.stream().filter(t -> t == null || t.isBlank()).count());
    }

    /** Every saved invoice of this branch, to choose from; newest first. */
    public List<BillView.Choice> choices() {
        Query q = query(where("branchId").is(BranchContext.requireBranchId())).with(Sort.by(Sort.Direction.DESC, "createdAt"));
        q.fields().include("invoiceNo", "supplierName", "invoiceDate");
        return mongo.find(q, SavedBill.class).stream().map(b -> new BillView.Choice(b.getId(), b.getInvoiceNo(), b.getSupplierName(), b.getInvoiceDate())).toList();
    }

    public BillView.Saved one(String id) {
        SavedBill bill = mine(id);
        return BillView.Saved.of(bill, inStock(List.of(bill)).contains(id));
    }

    /** The bills whose medicines are in stock: added from here, or the same invoice entered as a purchase in another way. */
    private Set<String> inStock(List<SavedBill> bills) {
        if (bills.isEmpty()) return Set.of();
        Query q = query(where("branchId").is(BranchContext.requireBranchId()).and("status").nin("VOIDED", "PENDING_IMPORT").and("stockReceived").ne(false));
        q.fields().include("supplierId", "supplierName", "supplierInvoiceNo");
        Set<String> ids = new HashSet<>(), invoices = new HashSet<>();
        for (Grn g : mongo.find(q, Grn.class)) {
            ids.add(g.getId());
            if (g.getSupplierInvoiceNo() == null) continue;
            invoices.add(g.getSupplierId() + "|" + key(g.getSupplierInvoiceNo()));
            if (g.getSupplierName() != null) invoices.add(key(g.getSupplierName()) + "|" + key(g.getSupplierInvoiceNo()));
        }
        return bills.stream().filter(b -> ids.contains(b.getStockPurchaseId()) || invoices.contains(b.getSupplierId() + "|" + b.getInvoiceKey())
                || invoices.contains(b.getSupplierKey() + "|" + b.getInvoiceKey())).map(SavedBill::getId).collect(Collectors.toSet());
    }

    /** What the stock form starts with. */
    public BillStock.Draft stockDraft(String id) {
        return BillStock.draft(mine(id));
    }

    /** Adds the checked lines to stock as a purchase, so the medicines can be billed. The same bill can never be added twice. */
    public synchronized Grn addStock(String id, SupplierPdfImportRequest request) {
        SavedBill bill = mine(id);
        if (inStock(List.of(bill)).contains(id)) throw ApiException.conflict("The medicines of this invoice have already been entered in stock.");
        Grn purchase = purchases.saveManual(request);
        mongo.updateFirst(query(where("_id").is(id)), new Update().set("stockPurchaseId", purchase.getId()), SavedBill.class);
        mongo.updateFirst(query(where("_id").is(purchase.getId())), UPLOADED, Grn.class);
        purchase.setSource(FROM_FILE);
        return purchase;
    }

    public record File(String name, String type, byte[] content) {}

    public File original(String id) {
        SavedBill bill = mine(id);
        SavedBill.Original original = mongo.findById(id, SavedBill.Original.class);
        if (original == null) throw ApiException.notFound("The original of this bill was not found.");
        return new File(bill.getFileName(), bill.getFileType(), original.getContent());
    }

    public void delete(String id) {
        SavedBill bill = mine(id);
        mongo.remove(bill);
        mongo.remove(query(where("_id").is(id)), SavedBill.Original.class);
    }

    private SavedBill mine(String id) {
        SavedBill bill = mongo.findOne(query(where("_id").is(id).and("branchId").is(BranchContext.requireBranchId())), SavedBill.class);
        if (bill == null) throw ApiException.notFound("This saved bill was not found.");
        return bill;
    }

    /** Any headings and any number of columns; every row is tested again because the person may have corrected it. */
    static List<BillView.Table> tables(List<BillView.Table> in) {
        if (in.size() > 20) throw ApiException.bad("This bill has too many tables.");
        List<BillView.Table> out = new ArrayList<>();
        for (BillView.Table t : in) {
            if (t.headings() == null || t.rows() == null) throw ApiException.bad("The table of this bill is not complete.");
            int n = t.headings().size();
            if (n == 0 || n > 60 || t.rows().size() > 1000) throw ApiException.bad("The table of this bill is too large.");
            List<BillTable.Kind> kinds = new ArrayList<>();
            for (int c = 0; c < n; c++) kinds.add(kind(t.kinds() != null && c < t.kinds().size() ? t.kinds().get(c) : null));
            List<BillView.Line> rows = new ArrayList<>();
            for (BillView.Line r : t.rows()) {
                if (r.cells() == null || r.cells().size() != n) throw ApiException.bad("A row of this bill does not fit its headings.");
                List<BillView.Cell> cells = r.cells().stream().map(c -> new BillView.Cell(line(c.text(), 300), c.doubtful())).toList();
                if (cells.stream().allMatch(c -> c.text().isEmpty())) continue;
                rows.add(new BillView.Line(cells, BillView.check(BillCells.check(kinds, cells.stream().map(BillView.Cell::text).toList()))));
            }
            if (!rows.isEmpty()) out.add(new BillView.Table(t.headings().stream().map(h -> line(h, 60)).toList(), kinds.stream().map(Enum::name).toList(),
                    kinds.stream().map(BillTable.Kind::figure).toList(), rows));
        }
        return out;
    }

    private static BillTable.Kind kind(String name) {
        for (BillTable.Kind k : BillTable.Kind.values()) if (k.name().equals(name)) return k;
        return BillTable.Kind.OTHER;
    }

    /** The type comes from the file itself, so a saved file can never be shown as a web page. */
    private static String type(MultipartFile file, byte[] b) {
        if (BillTextReader.isPdf(file.getOriginalFilename(), file.getContentType()) && b.length > 4 && b[0] == '%' && b[1] == 'P') return "application/pdf";
        if (b.length > 3 && (b[0] & 255) == 0xFF && (b[1] & 255) == 0xD8) return "image/jpeg";
        if (b.length > 3 && (b[0] & 255) == 0x89 && b[1] == 'P') return "image/png";
        throw ApiException.bad("Choose a PDF, JPG or PNG file.");
    }

    private static String line(String text, int most) {
        String t = text == null ? "" : text.replaceAll("\\s+", " ").trim();
        return t.length() > most ? t.substring(0, most) : t;
    }

    private static String key(String text) {
        return text.toUpperCase().replaceAll("[^\\p{L}\\p{N}]", "");
    }
}
