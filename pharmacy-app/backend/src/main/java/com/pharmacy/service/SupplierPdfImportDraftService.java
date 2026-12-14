package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Grn;
import com.pharmacy.model.SupplierPdfImportDraft;
import com.pharmacy.web.Dto.SupplierPdfDraftFile;
import com.pharmacy.web.Dto.SupplierPdfDraftResponse;
import com.pharmacy.web.Dto.SupplierPdfDraftSummary;
import com.pharmacy.web.Dto.SupplierPdfImportRequest;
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
        draft.setInvoice(invoice);
        LocalDateTime now = LocalDateTime.now(InventoryService.IST);
        draft.setCreatedAt(now);
        draft.setUpdatedAt(now);
        mongo.insert(draft);
        return response(draft, preview);
    }

    public SupplierPdfDraftResponse get(String id, String username) {
        SupplierPdfImportDraft draft = findOwned(id, username);
        return response(draft, imports.reviewDraft(draft.getSupplierId(), draft.getInvoice()));
    }

    public SupplierPdfDraftResponse update(String id, SupplierPdfInvoice invoice, String username) {
        SupplierPdfImportDraft draft = findOwned(id, username);
        SupplierPdfPreview preview = imports.reviewDraft(draft.getSupplierId(), invoice);
        draft.setInvoice(invoice);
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
                new SupplierPdfImportRequest(draft.getSupplierId(), draft.getInvoice()),
                draft.getPdfContent(), draft.getFileName());
        mongo.remove(draft);
        return imported;
    }

    private SupplierPdfDraftResponse response(SupplierPdfImportDraft draft, SupplierPdfPreview preview) {
        return new SupplierPdfDraftResponse(draft.getId(), draft.getSupplierId(), draft.getFileName(),
                preview, draft.getCreatedAt(), draft.getUpdatedAt());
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
