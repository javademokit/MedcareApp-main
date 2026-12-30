package com.zavetra.school.service;

import com.zavetra.school.model.FeeClaim;
import com.zavetra.school.model.Payment;
import com.zavetra.school.model.Student;
import com.zavetra.school.repo.Repos.FeeClaimRepository;
import com.zavetra.school.repo.Repos.PaymentRepository;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** UPI payments reported by students. Staff check each one against the bank before a receipt is made. */
@Service
public class ClaimService {
    private final FeeClaimRepository claims;
    private final PaymentRepository payments;
    private final FinanceService finance;
    private final AcademicService academics;
    private final LiveUpdates live;

    public ClaimService(FeeClaimRepository claims, PaymentRepository payments, FinanceService finance, AcademicService academics, LiveUpdates live) {
        this.claims = claims;
        this.payments = payments;
        this.finance = finance;
        this.academics = academics;
        this.live = live;
    }

    public static class Request {
        public long amount;
        public String reference;
        public String paidOn;
    }

    private static IllegalArgumentException bad(String m) { return new IllegalArgumentException(m); }

    private void changed() { live.changed("fees", null, 0, null, null); }

    public FeeClaim submit(Student s, Request r) {
        synchronized (AcademicService.LOCK) {
            if (FinanceService.blank(academics.settings().upiId)) throw bad("Online payment is not set up yet. Please pay at the school office.");
            if (r.amount <= 0) throw bad("Enter the amount you paid.");
            String ref = r.reference == null ? "" : r.reference.replaceAll("\\s", "");
            if (!ref.matches("\\d{12}")) throw bad("Enter the 12-digit UPI reference number (UTR) shown in your UPI app.");
            LocalDate on = FinanceService.date(r.paidOn, "the payment");
            if (on.isAfter(LocalDate.now())) throw bad("The payment date cannot be in the future.");
            if (claims.findByReference(ref).stream().anyMatch(c -> !FeeClaim.REJECTED.equals(c.status))) throw bad("This UPI reference number was already submitted.");
            notReceipted(ref);
            long waiting = 0;
            for (FeeClaim c : claims.findByStudentId(s.id)) if (FeeClaim.PENDING.equals(c.status)) waiting += c.amount;
            long left = finance.payable(s.id, on) - waiting;
            if (r.amount > left) throw bad(left <= 0 ? "Nothing more is due after the payments already waiting for approval." : "The amount is more than the Rs " + left + " still due.");
            FeeClaim c = new FeeClaim();
            c.id = UUID.randomUUID().toString();
            c.studentId = s.id;
            c.studentName = s.name;
            c.admissionNo = s.admissionNo;
            c.className = (s.className + " " + AcademicService.clean(s.section)).trim();
            c.amount = r.amount;
            c.reference = ref;
            c.paidOn = on.toString();
            c.createdAt = FinanceService.now();
            claims.save(c);
            changed();
            return c;
        }
    }

    /** One UPI transfer can pay for one receipt only, whichever student it was entered for. */
    private void notReceipted(String ref) {
        for (Payment p : payments.findByReference(ref))
            if (Payment.VALID.equals(p.status) && !Payment.REFUND.equals(p.kind)) throw bad("This UPI reference number is already used on a receipt.");
    }

    public List<FeeClaim> of(String studentId) { return newest(claims.findByStudentId(studentId)); }

    /** Waiting payments first, oldest at the top, then the latest 50 decided ones. */
    public List<FeeClaim> all() {
        List<FeeClaim> out = new ArrayList<>(claims.findByStatus(FeeClaim.PENDING));
        out.sort(Comparator.comparing(c -> c.createdAt));
        out.addAll(claims.findTop50ByStatusNotOrderByClosedAtDesc(FeeClaim.PENDING));
        return out;
    }

    private static List<FeeClaim> newest(List<FeeClaim> list) {
        List<FeeClaim> out = new ArrayList<>(list);
        out.sort(Comparator.comparing((FeeClaim c) -> c.createdAt).reversed());
        return out;
    }

    public boolean waiting(String studentId) { return of(studentId).stream().anyMatch(c -> FeeClaim.PENDING.equals(c.status)); }

    private FeeClaim pending(String id) {
        FeeClaim c = claims.findById(id).orElseThrow(() -> bad("Payment not found."));
        if (!FeeClaim.PENDING.equals(c.status)) throw bad("This payment is already " + (FeeClaim.APPROVED.equals(c.status) ? "approved." : "rejected."));
        return c;
    }

    /** Makes the receipt. The receipt id comes from the claim, so a retry after a failure cannot make a second one. */
    public FeeClaim approve(String id) {
        synchronized (AcademicService.LOCK) {
            FeeClaim c = pending(id);
            String receiptId = "claim-" + c.id;
            if (!payments.existsById(receiptId)) notReceipted(c.reference);
            FinanceService.PaymentRequest r = new FinanceService.PaymentRequest();
            r.requestId = receiptId;
            r.studentId = c.studentId;
            r.amount = c.amount;
            r.mode = "UPI";
            r.reference = c.reference;
            r.date = c.paidOn;
            r.note = "Paid online by the student";
            c.receiptId = finance.collect(r).id;
            c.status = FeeClaim.APPROVED;
            c.closedAt = FinanceService.now();
            claims.save(c);
            changed();
            return c;
        }
    }

    public FeeClaim reject(String id, String reason) {
        synchronized (AcademicService.LOCK) {
            FeeClaim c = pending(id);
            if (FinanceService.blank(reason)) throw bad("Enter the reason. The student will see it.");
            if (payments.existsById("claim-" + c.id)) throw bad("A receipt was already made for this payment. Approve it, then cancel the receipt if it is wrong.");
            c.status = FeeClaim.REJECTED;
            c.reason = reason.trim();
            c.closedAt = FinanceService.now();
            claims.save(c);
            changed();
            return c;
        }
    }
}
