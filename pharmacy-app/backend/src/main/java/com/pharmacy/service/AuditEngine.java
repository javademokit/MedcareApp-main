package com.pharmacy.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.model.AuditException;
import com.pharmacy.model.AuditLog;
import com.pharmacy.model.AuditRun;
import com.pharmacy.model.AuditStockLine;
import com.pharmacy.model.Batch;
import com.pharmacy.model.Grn;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.PhysicalCount;
import com.pharmacy.model.PurchaseReturn;
import com.pharmacy.model.RegisterEntry;
import com.pharmacy.model.Sale;
import com.pharmacy.model.SalesReturn;
import com.pharmacy.model.StockMovement;
import com.pharmacy.model.Supplier;
import com.pharmacy.model.SupplierPayment;
import com.pharmacy.repo.Repos.MedicineRepository;
import com.pharmacy.repo.Repos.SupplierRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/**
 * Computes an audit run: purchase audit, sales audit, stock reconciliation, supplier summary and tax check.
 * Everything takes the branch from the run itself, so it can run on a background thread.
 */
@Service
@RequiredArgsConstructor
public class AuditEngine {
    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private final MongoTemplate mongo;
    private final MedicineRepository medicines;
    private final SupplierRepository supplierRepo;

    public void execute(String runId) {
        AuditRun run = mongo.findById(runId, AuditRun.class);
        if (run == null) return;
        try {
            new Job(run).run();
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            mongo.updateFirst(query(where("id").is(runId)), new Update().set("status", "FAILED")
                    .set("error", message).set("progress", "Failed"), AuditRun.class);
        }
    }

    private static BigDecimal z(BigDecimal v) { return v == null ? ZERO : v; }
    private static BigDecimal r2(BigDecimal v) { return z(v).setScale(2, RoundingMode.HALF_UP); }
    private static boolean blank(String v) { return v == null || v.isBlank(); }
    private static String norm(String v) { return v == null ? "" : v.toUpperCase().replaceAll("[^A-Z0-9]", ""); }

    private final class Job {
        final AuditRun run;
        final String branchId;
        final LocalDate from;
        final LocalDate to;
        final LocalDateTime fromDT;
        final LocalDateTime toDT;
        final Set<String> scope = new HashSet<>();
        final List<AuditException> out = new ArrayList<>();
        final Map<String, Supplier> suppliers = new HashMap<>();
        final Map<String, Medicine> meds = new HashMap<>();
        final Map<String, Batch> batchById = new HashMap<>();
        final Map<String, Batch> batchByKey = new HashMap<>();
        final Map<LocalDate, AuditRun.DayRow> days = new TreeMap<>();
        final Map<String, AuditRun.SupplierRow> supplierRows = new LinkedHashMap<>();
        final LocalDate today = LocalDate.now(InventoryService.IST);
        BigDecimal cogs = ZERO;
        BigDecimal salesExGst = ZERO;
        BigDecimal salesTotal = ZERO;
        BigDecimal purchaseTotal = ZERO;
        BigDecimal purchaseReturnTotal = ZERO;
        BigDecimal salesReturnTotal = ZERO;
        int salesBills;
        int cancelledBills;
        int purchaseInvoices;
        List<AuditRun.DayRow> dayList = new ArrayList<>();
        AuditRun.TaxSummary tax;

        Job(AuditRun run) {
            this.run = run;
            this.branchId = run.getBranchId();
            this.from = run.getFromDate();
            this.to = run.getToDate();
            this.fromDT = from.atStartOfDay();
            this.toDT = to.plusDays(1).atStartOfDay();
            if (run.getSupplierIds() != null) scope.addAll(run.getSupplierIds());
        }

        boolean inScope(String supplierId) { return scope.isEmpty() || (supplierId != null && scope.contains(supplierId)); }

        String supplierName(String id) {
            Supplier s = id == null ? null : suppliers.get(id);
            return s == null ? (id == null ? "Unassigned" : "Supplier") : s.getName();
        }

        void progress(String text) {
            mongo.updateFirst(query(where("id").is(run.getId())), new Update().set("progress", text), AuditRun.class);
        }

        void ex(String severity, String category, String message, String supplierId, String refType, String refId,
                String refNo, LocalDate date, BigDecimal amount) {
            out.add(AuditException.builder().runId(run.getId()).branchId(branchId).severity(severity).severityRank("HIGH".equals(severity) ? 0 : "MEDIUM".equals(severity) ? 1 : 2).category(category)
                    .message(message).supplierId(supplierId).supplierName(supplierId == null ? null : supplierName(supplierId))
                    .refType(refType).refId(refId).refNo(refNo).date(date).amount(amount == null ? null : r2(amount)).build());
        }

        AuditRun.SupplierRow row(String supplierId) {
            String key = supplierId == null ? "UNASSIGNED" : supplierId;
            return supplierRows.computeIfAbsent(key, k -> AuditRun.SupplierRow.builder().supplierId(supplierId)
                    .name(supplierName(supplierId)).openingBalance(ZERO).purchases(ZERO).returns(ZERO).payments(ZERO)
                    .closingBalance(ZERO).overdue(ZERO).expiredStockValue(ZERO).nearExpiryStockValue(ZERO).build());
        }

        BigDecimal unitCost(Batch b) {
            if (b == null) return null;
            if (b.getEffectiveUnitCost() != null) return b.getEffectiveUnitCost();
            if (b.getPurchaseRate() == null) return null;
            Medicine m = meds.get(b.getMedicineId());
            int perPack = m == null || m.getUnitsPerPack() <= 0 ? 1 : m.getUnitsPerPack();
            return b.getPurchaseRate().divide(BigDecimal.valueOf(perPack), 4, RoundingMode.HALF_UP);
        }

        void run() {
            progress("Loading data");
            for (Supplier s : supplierRepo.findAll()) suppliers.put(s.getId(), s);
            for (Medicine m : medicines.findAll()) meds.put(m.getId(), m);
            for (Batch b : mongo.find(query(where("branchId").is(branchId)), Batch.class)) {
                batchById.put(b.getId(), b);
                batchByKey.put(b.getMedicineId() + "|" + b.getBatchNo(), b);
            }
            for (LocalDate d = from; !d.isAfter(to) && days.size() < 400; d = d.plusDays(1)) {
                days.put(d, AuditRun.DayRow.builder().date(d).bills(0).cancelled(0).sales(ZERO).cash(ZERO).upi(ZERO)
                        .card(ZERO).credit(ZERO).other(ZERO).salesReturns(ZERO).exceptions(0).build());
            }
            mongo.remove(query(where("runId").is(run.getId())), AuditException.class);
            mongo.remove(query(where("runId").is(run.getId())), AuditStockLine.class);

            progress("Auditing purchases");
            purchaseAudit();
            progress("Auditing sales");
            salesAudit();
            progress("Reconciling stock");
            List<AuditStockLine> stock = stockReconciliation();
            progress("Checking tax");
            taxCheck();
            progress("Saving results");
            finish(stock);
        }

        // ---------------------------------------------------------------- purchases
        void purchaseAudit() {
            List<Grn> grns = mongo.find(query(where("branchId").is(branchId).and("invoiceDate").lte(to))
                    .with(Sort.by("invoiceDate")), Grn.class);
            List<SupplierPayment> payments = mongo.find(query(where("branchId").is(branchId)), SupplierPayment.class);
            List<PurchaseReturn> returns = mongo.find(query(where("branchId").is(branchId).and("returnDate").lte(to)), PurchaseReturn.class);

            Set<String> activeIds = new HashSet<>();
            for (Grn g : grns) if (g.getStatus() == null || "ACTIVE".equals(g.getStatus())) activeIds.add(g.getId());
            Map<String, BigDecimal> paidByGrnAll = new HashMap<>();
            Map<String, BigDecimal> paidByGrnToDate = new HashMap<>();
            for (SupplierPayment p : payments) {
                if (!activeIds.contains(p.getPurchaseId())) continue;
                paidByGrnAll.merge(p.getPurchaseId(), z(p.getAmount()), BigDecimal::add);
                if (p.getPaymentDate() != null && !p.getPaymentDate().isAfter(to))
                    paidByGrnToDate.merge(p.getPurchaseId(), z(p.getAmount()), BigDecimal::add);
                AuditRun.SupplierRow sr = inScope(p.getSupplierId()) ? row(p.getSupplierId()) : null;
                if (sr != null && p.getPaymentDate() != null) {
                    if (p.getPaymentDate().isBefore(from)) sr.setOpeningBalance(sr.getOpeningBalance().subtract(z(p.getAmount())));
                    else if (!p.getPaymentDate().isAfter(to)) sr.setPayments(sr.getPayments().add(z(p.getAmount())));
                }
            }

            // goods received per GRN according to the stock ledger
            Map<String, Long> movementQty = new HashMap<>();
            Set<String> periodGrnIds = new HashSet<>();
            for (Grn g : grns) if (!g.getInvoiceDate().isBefore(from)) periodGrnIds.add(g.getId());
            if (!periodGrnIds.isEmpty()) {
                for (StockMovement m : mongo.find(query(where("branchId").is(branchId).and("refType").is("GRN")
                        .and("refId").in(periodGrnIds).and("type").is("PURCHASE")), StockMovement.class)) {
                    movementQty.merge(m.getRefId(), (long) m.getQty(), Long::sum);
                }
            }

            Map<String, BigDecimal> lastRate = new HashMap<>();
            Map<String, Grn> dupByNo = new HashMap<>();
            Map<String, Grn> dupByAmount = new HashMap<>();
            for (Grn g : grns) {
                boolean active = g.getStatus() == null || "ACTIVE".equals(g.getStatus());
                boolean inPeriod = !g.getInvoiceDate().isBefore(from);
                boolean scoped = inScope(g.getSupplierId());
                BigDecimal total = z(g.getTotal());
                if (scoped && active) {
                    AuditRun.SupplierRow sr = row(g.getSupplierId());
                    if (!inPeriod) sr.setOpeningBalance(sr.getOpeningBalance().add(total));
                    else { sr.setPurchases(sr.getPurchases().add(total)); sr.setInvoices(sr.getInvoices() + 1); }
                }
                if (active && g.getItems() != null) {
                    for (Grn.Item it : g.getItems()) {
                        if (it.getMedicineId() == null || it.getRate() == null) continue;
                        String key = g.getSupplierId() + "|" + it.getMedicineId();
                        BigDecimal prev = lastRate.get(key);
                        if (inPeriod && scoped && prev != null && prev.signum() > 0) {
                            BigDecimal change = it.getRate().subtract(prev).multiply(BigDecimal.valueOf(100))
                                    .divide(prev, 1, RoundingMode.HALF_UP);
                            if (change.abs().compareTo(BigDecimal.valueOf(10)) > 0) {
                                ex(change.abs().compareTo(BigDecimal.valueOf(25)) > 0 ? "HIGH" : "MEDIUM", "RATE_MISMATCH",
                                        it.getMedicineName() + ": rate " + r2(it.getRate()) + " compared with " + r2(prev)
                                                + " on the previous purchase (" + (change.signum() > 0 ? "+" : "") + change + "%).",
                                        g.getSupplierId(), "GRN", g.getId(), g.getSupplierInvoiceNo(), g.getInvoiceDate(),
                                        it.getRate().subtract(prev).abs().multiply(BigDecimal.valueOf(Math.max(1, it.getPacks()))));
                            }
                        }
                        lastRate.put(key, it.getRate());
                    }
                }
                if (!inPeriod || !scoped) continue;

                String sid = g.getSupplierId();
                String no = g.getSupplierInvoiceNo();
                if (!active) {
                    if ("VOIDED".equals(g.getStatus()))
                        ex("LOW", "VOIDED_INVOICE", "Invoice was voided" + (blank(g.getVoidReason()) ? "." : ": " + g.getVoidReason()),
                                sid, "GRN", g.getId(), no, g.getInvoiceDate(), total);
                    continue;
                }
                purchaseInvoices++;
                purchaseTotal = purchaseTotal.add(total);

                if (blank(no)) ex("HIGH", "MISSING_INVOICE", "Purchase has no supplier invoice number.", sid, "GRN", g.getId(), no, g.getInvoiceDate(), total);
                if (blank(g.getInvoiceDocumentId()))
                    ex("MEDIUM", "MISSING_INVOICE_COPY", "No scanned or uploaded copy of the supplier invoice is attached.", sid, "GRN", g.getId(), no, g.getInvoiceDate(), total);
                String nk = norm(no);
                String sKey = (blank(g.getSupplierGstin()) ? sid : g.getSupplierGstin()) + "|" + nk;
                Grn same = nk.isEmpty() ? null : dupByNo.putIfAbsent(sKey, g);
                if (same != null) ex("HIGH", "DUPLICATE_INVOICE", "Invoice " + no + " was entered more than once for this supplier (also " + same.getSupplierInvoiceNo() + ").",
                        sid, "GRN", g.getId(), no, g.getInvoiceDate(), total);
                else if (!nk.isEmpty()) {
                    Grn alt = dupByAmount.putIfAbsent(nk + "|" + total.toPlainString() + "|" + g.getInvoiceDate(), g);
                    if (alt != null) ex("HIGH", "DUPLICATE_INVOICE", "Same invoice number, date and amount as another supplier entry (" + alt.getSupplierName() + ").",
                            sid, "GRN", g.getId(), no, g.getInvoiceDate(), total);
                }
                if (g.getCreatedAt() != null && g.getCreatedAt().toLocalDate().isAfter(g.getInvoiceDate().plusDays(7)))
                    ex("LOW", "LATE_ENTRY", "Invoice was entered on " + g.getCreatedAt().toLocalDate() + ", more than 7 days after its date.",
                            sid, "GRN", g.getId(), no, g.getInvoiceDate(), total);

                BigDecimal lineSum = ZERO, taxSum = ZERO;
                long expectedUnits = 0;
                LocalDate received = g.getReceivedDate() == null ? g.getInvoiceDate() : g.getReceivedDate();
                if (g.getItems() != null) for (Grn.Item it : g.getItems()) {
                    String name = it.getMedicineName() == null ? "Medicine" : it.getMedicineName();
                    lineSum = lineSum.add(z(it.getLineTotal()));
                    taxSum = taxSum.add(z(it.getLineTaxAmount()));
                    expectedUnits += (long) it.getQty() + it.getFreeQty();
                    if (blank(it.getBatchNo())) ex("MEDIUM", "MISSING_BATCH", name + ": batch number is missing.", sid, "GRN", g.getId(), no, g.getInvoiceDate(), it.getLineTotal());
                    if (it.getExpiryDate() == null) ex("MEDIUM", "MISSING_EXPIRY", name + ": expiry date is missing.", sid, "GRN", g.getId(), no, g.getInvoiceDate(), it.getLineTotal());
                    else if (it.getExpiryDate().isBefore(received))
                        ex("HIGH", "EXPIRED_RECEIVED", name + " (batch " + it.getBatchNo() + ") was received already expired on " + it.getExpiryDate() + ".", sid, "GRN", g.getId(), no, g.getInvoiceDate(), it.getLineTotal());
                    else if (!it.getExpiryDate().isAfter(received.plusDays(90)))
                        ex("MEDIUM", "NEAR_EXPIRY_RECEIVED", name + " (batch " + it.getBatchNo() + ") was received with under 3 months to expiry (" + it.getExpiryDate() + ").", sid, "GRN", g.getId(), no, g.getInvoiceDate(), it.getLineTotal());
                    if (it.getRate() != null && it.getMrp() != null && it.getRate().compareTo(it.getMrp()) > 0)
                        ex("HIGH", "RATE_ABOVE_MRP", name + ": purchase rate " + r2(it.getRate()) + " is above MRP " + r2(it.getMrp()) + ".", sid, "GRN", g.getId(), no, g.getInvoiceDate(), it.getLineTotal());
                    Medicine m = meds.get(it.getMedicineId());
                    if (m != null && m.getGstPercent() != null && it.getGstPercent() != null && m.getGstPercent().compareTo(it.getGstPercent()) != 0)
                        ex("MEDIUM", "GST_MISMATCH", name + ": invoice GST " + it.getGstPercent() + "% but medicine master has " + m.getGstPercent() + "%.", sid, "GRN", g.getId(), no, g.getInvoiceDate(), it.getLineTaxAmount());
                    Batch b = batchByKey.get(it.getMedicineId() + "|" + it.getBatchNo());
                    if (b == null) {
                        if (!Boolean.FALSE.equals(g.getStockReceived()))
                            ex("HIGH", "BATCH_MISSING", name + ": batch " + it.getBatchNo() + " is not in stock records.", sid, "GRN", g.getId(), no, g.getInvoiceDate(), it.getLineTotal());
                    } else {
                        if (b.getMrp() != null && it.getMrp() != null && b.getMrp().subtract(it.getMrp()).abs().compareTo(new BigDecimal("0.01")) > 0)
                            ex("LOW", "MRP_MISMATCH", name + ": invoice MRP " + r2(it.getMrp()) + " but stock batch shows " + r2(b.getMrp()) + ".", sid, "GRN", g.getId(), no, g.getInvoiceDate(), null);
                        if (b.getPurchaseRate() != null && it.getPurchaseRate() != null && b.getPurchaseRate().subtract(it.getPurchaseRate()).abs().compareTo(new BigDecimal("0.01")) > 0)
                            ex("LOW", "RATE_MISMATCH", name + ": invoice rate " + r2(it.getPurchaseRate()) + " but stock batch shows " + r2(b.getPurchaseRate()) + ".", sid, "GRN", g.getId(), no, g.getInvoiceDate(), null);
                    }
                }
                if (lineSum.signum() > 0 && lineSum.subtract(total).abs().compareTo(BigDecimal.valueOf(2)) > 0)
                    ex("HIGH", "TOTAL_MISMATCH", "Invoice total " + r2(total) + " does not match the sum of its lines " + r2(lineSum) + ".", sid, "GRN", g.getId(), no, g.getInvoiceDate(), lineSum.subtract(total).abs());
                BigDecimal headerTax = z(g.getCgstAmount()).add(z(g.getSgstAmount())).add(z(g.getIgstAmount()));
                if (taxSum.signum() > 0 && taxSum.subtract(headerTax).abs().compareTo(BigDecimal.ONE) > 0)
                    ex("MEDIUM", "GST_MISMATCH", "GST on the invoice header " + r2(headerTax) + " does not match GST on its lines " + r2(taxSum) + ".", sid, "GRN", g.getId(), no, g.getInvoiceDate(), taxSum.subtract(headerTax).abs());
                if (headerTax.signum() > 0 && blank(g.getSupplierGstin()))
                    ex("MEDIUM", "ITC_NO_GSTIN", "GST was charged but the supplier GSTIN is missing, so input credit may be refused.", sid, "GRN", g.getId(), no, g.getInvoiceDate(), headerTax);
                if (!Boolean.FALSE.equals(g.getStockReceived()) && !"PENDING_IMPORT".equals(g.getStatus()) && movementQty.containsKey(g.getId())) {
                    long got = movementQty.get(g.getId());
                    if (got < expectedUnits) ex("HIGH", "SHORT_QTY", "Invoice lists " + expectedUnits + " units but only " + got + " were added to stock.", sid, "GRN", g.getId(), no, g.getInvoiceDate(), null);
                    else if (got > expectedUnits) ex("MEDIUM", "EXCESS_QTY", "Invoice lists " + expectedUnits + " units but " + got + " were added to stock.", sid, "GRN", g.getId(), no, g.getInvoiceDate(), null);
                } else if (!Boolean.FALSE.equals(g.getStockReceived()) && !"PENDING_IMPORT".equals(g.getStatus()) && expectedUnits > 0)
                    ex("HIGH", "SHORT_QTY", "No stock entry exists for this invoice.", sid, "GRN", g.getId(), no, g.getInvoiceDate(), total);

                BigDecimal paidRecorded = z(g.getAmountPaid());
                BigDecimal paidFromPayments = paidByGrnAll.getOrDefault(g.getId(), ZERO);
                if (paidRecorded.subtract(paidFromPayments).abs().compareTo(new BigDecimal("0.01")) > 0)
                    ex("HIGH", "PAYMENT_MISMATCH", "Paid amount on the invoice is " + r2(paidRecorded) + " but payment entries add up to " + r2(paidFromPayments) + ".", sid, "GRN", g.getId(), no, g.getInvoiceDate(), paidRecorded.subtract(paidFromPayments).abs());
                if (paidFromPayments.subtract(total).compareTo(BigDecimal.ONE) > 0)
                    ex("HIGH", "OVERPAID_INVOICE", "Payments " + r2(paidFromPayments) + " are more than the invoice total " + r2(total) + ".", sid, "GRN", g.getId(), no, g.getInvoiceDate(), paidFromPayments.subtract(total));
                BigDecimal outstanding = total.subtract(paidByGrnToDate.getOrDefault(g.getId(), ZERO));
                if (outstanding.compareTo(BigDecimal.ONE) > 0) {
                    LocalDate due = g.getDueDate() != null ? g.getDueDate() : g.getInvoiceDate().plusDays(30);
                    if (due.isBefore(to)) {
                        long late = java.time.temporal.ChronoUnit.DAYS.between(due, to);
                        row(sid).setOverdue(row(sid).getOverdue().add(outstanding));
                        ex(late > 30 ? "HIGH" : "MEDIUM", "OVERDUE_INVOICE", "Unpaid " + r2(outstanding) + " was due on " + due + " (" + late + " days overdue).",
                                sid, "GRN", g.getId(), no, g.getInvoiceDate(), outstanding);
                    }
                }
            }

            for (PurchaseReturn pr : returns) {
                if (!inScope(pr.getSupplierId())) continue;
                AuditRun.SupplierRow sr = row(pr.getSupplierId());
                if (pr.getReturnDate().isBefore(from)) sr.setOpeningBalance(sr.getOpeningBalance().subtract(z(pr.getTotal())));
                else {
                    sr.setReturns(sr.getReturns().add(z(pr.getTotal())));
                    purchaseReturnTotal = purchaseReturnTotal.add(z(pr.getTotal()));
                    if (blank(pr.getCreditNoteNo()))
                        ex("MEDIUM", "CREDIT_NOTE_MISSING", "Return " + pr.getReturnNo() + " has no supplier credit note number yet.", pr.getSupplierId(), "RETURN", pr.getId(), pr.getReturnNo(), pr.getReturnDate(), pr.getTotal());
                }
            }
            for (AuditRun.SupplierRow sr : supplierRows.values()) {
                sr.setClosingBalance(sr.getOpeningBalance().add(sr.getPurchases()).subtract(sr.getReturns()).subtract(sr.getPayments()));
                if (sr.getClosingBalance().compareTo(BigDecimal.valueOf(-1)) < 0)
                    ex("HIGH", "LEDGER_MISMATCH", "Supplier balance is negative (" + r2(sr.getClosingBalance()) + "): payments and returns exceed invoices.",
                            sr.getSupplierId(), "SUPPLIER", sr.getSupplierId(), sr.getName(), to, sr.getClosingBalance().abs());
                if (sr.getReturns().compareTo(sr.getPurchases()) > 0)
                    ex("HIGH", "LEDGER_MISMATCH", "Returns " + r2(sr.getReturns()) + " are more than purchases " + r2(sr.getPurchases()) + " in this period.",
                            sr.getSupplierId(), "SUPPLIER", sr.getSupplierId(), sr.getName(), to, sr.getReturns().subtract(sr.getPurchases()));
            }
            // expired and near-expiry stock still on hand, by supplier
            for (Batch b : batchById.values()) {
                if (b.getQtyAvailable() <= 0 || b.getExpiryDate() == null || !inScope(b.getSupplierId())) continue;
                BigDecimal uc = unitCost(b);
                BigDecimal value = uc == null ? ZERO : uc.multiply(BigDecimal.valueOf(b.getQtyAvailable()));
                AuditRun.SupplierRow sr = row(b.getSupplierId());
                if (b.getExpiryDate().isBefore(to)) {
                    sr.setExpiredStockValue(sr.getExpiredStockValue().add(value));
                    Medicine m = meds.get(b.getMedicineId());
                    ex("MEDIUM", "EXPIRED_STOCK", (m == null ? "Medicine" : m.getBrandName()) + " batch " + b.getBatchNo()
                            + " expired on " + b.getExpiryDate() + " and still has " + b.getQtyAvailable() + " units in stock.",
                            b.getSupplierId(), "BATCH", b.getId(), b.getBatchNo(), b.getExpiryDate(), value);
                } else if (!b.getExpiryDate().isAfter(to.plusDays(90))) {
                    sr.setNearExpiryStockValue(sr.getNearExpiryStockValue().add(value));
                }
            }
        }

        // ---------------------------------------------------------------- sales
        void salesAudit() {
            List<Sale> sales = mongo.find(query(where("branchId").is(branchId).and("invoiceDate").gte(fromDT).lt(toDT))
                    .with(Sort.by("invoiceDate")), Sale.class);
            Set<String> registerSales = new HashSet<>();
            for (RegisterEntry re : mongo.find(query(where("branchId").is(branchId).and("at").gte(fromDT).lt(toDT)), RegisterEntry.class))
                if (re.getSaleId() != null) registerSales.add(re.getSaleId());
            Map<String, List<AuditLog>> logs = new HashMap<>();
            List<String> ids = new ArrayList<>();
            for (Sale s : sales) ids.add(s.getId());
            for (int i = 0; i < ids.size(); i += 1000) {
                for (AuditLog l : mongo.find(query(where("entity").is("Sale").and("entityId").in(ids.subList(i, Math.min(i + 1000, ids.size())))), AuditLog.class))
                    logs.computeIfAbsent(l.getEntityId(), k -> new ArrayList<>()).add(l);
            }
            Map<String, long[]> billedQty = new HashMap<>();
            Map<String, List<long[]>> numbers = new HashMap<>();
            salesBilledByBatch = billedQty;
            BigDecimal taxCgst = ZERO, taxSgst = ZERO, taxIgst = ZERO;

            for (Sale sale : sales) {
                if (sale.getItems() == null) continue;
                List<Sale.Line> lines = new ArrayList<>();
                for (Sale.Line l : sale.getItems()) if (inScope(l.getSupplierId())) lines.add(l);
                if (lines.isEmpty()) continue;
                LocalDate day = sale.getInvoiceDate().toLocalDate();
                AuditRun.DayRow dr = days.get(day);
                boolean completed = "COMPLETED".equals(sale.getStatus());
                String firstSupplier = lines.get(0).getSupplierId();
                for (Sale.Line l : lines) billedQty.computeIfAbsent(l.getBatchId(), k -> new long[1])[0] += l.getQty();
                if (scope.isEmpty()) {
                    String no = sale.getInvoiceNo();
                    int idx = no == null ? -1 : no.lastIndexOf('/');
                    if (idx >= 0) {
                        try { numbers.computeIfAbsent(no.substring(0, idx + 1), k -> new ArrayList<>()).add(new long[]{Long.parseLong(no.substring(idx + 1))}); }
                        catch (NumberFormatException ignored) { }
                    }
                }
                List<AuditLog> trail = logs.getOrDefault(sale.getId(), List.of());
                for (AuditLog l : trail) {
                    if (!"SALE".equals(l.getAction()) && !"SALE_CANCEL".equals(l.getAction())) {
                        ex("MEDIUM", "EDITED_BILL", "Bill was changed (" + l.getAction() + ") by " + l.getUser() + ".", firstSupplier, "SALE", sale.getId(), sale.getInvoiceNo(), day, sale.getGrandTotal());
                        break;
                    }
                }
                if (!completed) {
                    cancelledBills++;
                    if (dr != null) dr.setCancelled(dr.getCancelled() + 1);
                    ex("MEDIUM", "CANCELLED_BILL", "Bill was cancelled by " + (blank(sale.getCancelledBy()) ? "unknown" : sale.getCancelledBy())
                            + (blank(sale.getCancelReason()) ? "." : ": " + sale.getCancelReason()), firstSupplier, "SALE", sale.getId(), sale.getInvoiceNo(), day, sale.getGrandTotal());
                    continue;
                }
                salesBills++;
                BigDecimal billTotal = ZERO;
                for (Sale.Line l : lines) billTotal = billTotal.add(z(l.getTotal()));
                if (scope.isEmpty() && sale.getGrandTotal() != null) billTotal = sale.getGrandTotal();
                salesTotal = salesTotal.add(billTotal);
                if (dr != null) {
                    dr.setBills(dr.getBills() + 1);
                    dr.setSales(dr.getSales().add(billTotal));
                    String mode = sale.getPaymentMode() == null ? "" : sale.getPaymentMode().toUpperCase();
                    if (mode.contains("CASH")) dr.setCash(dr.getCash().add(billTotal));
                    else if (mode.contains("UPI")) dr.setUpi(dr.getUpi().add(billTotal));
                    else if (mode.contains("CARD")) dr.setCard(dr.getCard().add(billTotal));
                    else if (mode.contains("CREDIT")) dr.setCredit(dr.getCredit().add(billTotal));
                    else dr.setOther(dr.getOther().add(billTotal));
                }
                if (sale.getGrandTotal() != null && sale.getGrandTotal().signum() <= 0)
                    ex("HIGH", "ZERO_VALUE_BILL", "Bill has a zero or negative total.", firstSupplier, "SALE", sale.getId(), sale.getInvoiceNo(), day, sale.getGrandTotal());
                String mode = sale.getPaymentMode() == null ? "" : sale.getPaymentMode().toUpperCase();
                if (mode.contains("CREDIT") && blank(sale.getCustomerName()) && blank(sale.getCustomerPhone()))
                    ex("MEDIUM", "CREDIT_NO_CUSTOMER", "Credit bill has no customer name or phone to collect from.", firstSupplier, "SALE", sale.getId(), sale.getInvoiceNo(), day, sale.getGrandTotal());
                boolean noPrescription = false, noRegister = false;
                for (Sale.Line l : lines) {
                    BigDecimal taxable = l.getTaxable() != null ? l.getTaxable() : z(l.getTotal());
                    salesExGst = salesExGst.add(taxable);
                    taxCgst = taxCgst.add(z(l.getCgst())); taxSgst = taxSgst.add(z(l.getSgst())); taxIgst = taxIgst.add(z(l.getIgst()));
                    Batch b = l.getBatchId() == null ? null : batchById.get(l.getBatchId());
                    BigDecimal uc = unitCost(b);
                    if (uc != null) cogs = cogs.add(uc.multiply(BigDecimal.valueOf(l.getQty())));
                    if (l.getExpiryDate() != null && l.getExpiryDate().isBefore(day))
                        ex("HIGH", "EXPIRED_SOLD", l.getName() + " batch " + l.getBatchNo() + " was sold after its expiry date " + l.getExpiryDate() + ".", l.getSupplierId(), "SALE", sale.getId(), sale.getInvoiceNo(), day, l.getTotal());
                    if (uc != null && l.getQty() > 0) {
                        BigDecimal cost = uc.multiply(BigDecimal.valueOf(l.getQty()));
                        if (taxable.compareTo(cost.subtract(new BigDecimal("0.05"))) < 0)
                            ex("HIGH", "SELL_BELOW_COST", l.getName() + " was sold for " + r2(taxable) + " against a cost of " + r2(cost) + ".", l.getSupplierId(), "SALE", sale.getId(), sale.getInvoiceNo(), day, cost.subtract(taxable));
                    }
                    if (l.getDiscountPercent() != null) {
                        if (l.getDiscountPercent().compareTo(BigDecimal.valueOf(25)) > 0)
                            ex("HIGH", "ABNORMAL_DISCOUNT", l.getName() + ": discount of " + l.getDiscountPercent() + "% is very high.", l.getSupplierId(), "SALE", sale.getId(), sale.getInvoiceNo(), day, l.getDiscountAmount());
                        else if (l.getDiscountPercent().compareTo(BigDecimal.valueOf(15)) > 0)
                            ex("MEDIUM", "ABNORMAL_DISCOUNT", l.getName() + ": discount of " + l.getDiscountPercent() + "% is above 15%.", l.getSupplierId(), "SALE", sale.getId(), sale.getInvoiceNo(), day, l.getDiscountAmount());
                    }
                    String sch = l.getSchedule() == null ? "" : l.getSchedule().toUpperCase();
                    boolean restricted = sch.equals("H") || sch.equals("H1") || sch.equals("X") || sch.equals("NDPS");
                    if (restricted && blank(sale.getDoctorName())) noPrescription = true;
                    if ((sch.equals("H1") || sch.equals("X") || sch.equals("NDPS")) && !registerSales.contains(sale.getId())) noRegister = true;
                }
                if (noPrescription) ex("HIGH", "SCHEDULE_NO_PRESCRIPTION", "Schedule drug sold without a doctor's prescription recorded.", firstSupplier, "SALE", sale.getId(), sale.getInvoiceNo(), day, sale.getGrandTotal());
                if (noRegister) ex("HIGH", "REGISTER_MISSING", "Schedule H1/X/narcotic drug sold but there is no entry in the drug register.", firstSupplier, "SALE", sale.getId(), sale.getInvoiceNo(), day, sale.getGrandTotal());
            }
            if (scope.isEmpty()) {
                for (Map.Entry<String, List<long[]>> e : numbers.entrySet()) {
                    List<long[]> list = e.getValue();
                    list.sort(Comparator.comparingLong(a -> a[0]));
                    for (int i = 1; i < list.size(); i++) {
                        long prev = list.get(i - 1)[0], cur = list.get(i)[0];
                        if (cur - prev > 1) ex("HIGH", "BILL_GAP", "Bill numbers " + (prev + 1) + (cur - prev > 2 ? " to " + (cur - 1) : "") + " are missing between " + prev + " and " + cur + ".", null, "DAY", null, e.getKey() + (prev + 1), to, null);
                    }
                }
            }
            for (SalesReturn sr : mongo.find(query(where("branchId").is(branchId).and("returnDate").gte(from).lte(to)), SalesReturn.class)) {
                salesReturnTotal = salesReturnTotal.add(z(sr.getTotal()));
                AuditRun.DayRow dr = days.get(sr.getReturnDate());
                if (dr != null) dr.setSalesReturns(dr.getSalesReturns().add(z(sr.getTotal())));
                salesReturnGst = salesReturnGst.add(z(sr.getGstAmount()));
            }
            outCgst = taxCgst; outSgst = taxSgst; outIgst = taxIgst;
        }

        Map<String, long[]> salesBilledByBatch = new HashMap<>();
        BigDecimal salesReturnGst = ZERO, outCgst = ZERO, outSgst = ZERO, outIgst = ZERO;
        BigDecimal stockVarianceValue = ZERO, openingValue = ZERO, closingValue = ZERO;
        long stockVarianceQty = 0;
        boolean physicalUsed = false;
        LocalDate physicalDate;

        // ---------------------------------------------------------------- stock
        List<AuditStockLine> stockReconciliation() {
            PhysicalCount count = null;
            for (PhysicalCount pc : mongo.find(query(where("branchId").is(branchId).and("countDate").gte(from).lte(to))
                    .with(Sort.by(Sort.Direction.DESC, "countDate", "createdAt")).limit(1), PhysicalCount.class)) count = pc;
            Map<String, Integer> counted = new HashMap<>();
            LocalDateTime countEnd = null;
            if (count != null) {
                physicalUsed = true;
                physicalDate = count.getCountDate();
                countEnd = count.getCountDate().plusDays(1).atStartOfDay();
                if (count.getLines() != null) for (PhysicalCount.Line l : count.getLines()) counted.put(l.getBatchId(), l.getCountedQty());
            }
            final LocalDateTime cEnd = countEnd;
            // 0 opening, 1 purchases, 2 returns and voids, 3 sales, 4 sales returns and cancels, 5 adjustments, 6 after period, 7 after count
            Map<String, long[]> acc = new HashMap<>();
            try (Stream<StockMovement> stream = mongo.stream(query(where("branchId").is(branchId)), StockMovement.class)) {
                stream.forEach(m -> {
                    if (m.getAt() == null || m.getBatchId() == null) return;
                    long[] a = acc.computeIfAbsent(m.getBatchId(), k -> new long[8]);
                    long q = m.getQty();
                    String type = m.getType() == null ? "" : m.getType();
                    if (m.getAt().isBefore(fromDT)) a[0] += q;
                    else if (m.getAt().isBefore(toDT)) {
                        switch (type) {
                            case "PURCHASE" -> a[1] += q;
                            case "PURCHASE_RETURN", "PURCHASE_VOID" -> a[2] += q;
                            case "SALE" -> a[3] += q;
                            case "SALE_CANCEL", "SALE_RETURN" -> a[4] += q;
                            default -> a[5] += q;
                        }
                    } else a[6] += q;
                    if (cEnd != null && !m.getAt().isBefore(cEnd)) a[7] += q;
                });
            }
            List<AuditStockLine> lines = new ArrayList<>();
            for (Batch b : batchById.values()) {
                if (!inScope(b.getSupplierId())) continue;
                long[] a = acc.getOrDefault(b.getId(), new long[8]);
                long expected = a[0] + a[1] + a[2] + a[3] + a[4] + a[5];
                long system = b.getQtyAvailable() - a[6];
                if (expected == 0 && system == 0 && a[1] == 0 && a[3] == 0 && !counted.containsKey(b.getId())) continue;
                BigDecimal uc = unitCost(b);
                BigDecimal ucz = uc == null ? ZERO : uc;
                Medicine m = meds.get(b.getMedicineId());
                String name = m == null ? "Medicine" : m.getBrandName();
                long variance = system - expected;
                AuditStockLine line = AuditStockLine.builder().runId(run.getId()).branchId(branchId).batchId(b.getId())
                        .medicineId(b.getMedicineId()).medicineName(name).batchNo(b.getBatchNo()).supplierId(b.getSupplierId())
                        .expiryDate(b.getExpiryDate()).opening(a[0]).purchases(a[1]).purchaseReturns(a[2]).sales(a[3])
                        .salesReturns(a[4]).adjustments(a[5]).expected(expected).system(system).variance(variance)
                        .unitCost(ucz).varianceValue(r2(ucz.multiply(BigDecimal.valueOf(variance)))).build();
                if (counted.containsKey(b.getId())) {
                    long sysAtCount = b.getQtyAvailable() - a[7];
                    long pv = counted.get(b.getId()) - sysAtCount;
                    line.setPhysical((long) counted.get(b.getId()));
                    line.setPhysicalVariance(pv);
                    if (pv != 0) {
                        BigDecimal pvValue = ucz.multiply(BigDecimal.valueOf(Math.abs(pv)));
                        ex(pvValue.compareTo(BigDecimal.valueOf(1000)) >= 0 ? "HIGH" : "MEDIUM", "PHYSICAL_VARIANCE",
                                name + " batch " + b.getBatchNo() + ": counted " + counted.get(b.getId()) + " but system has " + sysAtCount
                                        + " (" + (pv > 0 ? "excess " : "short ") + Math.abs(pv) + ").",
                                b.getSupplierId(), "BATCH", b.getId(), b.getBatchNo(), physicalDate, pvValue);
                    }
                }
                if (variance != 0) {
                    BigDecimal v = ucz.multiply(BigDecimal.valueOf(Math.abs(variance)));
                    ex(v.compareTo(BigDecimal.valueOf(1000)) >= 0 || Math.abs(variance) >= 50 ? "HIGH" : "MEDIUM", "STOCK_VARIANCE",
                            name + " batch " + b.getBatchNo() + ": expected " + expected + " units from the stock ledger but system shows " + system + ".",
                            b.getSupplierId(), "BATCH", b.getId(), b.getBatchNo(), to, v);
                }
                long billed = salesBilledByBatch.getOrDefault(b.getId(), new long[1])[0];
                if (scope.isEmpty() || inScope(b.getSupplierId())) {
                    if (billed != -a[3])
                        ex("HIGH", "SALE_STOCK_MISMATCH", name + " batch " + b.getBatchNo() + ": bills in this period sold " + billed
                                + " units but the stock ledger deducted " + (-a[3]) + ".", b.getSupplierId(), "BATCH", b.getId(), b.getBatchNo(), to,
                                ucz.multiply(BigDecimal.valueOf(Math.abs(billed + a[3]))));
                }
                if (b.getQtyAvailable() < 0)
                    ex("HIGH", "NEGATIVE_STOCK", name + " batch " + b.getBatchNo() + " has negative stock (" + b.getQtyAvailable() + ").", b.getSupplierId(), "BATCH", b.getId(), b.getBatchNo(), to, null);
                if (a[5] != 0) {
                    ex("LOW", "STOCK_ADJUSTMENT", name + " batch " + b.getBatchNo() + ": stock adjusted by " + a[5] + " units in this period.", b.getSupplierId(), "BATCH", b.getId(), b.getBatchNo(), to, ucz.multiply(BigDecimal.valueOf(Math.abs(a[5]))));
                }
                stockVarianceQty += variance;
                stockVarianceValue = stockVarianceValue.add(line.getVarianceValue());
                openingValue = openingValue.add(ucz.multiply(BigDecimal.valueOf(a[0])));
                closingValue = closingValue.add(ucz.multiply(BigDecimal.valueOf(system)));
                lines.add(line);
            }
            return lines;
        }

        // ---------------------------------------------------------------- tax
        void taxCheck() {
            BigDecimal cg = ZERO, sg = ZERO, ig = ZERO, returnGst = ZERO;
            for (Grn g : mongo.find(query(where("branchId").is(branchId).and("invoiceDate").gte(from).lte(to)), Grn.class)) {
                if (g.getStatus() != null && !"ACTIVE".equals(g.getStatus())) continue;
                if (!inScope(g.getSupplierId())) continue;
                cg = cg.add(z(g.getCgstAmount())); sg = sg.add(z(g.getSgstAmount())); ig = ig.add(z(g.getIgstAmount()));
            }
            for (PurchaseReturn pr : mongo.find(query(where("branchId").is(branchId).and("returnDate").gte(from).lte(to)), PurchaseReturn.class))
                if (inScope(pr.getSupplierId())) returnGst = returnGst.add(z(pr.getGstAmount()));
            BigDecimal inputTotal = cg.add(sg).add(ig).subtract(returnGst);
            BigDecimal outputTotal = outCgst.add(outSgst).add(outIgst).subtract(salesReturnGst);
            tax = AuditRun.TaxSummary.builder().inputCgst(r2(cg)).inputSgst(r2(sg)).inputIgst(r2(ig)).inputTotal(r2(inputTotal))
                    .purchaseReturnGst(r2(returnGst)).outputCgst(r2(outCgst)).outputSgst(r2(outSgst)).outputIgst(r2(outIgst))
                    .outputTotal(r2(outputTotal)).salesReturnGst(r2(salesReturnGst)).netPayable(r2(outputTotal.subtract(inputTotal))).build();
        }

        // ---------------------------------------------------------------- results
        void finish(List<AuditStockLine> stock) {
            int high = 0, medium = 0, low = 0;
            Map<String, Integer> perSupplier = new HashMap<>();
            for (AuditException e : out) {
                switch (e.getSeverity()) { case "HIGH" -> high++; case "MEDIUM" -> medium++; default -> low++; }
                if (e.getSupplierId() != null) perSupplier.merge(e.getSupplierId(), 1, Integer::sum);
                if (e.getDate() != null && days.containsKey(e.getDate()) && !"BATCH".equals(e.getRefType()) && !"SUPPLIER".equals(e.getRefType())
                        && !"GRN".equals(e.getRefType()) && !"RETURN".equals(e.getRefType())) {
                    AuditRun.DayRow d = days.get(e.getDate());
                    d.setExceptions(d.getExceptions() + 1);
                }
            }
            for (AuditRun.SupplierRow sr : supplierRows.values()) {
                sr.setExceptions(perSupplier.getOrDefault(sr.getSupplierId(), 0));
                sr.setOpeningBalance(r2(sr.getOpeningBalance())); sr.setPurchases(r2(sr.getPurchases()));
                sr.setReturns(r2(sr.getReturns())); sr.setPayments(r2(sr.getPayments()));
                sr.setClosingBalance(r2(sr.getClosingBalance())); sr.setOverdue(r2(sr.getOverdue()));
                sr.setExpiredStockValue(r2(sr.getExpiredStockValue())); sr.setNearExpiryStockValue(r2(sr.getNearExpiryStockValue()));
            }
            for (int i = 0; i < out.size(); i += 1000) mongo.insert(out.subList(i, Math.min(i + 1000, out.size())), AuditException.class);
            for (int i = 0; i < stock.size(); i += 1000) mongo.insert(stock.subList(i, Math.min(i + 1000, stock.size())), AuditStockLine.class);

            BigDecimal gross = salesExGst.subtract(cogs);
            double margin = salesExGst.signum() == 0 ? 0 : gross.multiply(BigDecimal.valueOf(100)).divide(salesExGst, 1, RoundingMode.HALF_UP).doubleValue();
            AuditRun.Summary summary = AuditRun.Summary.builder().totalPurchase(r2(purchaseTotal)).purchaseReturns(r2(purchaseReturnTotal))
                    .totalSales(r2(salesTotal)).salesExGst(r2(salesExGst)).salesReturns(r2(salesReturnTotal))
                    .costOfGoodsSold(r2(cogs)).grossProfit(r2(gross)).grossMarginPercent(margin)
                    .purchaseInvoices(purchaseInvoices).salesBills(salesBills).cancelledBills(cancelledBills)
                    .stockVarianceQty(stockVarianceQty).stockVarianceValue(r2(stockVarianceValue))
                    .openingStockValue(r2(openingValue)).closingStockValue(r2(closingValue))
                    .high(high).medium(medium).low(low).exceptions(out.size())
                    .physicalCountUsed(physicalUsed).physicalCountDate(physicalDate).build();
            List<AuditRun.SupplierRow> sRows = new ArrayList<>(supplierRows.values());
            sRows.removeIf(s -> s.getInvoices() == 0 && s.getPurchases().signum() == 0 && s.getOpeningBalance().signum() == 0
                    && s.getReturns().signum() == 0 && s.getPayments().signum() == 0 && s.getExceptions() == 0
                    && s.getExpiredStockValue().signum() == 0 && s.getNearExpiryStockValue().signum() == 0);
            sRows.sort(Comparator.comparing(AuditRun.SupplierRow::getPurchases).reversed());
            for (AuditRun.DayRow d : days.values()) {
                d.setSales(r2(d.getSales())); d.setCash(r2(d.getCash())); d.setUpi(r2(d.getUpi()));
                d.setCard(r2(d.getCard())); d.setCredit(r2(d.getCredit())); d.setOther(r2(d.getOther()));
                d.setSalesReturns(r2(d.getSalesReturns()));
                dayList.add(d);
            }
            AuditRun fresh = mongo.findById(run.getId(), AuditRun.class);
            if (fresh == null) return;
            List<String> warnings = fresh.getWarnings() == null ? new ArrayList<>() : fresh.getWarnings();
            fresh.setWarnings(warnings);
            fresh.setSummary(summary);
            fresh.setSuppliers(sRows);
            fresh.setDays(dayList);
            fresh.setTax(tax);
            fresh.setStatus("DRAFT");
            fresh.setProgress("Done");
            fresh.setError(null);
            fresh.setCompletedAt(LocalDateTime.now(InventoryService.IST));
            fresh.setSeenBy(new ArrayList<>());
            List<AuditRun.Trail> trail = fresh.getTrail() == null ? new ArrayList<>() : fresh.getTrail();
            trail.add(AuditRun.Trail.builder().at(fresh.getCompletedAt()).user("system").action("COMPLETED")
                    .note(out.size() + " exceptions (" + high + " high, " + medium + " medium, " + low + " low)").build());
            fresh.setTrail(trail);
            mongo.save(fresh);
        }
    }
}
