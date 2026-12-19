package com.pharmacy.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.AuditException;
import com.pharmacy.model.AuditRun;
import com.pharmacy.model.AuditStockLine;
import com.pharmacy.model.Counter;
import jakarta.annotation.PreDestroy;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AuditRunService {
    public record CreateReq(String type, String month, LocalDate fromDate, LocalDate toDate, List<String> supplierIds) {}
    public record ReasonReq(String reason) {}

    private final MongoTemplate mongo;
    private final AuditEngine engine;
    private final AuditService audit;
    private final ExecutorService pool = Executors.newFixedThreadPool(2);

    @PreDestroy void shutdown() { pool.shutdown(); }

    private long next(String key) {
        Counter c = mongo.findAndModify(query(where("id").is(key)), new Update().inc("seq", 1),
                FindAndModifyOptions.options().upsert(true).returnNew(true), Counter.class);
        return c.getSeq();
    }

    private AuditRun load(String id) {
        AuditRun run = mongo.findOne(query(where("id").is(id).and("branchId").is(BranchContext.requireBranchId())), AuditRun.class);
        if (run == null) throw ApiException.notFound("Audit run not found.");
        return run;
    }

    private void trail(AuditRun run, String action, String note) {
        if (run.getTrail() == null) run.setTrail(new ArrayList<>());
        run.getTrail().add(AuditRun.Trail.builder().at(LocalDateTime.now(InventoryService.IST)).user(AuditService.currentUser())
                .action(action).note(note).build());
    }

    private void start(String id) { pool.submit(() -> engine.execute(id)); }

    public AuditRun create(CreateReq r) {
        String branchId = BranchContext.requireBranchId();
        LocalDate today = LocalDate.now(InventoryService.IST);
        LocalDate from, to;
        String type = "CUSTOM".equalsIgnoreCase(r.type()) ? "CUSTOM" : "MONTHLY";
        if (type.equals("MONTHLY")) {
            YearMonth ym;
            try { ym = r.month() == null || r.month().isBlank() ? YearMonth.from(today.minusMonths(1)) : YearMonth.parse(r.month()); }
            catch (Exception e) { throw ApiException.bad("Month must look like 2026-11."); }
            from = ym.atDay(1);
            to = ym.atEndOfMonth();
        } else {
            from = r.fromDate();
            to = r.toDate();
        }
        if (from == null || to == null) throw ApiException.bad("Choose the period to audit.");
        if (to.isBefore(from)) throw ApiException.bad("The end date cannot be before the start date.");
        if (to.isAfter(today)) to = today;
        if (to.isBefore(from)) throw ApiException.bad("This period has not started yet.");
        if (java.time.temporal.ChronoUnit.DAYS.between(from, to) > 366) throw ApiException.bad("An audit can cover at most one year.");
        List<String> warnings = new ArrayList<>();
        for (AuditRun o : mongo.find(query(where("branchId").is(branchId).and("status").is("LOCKED")
                .and("fromDate").lte(to).and("toDate").gte(from)), AuditRun.class))
            warnings.add("This period overlaps locked audit " + o.getRunNo() + " (" + o.getFromDate() + " to " + o.getToDate() + ").");
        for (AuditRun o : mongo.find(query(where("branchId").is(branchId).and("status").in("DRAFT", "REVIEWED", "APPROVED", "RUNNING")
                .and("fromDate").is(from).and("toDate").is(to)), AuditRun.class))
            warnings.add("Audit " + o.getRunNo() + " already covers exactly this period. You can re-run it instead.");
        AuditRun run = AuditRun.builder().branchId(branchId).runNo(String.format("AUD-%05d", next("audit-run")))
                .type(type).fromDate(from).toDate(to)
                .supplierIds(r.supplierIds() == null ? new ArrayList<>() : new ArrayList<>(r.supplierIds()))
                .status("RUNNING").progress("Queued").warnings(warnings)
                .createdBy(AuditService.currentUser()).createdAt(LocalDateTime.now(InventoryService.IST))
                .seenBy(new ArrayList<>()).trail(new ArrayList<>()).build();
        trail(run, "CREATED", type + " audit for " + from + " to " + to);
        run = mongo.save(run);
        audit.log("AUDIT_RUN", "AuditRun", run.getId(), run.getRunNo() + " " + from + ".." + to);
        start(run.getId());
        return run;
    }

    public AuditRun rerun(String id) {
        AuditRun run = load(id);
        if ("LOCKED".equals(run.getStatus())) throw ApiException.conflict("This audit is locked. An admin must unlock it before it can be re-run.");
        if ("RUNNING".equals(run.getStatus())) throw ApiException.conflict("This audit is already running.");
        run.setStatus("RUNNING");
        run.setProgress("Queued");
        run.setError(null);
        run.setRerunCount(run.getRerunCount() + 1);
        run.setReviewedBy(null); run.setReviewedAt(null); run.setApprovedBy(null); run.setApprovedAt(null);
        trail(run, "RERUN", "Re-run #" + run.getRerunCount());
        mongo.save(run);
        audit.log("AUDIT_RERUN", "AuditRun", run.getId(), run.getRunNo());
        start(run.getId());
        return run;
    }

    public AuditRun review(String id) {
        AuditRun run = load(id);
        if (!"DRAFT".equals(run.getStatus())) throw ApiException.conflict("Only a draft audit can be marked as reviewed.");
        run.setStatus("REVIEWED"); run.setReviewedBy(AuditService.currentUser()); run.setReviewedAt(LocalDateTime.now(InventoryService.IST));
        trail(run, "REVIEWED", null);
        return mongo.save(run);
    }

    public AuditRun approve(String id) {
        AuditRun run = load(id);
        if (!"REVIEWED".equals(run.getStatus())) throw ApiException.conflict("Review the audit before approving it.");
        run.setStatus("APPROVED"); run.setApprovedBy(AuditService.currentUser()); run.setApprovedAt(LocalDateTime.now(InventoryService.IST));
        trail(run, "APPROVED", null);
        audit.log("AUDIT_APPROVE", "AuditRun", run.getId(), run.getRunNo());
        return mongo.save(run);
    }

    public AuditRun lock(String id) {
        AuditRun run = load(id);
        if (!"APPROVED".equals(run.getStatus())) throw ApiException.conflict("Approve the audit before locking the period.");
        for (AuditRun o : mongo.find(query(where("branchId").is(run.getBranchId()).and("status").is("LOCKED")
                .and("fromDate").lte(run.getToDate()).and("toDate").gte(run.getFromDate())), AuditRun.class))
            throw ApiException.conflict("Audit " + o.getRunNo() + " already locks part of this period.");
        run.setStatus("LOCKED"); run.setLockedBy(AuditService.currentUser()); run.setLockedAt(LocalDateTime.now(InventoryService.IST));
        trail(run, "LOCKED", "Back-dated changes are blocked for " + run.getFromDate() + " to " + run.getToDate());
        audit.log("AUDIT_LOCK", "AuditRun", run.getId(), run.getRunNo());
        return mongo.save(run);
    }

    public AuditRun unlock(String id, String reason) {
        if (reason == null || reason.trim().length() < 5) throw ApiException.bad("Enter a reason (at least 5 characters) to unlock.");
        AuditRun run = load(id);
        if (!"LOCKED".equals(run.getStatus())) throw ApiException.conflict("This audit is not locked.");
        run.setStatus("APPROVED"); run.setUnlockedBy(AuditService.currentUser()); run.setUnlockedAt(LocalDateTime.now(InventoryService.IST));
        run.setUnlockReason(reason.trim());
        trail(run, "UNLOCKED", reason.trim());
        audit.log("AUDIT_UNLOCK", "AuditRun", run.getId(), run.getRunNo() + ": " + reason.trim());
        return mongo.save(run);
    }

    public List<AuditRun> list() {
        Query q = query(where("branchId").is(BranchContext.requireBranchId())).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(200);
        q.fields().exclude("days").exclude("suppliers").exclude("trail");
        return mongo.find(q, AuditRun.class);
    }

    public AuditRun get(String id) { return load(id); }

    public Page<AuditException> exceptions(String id, String severity, String category, String supplierId, String q, int page, int size) {
        load(id);
        Criteria c = where("runId").is(id);
        if (severity != null && !severity.isBlank()) c = c.and("severity").is(severity);
        if (category != null && !category.isBlank()) c = c.and("category").is(category);
        if (supplierId != null && !supplierId.isBlank()) c = c.and("supplierId").is(supplierId);
        if (q != null && !q.isBlank()) {
            Pattern p = Pattern.compile(Pattern.quote(q.trim()), Pattern.CASE_INSENSITIVE);
            c = c.orOperator(where("message").regex(p), where("refNo").regex(p), where("supplierName").regex(p));
        }
        Query query = query(c);
        long total = mongo.count(query, AuditException.class);
        PageRequest pr = PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 200));
        List<AuditException> rows = mongo.find(query.with(pr).with(Sort.by(Sort.Order.asc("severityRank"), Sort.Order.desc("amount"))), AuditException.class);
        return new PageImpl<>(rows, pr, total);
    }

    private static int rank(String s) { return "HIGH".equals(s) ? 0 : "MEDIUM".equals(s) ? 1 : 2; }

    public Page<AuditStockLine> stock(String id, boolean onlyVariance, String q, int page, int size) {
        load(id);
        Criteria c = where("runId").is(id);
        if (onlyVariance) c = c.orOperator(where("variance").ne(0), where("physicalVariance").nin(0, null));
        if (q != null && !q.isBlank()) c = c.and("medicineName").regex(Pattern.compile(Pattern.quote(q.trim()), Pattern.CASE_INSENSITIVE));
        Query query = query(c);
        long total = mongo.count(query, AuditStockLine.class);
        PageRequest pr = PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 200));
        return new PageImpl<>(mongo.find(query.with(pr).with(Sort.by("medicineName")), AuditStockLine.class), pr, total);
    }

    /** Runs that finished (or failed) and the current user has not yet seen. */
    public List<AuditRun> notifications() {
        String user = AuditService.currentUser();
        Query q = query(where("branchId").is(BranchContext.requireBranchId()).and("status").in("DRAFT", "FAILED")
                .and("seenBy").ne(user)).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(20);
        q.fields().exclude("days").exclude("suppliers").exclude("trail");
        return mongo.find(q, AuditRun.class);
    }

    public void markSeen(String id) {
        mongo.updateFirst(query(where("id").is(id).and("branchId").is(BranchContext.requireBranchId())),
                new Update().addToSet("seenBy", AuditService.currentUser()), AuditRun.class);
    }

    // ------------------------------------------------------------------ exports
    private static void put(Row row, int col, Object v) {
        var cell = row.createCell(col);
        if (v == null) return;
        if (v instanceof Number n) cell.setCellValue(n.doubleValue());
        else cell.setCellValue(String.valueOf(v));
    }

    private static void sheet(XSSFWorkbook wb, String name, String[] head, List<Object[]> rows) {
        Sheet s = wb.createSheet(name);
        var bold = wb.createCellStyle();
        var f = wb.createFont(); f.setBold(true); bold.setFont(f);
        Row h = s.createRow(0);
        for (int i = 0; i < head.length; i++) { put(h, i, head[i]); h.getCell(i).setCellStyle(bold); }
        int r = 1;
        for (Object[] o : rows) { Row row = s.createRow(r++); for (int i = 0; i < o.length; i++) put(row, i, o[i]); }
        for (int i = 0; i < head.length; i++) s.setColumnWidth(i, Math.min(60, Math.max(12, head[i].length() + 4)) * 256);
        s.createFreezePane(0, 1);
    }

    public byte[] exportXlsx(String id) {
        AuditRun run = load(id);
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            AuditRun.Summary s = run.getSummary() == null ? AuditRun.Summary.builder().build() : run.getSummary();
            List<Object[]> sum = new ArrayList<>();
            sum.add(new Object[]{"Audit", run.getRunNo()});
            sum.add(new Object[]{"Period", run.getFromDate() + " to " + run.getToDate()});
            sum.add(new Object[]{"Status", run.getStatus()});
            sum.add(new Object[]{"Total purchase", s.getTotalPurchase()});
            sum.add(new Object[]{"Purchase returns", s.getPurchaseReturns()});
            sum.add(new Object[]{"Total sales (with GST)", s.getTotalSales()});
            sum.add(new Object[]{"Sales excluding GST", s.getSalesExGst()});
            sum.add(new Object[]{"Sales returns", s.getSalesReturns()});
            sum.add(new Object[]{"Cost of goods sold", s.getCostOfGoodsSold()});
            sum.add(new Object[]{"Gross profit", s.getGrossProfit()});
            sum.add(new Object[]{"Gross margin %", s.getGrossMarginPercent()});
            sum.add(new Object[]{"Stock variance (units)", s.getStockVarianceQty()});
            sum.add(new Object[]{"Stock variance (value)", s.getStockVarianceValue()});
            sum.add(new Object[]{"Exceptions high", s.getHigh()});
            sum.add(new Object[]{"Exceptions medium", s.getMedium()});
            sum.add(new Object[]{"Exceptions low", s.getLow()});
            sheet(wb, "Summary", new String[]{"Item", "Value"}, sum);

            List<Object[]> ex = new ArrayList<>();
            for (AuditException e : mongo.find(query(where("runId").is(id)), AuditException.class))
                ex.add(new Object[]{e.getSeverity(), e.getCategory(), e.getMessage(), e.getSupplierName(), e.getRefType(), e.getRefNo(),
                        e.getDate() == null ? null : e.getDate().toString(), e.getAmount()});
            ex.sort((a, b) -> rank(String.valueOf(a[0])) - rank(String.valueOf(b[0])));
            sheet(wb, "Exceptions", new String[]{"Severity", "Category", "Message", "Supplier", "Type", "Reference", "Date", "Amount"}, ex);

            List<Object[]> sup = new ArrayList<>();
            if (run.getSuppliers() != null) for (var x : run.getSuppliers())
                sup.add(new Object[]{x.getName(), x.getOpeningBalance(), x.getPurchases(), x.getReturns(), x.getPayments(), x.getClosingBalance(),
                        x.getOverdue(), x.getInvoices(), x.getExceptions(), x.getExpiredStockValue(), x.getNearExpiryStockValue()});
            sheet(wb, "Suppliers", new String[]{"Supplier", "Opening", "Purchases", "Returns", "Payments", "Closing", "Overdue", "Invoices", "Exceptions", "Expired stock value", "Near-expiry stock value"}, sup);

            List<Object[]> days = new ArrayList<>();
            if (run.getDays() != null) for (var d : run.getDays())
                days.add(new Object[]{d.getDate().toString(), d.getBills(), d.getCancelled(), d.getSales(), d.getCash(), d.getUpi(), d.getCard(), d.getCredit(), d.getOther(), d.getSalesReturns(), d.getExceptions()});
            sheet(wb, "Days", new String[]{"Date", "Bills", "Cancelled", "Sales", "Cash", "UPI", "Card", "Credit", "Other", "Sales returns", "Exceptions"}, days);

            List<Object[]> st = new ArrayList<>();
            for (AuditStockLine l : mongo.find(query(where("runId").is(id)).with(Sort.by("medicineName")), AuditStockLine.class))
                st.add(new Object[]{l.getMedicineName(), l.getBatchNo(), l.getExpiryDate() == null ? null : l.getExpiryDate().toString(), l.getOpening(), l.getPurchases(),
                        l.getPurchaseReturns(), l.getSales(), l.getSalesReturns(), l.getAdjustments(), l.getExpected(), l.getSystem(), l.getVariance(),
                        l.getPhysical(), l.getPhysicalVariance(), l.getVarianceValue()});
            sheet(wb, "Stock", new String[]{"Medicine", "Batch", "Expiry", "Opening", "Purchases", "Purchase returns", "Sales", "Sales returns", "Adjustments", "Expected", "System", "Variance", "Physical count", "Physical variance", "Variance value"}, st);

            List<Object[]> tx = new ArrayList<>();
            var t = run.getTax();
            if (t != null) {
                tx.add(new Object[]{"CGST", t.getInputCgst(), t.getOutputCgst()});
                tx.add(new Object[]{"SGST", t.getInputSgst(), t.getOutputSgst()});
                tx.add(new Object[]{"IGST", t.getInputIgst(), t.getOutputIgst()});
                tx.add(new Object[]{"GST on returns", t.getPurchaseReturnGst(), t.getSalesReturnGst()});
                tx.add(new Object[]{"Total", t.getInputTotal(), t.getOutputTotal()});
                tx.add(new Object[]{"Net GST payable", null, t.getNetPayable()});
            }
            sheet(wb, "Tax", new String[]{"Tax", "Input (purchases)", "Output (sales)"}, tx);
            wb.write(out);
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw ApiException.bad("Could not build the Excel file.");
        }
    }

    public byte[] exportPdf(String id) {
        AuditRun run = load(id);
        List<String> lines = new ArrayList<>();
        AuditRun.Summary s = run.getSummary();
        lines.add("Audit " + run.getRunNo() + "   " + run.getFromDate() + " to " + run.getToDate() + "   Status: " + run.getStatus());
        lines.add("");
        if (s != null) {
            lines.add("Total purchase: Rs." + s.getTotalPurchase() + "   Purchase returns: Rs." + s.getPurchaseReturns());
            lines.add("Total sales: Rs." + s.getTotalSales() + "   Sales excl. GST: Rs." + s.getSalesExGst() + "   Sales returns: Rs." + s.getSalesReturns());
            lines.add("Cost of goods sold: Rs." + s.getCostOfGoodsSold() + "   Gross profit: Rs." + s.getGrossProfit() + " (" + s.getGrossMarginPercent() + "%)");
            lines.add("Stock variance: " + s.getStockVarianceQty() + " units, Rs." + s.getStockVarianceValue());
            lines.add("Exceptions: " + s.getHigh() + " high, " + s.getMedium() + " medium, " + s.getLow() + " low");
        }
        lines.add("");
        lines.add("SUPPLIER SUMMARY");
        if (run.getSuppliers() != null) for (var x : run.getSuppliers())
            lines.add(x.getName() + ": opening " + x.getOpeningBalance() + ", purchases " + x.getPurchases() + ", returns " + x.getReturns()
                    + ", paid " + x.getPayments() + ", closing " + x.getClosingBalance() + ", exceptions " + x.getExceptions());
        lines.add("");
        lines.add("DAY-WISE SALES");
        if (run.getDays() != null) for (var d : run.getDays()) if (d.getBills() > 0 || d.getExceptions() > 0)
            lines.add(d.getDate() + ": " + d.getBills() + " bills, Rs." + d.getSales() + " (cash " + d.getCash() + ", UPI " + d.getUpi()
                    + ", card " + d.getCard() + ", credit " + d.getCredit() + "), exceptions " + d.getExceptions());
        lines.add("");
        lines.add("EXCEPTIONS (high and medium, first 300)");
        for (AuditException e : mongo.find(query(where("runId").is(id).and("severity").in("HIGH", "MEDIUM"))
                .with(Sort.by(Sort.Direction.DESC, "amount")).limit(300), AuditException.class))
            lines.add("[" + e.getSeverity() + "] " + (e.getRefNo() == null ? "" : e.getRefNo() + " - ") + e.getMessage());
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDPageContentStream cs = null;
            float y = 0;
            for (String raw : lines) {
                String text = raw == null ? "" : raw.replaceAll("[^\\x20-\\x7E]", "?");
                List<String> wrapped = new ArrayList<>();
                while (text.length() > 110) { int cut = text.lastIndexOf(' ', 110); if (cut < 40) cut = 110; wrapped.add(text.substring(0, cut)); text = text.substring(cut).trim(); }
                wrapped.add(text);
                for (String w : wrapped) {
                    if (cs == null || y < 50) {
                        if (cs != null) cs.close();
                        PDPage page = new PDPage(PDRectangle.A4);
                        doc.addPage(page);
                        cs = new PDPageContentStream(doc, page);
                        y = 800;
                    }
                    cs.beginText(); cs.setFont(font, 9); cs.newLineAtOffset(40, y); cs.showText(w); cs.endText();
                    y -= 12;
                }
            }
            if (cs != null) cs.close();
            doc.save(out);
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw ApiException.bad("Could not build the PDF.");
        }
    }
}
