package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Grn;
import com.pharmacy.model.SupplierPdfImportDraft;
import com.pharmacy.model.SupplierPdfImportDraft.Footer;
import com.pharmacy.model.SupplierPdfImportDraft.Line;
import com.pharmacy.web.Dto.SupplierPdfDraftFile;
import com.pharmacy.web.Dto.SupplierPdfDraftResponse;
import com.pharmacy.web.Dto.SupplierPdfDraftSummary;
import com.pharmacy.web.Dto.SupplierPdfImportRequest;
import com.pharmacy.web.Dto.SupplierPdfFooter;
import com.pharmacy.web.Dto.SupplierPdfLine;
import com.pharmacy.web.Dto.SupplierPdfInvoice;
import com.pharmacy.web.Dto.SupplierPdfPreview;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
public class SupplierPdfImportDraftService {
    private final MongoTemplate mongo;
    private final SupplierPdfImportService imports;

    public List<SupplierPdfDraftSummary> list(String username) {
        Query query = Query.query(ownedDrafts(username))
                .with(Sort.by(Sort.Direction.DESC, "updatedAt"));
        return mongo.find(query, SupplierPdfImportDraft.class).stream()
                .map(draft -> new SupplierPdfDraftSummary(draft.getId(), draft.getSupplierId(),
                        draft.getSupplierName(), draft.getInvoice() == null ? null : draft.getInvoice().invoiceNo(),
                        draft.getInvoice() == null ? null : draft.getInvoice().invoiceDate(),
                        draft.getUpdatedAt(), draft.getInvoice() == null || draft.getInvoice().lines() == null
                                ? 0 : draft.getInvoice().lines().size()))
                .toList();
    }

    public SupplierPdfDraftResponse save(String supplierId, SupplierPdfInvoice invoice,
                                         MultipartFile pdf, String username) {
        SupplierPdfPreview preview = imports.reviewDraft(supplierId, invoice);
        byte[] content = SupplierPdfImportService.originalPdfContent(pdf);
        SupplierPdfImportDraft draft = new SupplierPdfImportDraft();
        draft.setBranchId(BranchContext.requireBranchId());
        draft.setCreatedBy(username);
        draft.setSupplierId(supplierId);
        draft.setSupplierName(preview.supplierName());
        draft.setFileName(SupplierPdfImportService.originalPdfName(pdf, invoice.invoiceNo()));
        draft.setPdfContent(content);
        draft.setInvoice(toModel(invoice));
        LocalDateTime now = LocalDateTime.now(InventoryService.IST);
        draft.setCreatedAt(now);
        draft.setUpdatedAt(now);
        mongo.insert(draft);
        return response(draft, preview);
    }

    public SupplierPdfDraftResponse get(String id, String username) {
        SupplierPdfImportDraft draft = findOwned(id, username);
        return response(draft, imports.reviewDraft(draft.getSupplierId(), toDto(draft.getInvoice())));
    }

    public SupplierPdfDraftResponse update(String id, SupplierPdfInvoice invoice, String username) {
        SupplierPdfImportDraft draft = findOwned(id, username);
        SupplierPdfPreview preview = imports.reviewDraft(draft.getSupplierId(), invoice);
        draft.setInvoice(toModel(invoice));
        draft.setSupplierName(preview.supplierName());
        draft.setUpdatedAt(LocalDateTime.now(InventoryService.IST));
        mongo.save(draft);
        return response(draft, preview);
    }

    public SupplierPdfDraftFile file(String id, String username) {
        SupplierPdfImportDraft draft = findOwned(id, username);
        return new SupplierPdfDraftFile(draft.getFileName(), draft.getPdfContent());
    }

    public void delete(String id, String username) {
        mongo.remove(findOwned(id, username));
    }

    @Transactional
    public Grn importDraft(String id, String username) {
        SupplierPdfImportDraft draft = findOwned(id, username);
        Grn imported = imports.importReviewedStored(
                new SupplierPdfImportRequest(draft.getSupplierId(), toDto(draft.getInvoice())),
                draft.getPdfContent(), draft.getFileName());
        mongo.remove(draft);
        return imported;
    }

    private SupplierPdfDraftResponse response(SupplierPdfImportDraft draft, SupplierPdfPreview preview) {
        return new SupplierPdfDraftResponse(draft.getId(), draft.getSupplierId(), draft.getFileName(),
                preview, draft.getCreatedAt(), draft.getUpdatedAt());
    }

    private SupplierPdfImportDraft.Invoice toModel(SupplierPdfInvoice invoice) {
        if (invoice == null) return null;
        List<Line> lines = invoice.lines() == null ? null : invoice.lines().stream()
                .map(line -> new Line(line.lineNumber(), line.rackCode(), line.mfrCode(), line.qty(), line.freeQty(),
                        line.supplierItemName(), line.oldMrp(), line.pack(), line.batchNo(), line.expiryDate(),
                        line.mrp(), line.hsnCode(), line.saleRate(), line.schemePercent(), line.discountPercent(),
                        line.gstPercent(), line.gstAmount(), line.lineTotal(), line.medicineId(),
                        line.fieldConfidence(), line.lowConfidenceFields()))
                .toList();
        SupplierPdfFooter sourceFooter = invoice.footer();
        Footer footer = sourceFooter == null ? null : new Footer(sourceFooter.goodsValue(),
                sourceFooter.discountValue(), sourceFooter.gstValue(), sourceFooter.rounding(),
                sourceFooter.invoiceAmount(), sourceFooter.totalQty(), sourceFooter.totalFreeQty(),
                sourceFooter.schemeValue(), sourceFooter.tcsAmount(), sourceFooter.adjustmentValue(),
                sourceFooter.debitNoteValue());
        return new SupplierPdfImportDraft.Invoice(invoice.invoiceNo(), invoice.invoiceDate(), invoice.dueDate(),
                invoice.customerCode(), invoice.supplierGstin(), invoice.supplierName(),
                invoice.supplierDrugLicenceNo(), invoice.supplierPhone(), invoice.supplierEmail(),
                invoice.supplierAddress(), lines, footer, invoice.ocrWarnings(), invoice.reviewConfirmed(),
                invoice.representativeCode(), invoice.representativeName(), invoice.salesmanMobile(),
                invoice.edOrderNo());
    }

    private SupplierPdfInvoice toDto(SupplierPdfImportDraft.Invoice invoice) {
        if (invoice == null) return null;
        List<SupplierPdfLine> lines = invoice.lines() == null ? null : invoice.lines().stream()
                .map(line -> new SupplierPdfLine(line.lineNumber(), line.rackCode(), line.mfrCode(), line.qty(),
                        line.freeQty(), line.supplierItemName(), line.oldMrp(), line.pack(), line.batchNo(),
                        line.expiryDate(), line.mrp(), line.hsnCode(), line.saleRate(), line.schemePercent(),
                        line.discountPercent(), line.gstPercent(), line.gstAmount(), line.lineTotal(),
                        line.medicineId(), line.fieldConfidence(), line.lowConfidenceFields()))
                .toList();
        Footer sourceFooter = invoice.footer();
        SupplierPdfFooter footer = sourceFooter == null ? null : new SupplierPdfFooter(sourceFooter.goodsValue(),
                sourceFooter.discountValue(), sourceFooter.gstValue(), sourceFooter.rounding(),
                sourceFooter.invoiceAmount(), sourceFooter.totalQty(), sourceFooter.totalFreeQty(),
                sourceFooter.schemeValue(), sourceFooter.tcsAmount(), sourceFooter.adjustmentValue(),
                sourceFooter.debitNoteValue());
        return new SupplierPdfInvoice(invoice.invoiceNo(), invoice.invoiceDate(), invoice.dueDate(),
                invoice.customerCode(), invoice.supplierGstin(), invoice.supplierName(),
                invoice.supplierDrugLicenceNo(), invoice.supplierPhone(), invoice.supplierEmail(),
                invoice.supplierAddress(), lines, footer, invoice.ocrWarnings(), invoice.reviewConfirmed(),
                invoice.representativeCode(), invoice.representativeName(), invoice.salesmanMobile(),
                invoice.edOrderNo());
    }

    private SupplierPdfImportDraft findOwned(String id, String username) {
        SupplierPdfImportDraft draft = mongo.findOne(
                Query.query(ownedDrafts(username).and("id").is(id)), SupplierPdfImportDraft.class);
        if (draft == null) throw ApiException.notFound("Supplier invoice draft not found.");
        return draft;
    }

    private Criteria ownedDrafts(String username) {
        return Criteria.where("branchId").is(BranchContext.requireBranchId())
                .and("createdBy").is(username);
    }
}
