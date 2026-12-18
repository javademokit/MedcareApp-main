package com.pharmacy.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.model.Batch;
import com.pharmacy.model.Grn;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.Sale;
import com.pharmacy.repo.Repos.MedicineRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

/** Read-only tax and audit figures taken from bills and supplier invoices. */
@Service
@RequiredArgsConstructor
public class TaxReportService {
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private final MongoTemplate mongo;
    private final MedicineRepository medicines;
    private final PharmacyProfileService profile;

    @Value("${pharmacy.state-code:29}") private String stateCode;

    public record RateRow(BigDecimal rate, BigDecimal taxable, BigDecimal cgst, BigDecimal sgst, BigDecimal igst) {}
    public record Gst3b(String from, String to, int invoices, int cancelled, List<RateRow> outward,
                        BigDecimal outTaxable, BigDecimal outCgst, BigDecimal outSgst, BigDecimal outIgst,
                        List<RateRow> itc, BigDecimal itcCgst, BigDecimal itcSgst, BigDecimal itcIgst,
                        BigDecimal payableCgst, BigDecimal payableSgst, BigDecimal payableIgst, int purchaseInvoices) {}
    public record Check(String level, String title, String detail, int count) {}
    public record ItrPack(int fyStart, String from, String to, BigDecimal turnover, BigDecimal cashTurnover,
                          BigDecimal cashSharePercent, BigDecimal purchases, BigDecimal closingStock,
                          BigDecimal salesGst, BigDecimal purchaseGst, int invoices, int purchaseInvoices,
                          boolean taxAuditLikely, String taxAuditNote,
                          BigDecimal presumptiveProfit, String presumptiveNote) {}

    private LocalDateTime start(LocalDate d) { return d.atStartOfDay(); }
    private LocalDateTime end(LocalDate d) { return d.plusDays(1).atStartOfDay(); }
    private static BigDecimal n(BigDecimal v) { return v == null ? ZERO : v; }
    static BigDecimal r2(BigDecimal v) { return n(v).setScale(2, RoundingMode.HALF_UP); }

    public List<Sale> sales(LocalDate from, LocalDate to, boolean includeCancelled) {
        var c = where("branchId").is(BranchContext.requireBranchId()).and("invoiceDate").gte(start(from)).lt(end(to));
        if (!includeCancelled) c = c.and("status").is("COMPLETED");
        return mongo.find(query(c).with(Sort.by("invoiceDate")), Sale.class);
    }

    public List<Grn> purchases(LocalDate from, LocalDate to) {
        return mongo.find(query(where("branchId").is(BranchContext.requireBranchId())
                .and("invoiceDate").gte(from).lte(to).and("status").ne("VOIDED")).with(Sort.by("invoiceDate")), Grn.class);
    }

    public Gst3b gst3b(LocalDate from, LocalDate to) {
        List<Sale> all = sales(from, to, true);
        Map<BigDecimal, BigDecimal[]> out = new TreeMap<>();
        int done = 0, cancelled = 0;
        for (Sale s : all) {
            if (!"COMPLETED".equals(s.getStatus())) { cancelled++; continue; }
            done++;
            for (Sale.Line l : s.getItems()) {
                BigDecimal[] a = out.computeIfAbsent(n(l.getGstPercent()).stripTrailingZeros(), k -> new BigDecimal[]{ZERO, ZERO, ZERO, ZERO});
                a[0] = a[0].add(n(l.getTaxable())); a[1] = a[1].add(n(l.getCgst()));
                a[2] = a[2].add(n(l.getSgst())); a[3] = a[3].add(n(l.getIgst()));
            }
        }
        List<RateRow> outward = rows(out);
        List<Grn> grns = purchases(from, to);
        Map<BigDecimal, BigDecimal[]> itc = new TreeMap<>();
        for (Grn g : grns) {
            boolean inter = n(g.getIgstAmount()).signum() > 0;
            for (Grn.Item it : g.getItems() == null ? List.<Grn.Item>of() : g.getItems()) {
                BigDecimal tax = n(it.getLineTaxAmount());
                BigDecimal[] a = itc.computeIfAbsent(n(it.getGstPercent()).stripTrailingZeros(), k -> new BigDecimal[]{ZERO, ZERO, ZERO, ZERO});
                a[0] = a[0].add(n(it.getLineTaxableAmount()));
                if (inter) a[3] = a[3].add(tax);
                else { BigDecimal half = tax.divide(BigDecimal.valueOf(2), 4, RoundingMode.HALF_UP); a[1] = a[1].add(half); a[2] = a[2].add(half); }
            }
        }
        List<RateRow> itcRows = rows(itc);
        BigDecimal oc = sum(outward, 1), os = sum(outward, 2), oi = sum(outward, 3);
        BigDecimal ic = sum(itcRows, 1), is = sum(itcRows, 2), ii = sum(itcRows, 3);
        return new Gst3b(from.toString(), to.toString(), done, cancelled, outward, sum(outward, 0), oc, os, oi,
                itcRows, ic, is, ii, r2(oc.subtract(ic)), r2(os.subtract(is)), r2(oi.subtract(ii)), grns.size());
    }

    private List<RateRow> rows(Map<BigDecimal, BigDecimal[]> m) {
        List<RateRow> list = new ArrayList<>();
        m.forEach((rate, a) -> list.add(new RateRow(rate, r2(a[0]), r2(a[1]), r2(a[2]), r2(a[3]))));
        return list;
    }

    private BigDecimal sum(List<RateRow> rows, int col) {
        BigDecimal t = ZERO;
        for (RateRow r : rows) t = t.add(switch (col) { case 0 -> r.taxable(); case 1 -> r.cgst(); case 2 -> r.sgst(); default -> r.igst(); });
        return r2(t);
    }

    /** GSTR-1 draft in the GST offline-tool JSON layout (B2C small, HSN summary, documents issued). */
    public Map<String, Object> gstr1(YearMonth month) {
        LocalDate from = month.atDay(1), to = month.atEndOfMonth();
        List<Sale> all = sales(from, to, true);
        String gstin = profile.get().gstin();
        String pos = gstin != null && gstin.length() >= 2 ? gstin.substring(0, 2) : stateCode;
        Map<String, BigDecimal[]> b2cs = new TreeMap<>();
        Map<String, List<Map<String, Object>>> b2b = new TreeMap<>();
        Map<String, Object[]> hsn = new TreeMap<>();
        String first = null, last = null; int total = 0, cancel = 0;
        for (Sale s : all) {
            total++; if (first == null) first = s.getInvoiceNo(); last = s.getInvoiceNo();
            if (!"COMPLETED".equals(s.getStatus())) { cancel++; continue; }
            boolean regBuyer = s.getCustomerGstin() != null && !s.getCustomerGstin().isBlank();
            if (regBuyer) {
                Map<String, BigDecimal[]> byRate = new TreeMap<>();
                BigDecimal invTotal = ZERO;
                for (Sale.Line l : s.getItems()) {
                    BigDecimal[] a = byRate.computeIfAbsent(n(l.getGstPercent()).stripTrailingZeros().toPlainString(), k -> new BigDecimal[]{ZERO, ZERO, ZERO, ZERO});
                    a[0] = a[0].add(n(l.getTaxable())); a[1] = a[1].add(n(l.getCgst())); a[2] = a[2].add(n(l.getSgst())); a[3] = a[3].add(n(l.getIgst()));
                    invTotal = invTotal.add(n(l.getTaxable())).add(n(l.getCgst())).add(n(l.getSgst())).add(n(l.getIgst()));
                }
                List<Map<String, Object>> itms = new ArrayList<>(); int k = 1;
                for (var e : byRate.entrySet()) {
                    Map<String, Object> det = new LinkedHashMap<>();
                    det.put("rt", new BigDecimal(e.getKey())); det.put("txval", r2(e.getValue()[0])); det.put("iamt", r2(e.getValue()[3]));
                    det.put("camt", r2(e.getValue()[1])); det.put("samt", r2(e.getValue()[2])); det.put("csamt", ZERO);
                    itms.add(Map.of("num", k++, "itm_det", det));
                }
                Map<String, Object> inv = new LinkedHashMap<>();
                inv.put("inum", s.getInvoiceNo()); inv.put("idt", s.getInvoiceDate().toLocalDate().format(java.time.format.DateTimeFormatter.ofPattern("dd-MM-yyyy")));
                inv.put("val", r2(invTotal)); inv.put("pos", s.getCustomerGstin().substring(0, 2)); inv.put("rchrg", "N"); inv.put("inv_typ", "R"); inv.put("itms", itms);
                b2b.computeIfAbsent(s.getCustomerGstin(), x -> new ArrayList<>()).add(inv);
            }
            for (Sale.Line l : s.getItems()) {
                String rt = n(l.getGstPercent()).stripTrailingZeros().toPlainString();
                if (!regBuyer) {
                String key = (s.isInterState() ? "INTER" : "INTRA") + "|" + rt;
                BigDecimal[] a = b2cs.computeIfAbsent(key, k -> new BigDecimal[]{ZERO, ZERO, ZERO, ZERO});
                a[0] = a[0].add(n(l.getTaxable())); a[1] = a[1].add(n(l.getCgst())); a[2] = a[2].add(n(l.getSgst())); a[3] = a[3].add(n(l.getIgst()));
                }
                String hk = (l.getHsn() == null ? "" : l.getHsn()) + "|" + rt;
                Object[] h = hsn.computeIfAbsent(hk, k -> new Object[]{l.getHsn(), n(l.getGstPercent()), 0, ZERO, ZERO, ZERO, ZERO});
                h[2] = (int) h[2] + l.getQty(); h[3] = ((BigDecimal) h[3]).add(n(l.getTaxable()));
                h[4] = ((BigDecimal) h[4]).add(n(l.getCgst())); h[5] = ((BigDecimal) h[5]).add(n(l.getSgst())); h[6] = ((BigDecimal) h[6]).add(n(l.getIgst()));
            }
        }
        List<Map<String, Object>> b2csList = new ArrayList<>();
        b2cs.forEach((k, a) -> {
            String[] p = k.split("\\|");
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("sply_ty", p[0]); row.put("rt", new BigDecimal(p[1])); row.put("typ", "OE"); row.put("pos", pos);
            row.put("txval", r2(a[0])); row.put("iamt", r2(a[3])); row.put("camt", r2(a[1])); row.put("samt", r2(a[2])); row.put("csamt", ZERO);
            b2csList.add(row);
        });
        List<Map<String, Object>> hsnList = new ArrayList<>(); int i = 1;
        for (Object[] h : hsn.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("num", i++); row.put("hsn_sc", h[0] == null ? "" : h[0]); row.put("uqc", "NOS"); row.put("qty", h[2]);
            row.put("rt", h[1]); row.put("txval", r2((BigDecimal) h[3])); row.put("iamt", r2((BigDecimal) h[6]));
            row.put("camt", r2((BigDecimal) h[4])); row.put("samt", r2((BigDecimal) h[5])); row.put("csamt", ZERO);
            hsnList.add(row);
        }
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("num", 1); doc.put("from", first == null ? "" : first); doc.put("to", last == null ? "" : last);
        doc.put("totnum", total); doc.put("cancel", cancel); doc.put("net_issue", total - cancel);
        Map<String, Object> docDet = new LinkedHashMap<>();
        docDet.put("doc_num", 1); docDet.put("docs", total == 0 ? List.of() : List.of(doc));
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("gstin", gstin == null ? "" : gstin);
        root.put("fp", String.format("%02d%d", month.getMonthValue(), month.getYear()));
        List<Map<String, Object>> b2bList = new ArrayList<>();
        b2b.forEach((ctin, invs) -> b2bList.add(Map.of("ctin", ctin, "inv", invs)));
        if (!b2bList.isEmpty()) root.put("b2b", b2bList);
        root.put("b2cs", b2csList);
        root.put("hsn", Map.of("data", hsnList));
        root.put("doc_issue", Map.of("doc_det", List.of(docDet)));
        return root;
    }

    /** GSTR-3B draft in the offline-tool JSON layout: table 3.1(a) outward supplies and table 4 eligible ITC. */
    public Map<String, Object> gstr3bJson(YearMonth month) {
        Gst3b g = gst3b(month.atDay(1), month.atEndOfMonth());
        String gstin = profile.get().gstin();
        Map<String, Object> osup = new LinkedHashMap<>();
        osup.put("txval", g.outTaxable()); osup.put("iamt", g.outIgst()); osup.put("camt", g.outCgst()); osup.put("samt", g.outSgst()); osup.put("csamt", ZERO);
        Map<String, Object> itc = new LinkedHashMap<>();
        itc.put("ty", "OTH"); itc.put("iamt", g.itcIgst()); itc.put("camt", g.itcCgst()); itc.put("samt", g.itcSgst()); itc.put("csamt", ZERO);
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("gstin", gstin == null ? "" : gstin);
        root.put("ret_period", String.format("%02d%d", month.getMonthValue(), month.getYear()));
        root.put("sup_details", Map.of("osup_det", osup));
        root.put("itc_elg", Map.of("itc_avl", List.of(itc)));
        return root;
    }

    public BigDecimal closingStockValue() {
        String branchId = BranchContext.requireBranchId();
        Map<String, Medicine> meds = new HashMap<>();
        medicines.findAll().forEach(m -> meds.put(m.getId(), m));
        BigDecimal total = ZERO;
        for (Batch b : mongo.find(query(where("branchId").is(branchId).and("qtyAvailable").gt(0)), Batch.class)) {
            Medicine m = meds.get(b.getMedicineId());
            int upp = m == null || m.getUnitsPerPack() < 1 ? 1 : m.getUnitsPerPack();
            BigDecimal unitCost = b.getEffectiveUnitCost() != null && b.getEffectiveUnitCost().signum() > 0
                    ? b.getEffectiveUnitCost()
                    : n(b.getPurchaseRate()).divide(BigDecimal.valueOf(upp), 6, RoundingMode.HALF_UP);
            total = total.add(unitCost.multiply(BigDecimal.valueOf(b.getQtyAvailable())));
        }
        return r2(total);
    }

    public ItrPack itr(int fyStart) {
        LocalDate from = LocalDate.of(fyStart, 4, 1), to = LocalDate.of(fyStart + 1, 3, 31);
        BigDecimal turnover = ZERO, cash = ZERO, salesGst = ZERO; int inv = 0;
        for (Sale s : sales(from, to, false)) {
            inv++;
            BigDecimal t = ZERO;
            for (Sale.Line l : s.getItems()) { t = t.add(n(l.getTaxable())); salesGst = salesGst.add(n(l.getCgst())).add(n(l.getSgst())).add(n(l.getIgst())); }
            turnover = turnover.add(t);
            if ("CASH".equalsIgnoreCase(s.getPaymentMode())) cash = cash.add(t);
        }
        BigDecimal purchases = ZERO, purchaseGst = ZERO; List<Grn> grns = purchases(from, to);
        for (Grn g : grns) {
            purchases = purchases.add(n(g.getSubtotal()).subtract(n(g.getDiscountAmount())));
            purchaseGst = purchaseGst.add(n(g.getCgstAmount())).add(n(g.getSgstAmount())).add(n(g.getIgstAmount()));
        }
        BigDecimal share = turnover.signum() == 0 ? ZERO : cash.multiply(BigDecimal.valueOf(100)).divide(turnover, 2, RoundingMode.HALF_UP);
        BigDecimal oneCrore = new BigDecimal("10000000"), tenCrore = new BigDecimal("100000000");
        boolean audit = turnover.compareTo(oneCrore) > 0 && (turnover.compareTo(tenCrore) > 0 || share.compareTo(BigDecimal.valueOf(5)) > 0);
        String note = turnover.compareTo(oneCrore) <= 0
                ? "Turnover is within Rs.1 crore, so a tax audit under section 44AB is normally not needed."
                : audit ? "Turnover is above the tax-audit limit for this cash share. Your CA will need Form 3CA/3CB and 3CD by 30 September."
                : "Turnover is above Rs.1 crore but cash receipts are 5% or less, so the Rs.10 crore limit applies. Confirm with your CA.";
        BigDecimal twoCr = new BigDecimal("20000000"), threeCr = new BigDecimal("30000000");
        boolean p44ad = turnover.compareTo(twoCr) <= 0 || (turnover.compareTo(threeCr) <= 0 && share.compareTo(BigDecimal.valueOf(5)) <= 0);
        BigDecimal digital = turnover.subtract(cash);
        BigDecimal presumptive = p44ad ? r2(cash.multiply(new BigDecimal("0.08")).add(digital.multiply(new BigDecimal("0.06")))) : ZERO;
        String presumptiveNote = p44ad
                ? "Option under section 44AD: deemed profit is 8% of cash sales and 6% of bank/UPI/card sales, with no books audit. Your CA decides if this suits you."
                : "Section 44AD is not available at this turnover. Full books of account are needed.";
        return new ItrPack(fyStart, from.toString(), to.toString(), r2(turnover), r2(cash), share, r2(purchases),
                closingStockValue(), r2(salesGst), r2(purchaseGst), inv, grns.size(), audit, note, presumptive, presumptiveNote);
    }

    private String stateCodeOf(String gstin) { return gstin != null && gstin.length() >= 2 ? gstin.substring(0, 2) : stateCode; }

    public List<Check> checks(LocalDate from, LocalDate to) {
        List<Check> out = new ArrayList<>();
        var p = profile.get();
        if (p.gstin() == null || p.gstin().isBlank()) out.add(new Check("error", "Pharmacy GSTIN is missing", "Add it in the pharmacy profile. Returns cannot be prepared without it.", 1));
        if (p.drugLicenceNo() == null || p.drugLicenceNo().isBlank()) out.add(new Check("warn", "Drug licence number is missing", "Add it in the pharmacy profile; it is printed on invoices and needed by the drug inspector.", 1));
        int noHsn = 0, h1NoDoctor = 0, interState = 0, pointsDiscount = 0;
        for (Sale s : sales(from, to, false)) {
            for (Sale.Line l : s.getItems()) {
                if (l.getHsn() == null || l.getHsn().isBlank()) noHsn++;
                if (("H1".equals(l.getSchedule()) || "X".equals(l.getSchedule()) || "NDPS".equals(l.getSchedule()))
                        && (s.getDoctorName() == null || s.getDoctorName().isBlank())) h1NoDoctor++;
            }
            if (s.isInterState()) interState++;
            if (s.getPointsDiscount() != null && s.getPointsDiscount().signum() > 0) pointsDiscount++;
        }
        if (noHsn > 0) out.add(new Check("error", "Bill lines without an HSN code", "GSTR-1 needs an HSN for every item. Add HSN codes to these medicines.", noHsn));
        if (h1NoDoctor > 0) out.add(new Check("error", "Schedule H1/X/NDPS sales without a doctor name", "The register needs the prescribing doctor for each sale.", h1NoDoctor));
        if (interState > 0) out.add(new Check("warn", "Inter-state sales to unregistered customers", "Their place of supply is not recorded. GSTR-1 uses your own state; check them if any bill is above Rs.2.5 lakh.", interState));
        int b2bMismatch = 0;
        for (Sale s : sales(from, to, false)) {
            String g = s.getCustomerGstin();
            if (g != null && g.length() >= 2 && !s.isInterState() != g.startsWith(stateCodeOf(p.gstin()))) b2bMismatch++;
        }
        if (b2bMismatch > 0) out.add(new Check("error", "Registered-buyer bills where inter-state is set wrongly", "The buyer's GSTIN state and the CGST/SGST or IGST split do not agree. Cancel and re-bill these.", b2bMismatch));
        if (pointsDiscount > 0) out.add(new Check("warn", "Bills with a reward-points discount", "Tax on these bills is worked out before the points discount. Ask your CA how to treat it.", pointsDiscount));
        int noGstin = 0;
        for (Grn g : purchases(from, to)) if (g.getSupplierGstin() == null || g.getSupplierGstin().isBlank()) noGstin++;
        if (noGstin > 0) out.add(new Check("error", "Supplier invoices without supplier GSTIN", "Input tax credit cannot be claimed or matched with GSTR-2B without it.", noGstin));
        long expired = mongo.count(query(where("branchId").is(BranchContext.requireBranchId()).and("qtyAvailable").gt(0)
                .and("expiryDate").lt(LocalDate.now(InventoryService.IST))), Batch.class);
        if (expired > 0) out.add(new Check("warn", "Expired stock still on the shelf", "Remove it from sale and record the write-off before the year-end stock count.", (int) expired));
        if (out.isEmpty()) out.add(new Check("ok", "No problems found", "The data for this period looks ready to file.", 0));
        return out;
    }
}
