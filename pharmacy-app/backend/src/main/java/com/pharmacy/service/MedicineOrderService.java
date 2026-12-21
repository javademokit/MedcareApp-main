package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.MedicineOrder;
import com.pharmacy.model.Supplier;
import com.pharmacy.repo.Repos.MedicineOrderRepository;
import com.pharmacy.repo.Repos.SupplierRepository;
import com.pharmacy.web.Dto.MedicineOrderRequest;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
public class MedicineOrderService {
    private static final Logger log = LoggerFactory.getLogger(MedicineOrderService.class);
    private static final List<String> UNITS = List.of("strips", "boxes", "bottles", "vials", "tubes", "pieces");
    private static final List<String> PRIORITIES = List.of("NORMAL", "URGENT");
    private static final List<String> EXPORT_HEADERS = List.of(
            "#", "Medicine", "Strength / pack", "Quantity", "Unit", "Priority", "Note");

    private final MedicineOrderRepository orders;
    private final SupplierRepository suppliers;
    private final AuditService audit;
    private final ObjectProvider<JavaMailSender> mailSenders;
    private final PharmacyProfileService profile;
    private final BranchService branches;
    private final EmailSettingsService emailSettings;

    @Value("${spring.mail.host:}")
    private String mailHost;

    @Value("${spring.mail.username:}")
    private String mailFrom;

    @Value("${pharmacy.name:PharmaOne 360}")
    private String pharmacyName;

    public List<MedicineOrder> list() {
        return orders.findAllByBranchIdOrderByCreatedAtDesc(BranchContext.requireBranchId());
    }

    public MedicineOrder create(MedicineOrderRequest request, String username) {
        validate(request);
        LocalDateTime now = LocalDateTime.now(InventoryService.IST);
        String branchId = BranchContext.requireBranchId();
        MedicineOrder order = MedicineOrder.builder()
                .branchId(branchId)
                .medicineName(request.medicineName().trim())
                .strength(trimToNull(request.strength()))
                .quantity(request.quantity())
                .unit(request.unit())
                .priority(request.priority())
                .note(trimToNull(request.note()))
                .reviewed(false)
                .createdBy(username)
                .createdAt(now)
                .updatedBy(username)
                .updatedAt(now)
                .build();
        MedicineOrder saved = orders.save(order);
        audit.log("MEDICINE_ORDER_CREATE", "MedicineOrder", saved.getId(), saved.getMedicineName());
        return saved;
    }

    public MedicineOrder update(String id, MedicineOrderRequest request, String username) {
        validate(request);
        MedicineOrder order = getInBranch(id);
        order.setMedicineName(request.medicineName().trim());
        order.setStrength(trimToNull(request.strength()));
        order.setQuantity(request.quantity());
        order.setUnit(request.unit());
        order.setPriority(request.priority());
        order.setNote(trimToNull(request.note()));
        touch(order, username);
        MedicineOrder saved = orders.save(order);
        audit.log("MEDICINE_ORDER_UPDATE", "MedicineOrder", saved.getId(), saved.getMedicineName());
        return saved;
    }

    public MedicineOrder setReviewed(String id, boolean reviewed, String username) {
        MedicineOrder order = getInBranch(id);
        order.setReviewed(reviewed);
        touch(order, username);
        MedicineOrder saved = orders.save(order);
        audit.log("MEDICINE_ORDER_REVIEW", "MedicineOrder", saved.getId(),
                saved.getMedicineName() + ": " + reviewed);
        return saved;
    }

    public void delete(String id) {
        MedicineOrder order = getInBranch(id);
        orders.delete(order);
        audit.log("MEDICINE_ORDER_DELETE", "MedicineOrder", order.getId(), order.getMedicineName());
    }

    public byte[] export() {
        List<MedicineOrder> currentOrders = list();
        if (currentOrders.isEmpty()) throw ApiException.bad("Add at least one item before downloading an order.");
        return buildExcel(currentOrders);
    }

    public byte[] exportPdf(String supplierId) {
        List<MedicineOrder> currentOrders = list();
        if (currentOrders.isEmpty()) throw ApiException.bad("Add at least one item before downloading an order.");
        Supplier supplier = supplierId == null || supplierId.isBlank() ? null : suppliers.findById(supplierId).orElse(null);
        return buildPdf(currentOrders, supplier, null);
    }

    private byte[] buildPdf(List<MedicineOrder> items, Supplier supplier, String note) {
        LocalDate today = LocalDate.now(InventoryService.IST);
        var p = profile.get();
        var b = branches.getCurrent();
        String name = p.pharmacyName() == null || p.pharmacyName().isBlank() ? pharmacyName : p.pharmacyName();
        String poNo = "PO-" + today.format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE) + "-"
                + String.format("%02d%02d", LocalDateTime.now(InventoryService.IST).getHour(), LocalDateTime.now(InventoryService.IST).getMinute());
        return MedicineOrderPdf.build(poNo, today,
                new MedicineOrderPdf.Party(name, p.pharmacyAddress(), p.gstin(), p.drugLicenceNo(), null, b.email()),
                supplier, items, note);
    }

    public void sendToSupplier(String supplierId, String message, String format) {
        send(supplierId, this::list, message, format);
    }

    /** PDF purchase order for any list of order lines (used by the Supplier Sell Catalog page). */
    public byte[] exportItemsPdf(String supplierId, List<MedicineOrder> items, String note) {
        if (items == null || items.isEmpty()) throw ApiException.bad("Add at least one item before downloading an order.");
        Supplier supplier = supplierId == null || supplierId.isBlank() ? null : suppliers.findById(supplierId).orElse(null);
        return buildPdf(items, supplier, note);
    }

    /** Emails the given order lines to the supplier as PDF and/or Excel. Same rules as the Supplier Order page. */
    public void sendItemsToSupplier(String supplierId, List<MedicineOrder> items, String message, String format) {
        send(supplierId, () -> items, message, format);
    }

    /** Checks run in the same order as before: SMTP, supplier, then the order lines. */
    private void send(String supplierId, java.util.function.Supplier<List<MedicineOrder>> lines, String message, String format) {
        JavaMailSender mail = emailSettings.sender();
        String fromAddr = emailSettings.fromAddress();
        String fromName = emailSettings.fromName();
        if (mail == null) {
            mail = mailSenders.getIfAvailable();
            fromAddr = mailFrom; fromName = null;
            if (mail == null || !StringUtils.hasText(mailHost) || !StringUtils.hasText(mailFrom))
                throw ApiException.bad("Email is not set up yet. An admin can add the Gmail details in Settings, under the Email tab.");
        }
        Supplier supplier = suppliers.findById(supplierId)
                .orElseThrow(() -> ApiException.notFound("Supplier not found."));
        if (Boolean.FALSE.equals(supplier.getActive()))
            throw ApiException.bad("This supplier is inactive.");
        if (supplier.getEmail() == null || supplier.getEmail().isBlank())
            throw ApiException.bad("This supplier has no email address. Add one on the Suppliers page.");

        List<MedicineOrder> currentOrders = lines.get();
        if (currentOrders == null || currentOrders.isEmpty()) throw ApiException.bad("Add at least one item before emailing an order.");
        String fmt = format == null ? "BOTH" : format.trim().toUpperCase();
        if (!List.of("PDF", "EXCEL", "BOTH").contains(fmt)) throw ApiException.bad("Choose PDF, Excel or both.");
        byte[] excel = "PDF".equals(fmt) ? null : buildExcel(currentOrders);
        byte[] pdf = "EXCEL".equals(fmt) ? null : buildPdf(currentOrders, supplier, message);
        LocalDate today = LocalDate.now(InventoryService.IST);
        try {
            MimeMessage email = mail.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(email, true, "UTF-8");
            if (StringUtils.hasText(fromName)) helper.setFrom(fromAddr, fromName); else helper.setFrom(fromAddr);
            helper.setTo(supplier.getEmail());
            helper.setSubject("Purchase order from " + pharmacyName + " - " + today);
            helper.setText(message == null || message.isBlank()
                    ? "Please find the medicine order attached." : message, false);
            if (pdf != null) helper.addAttachment("purchase-order-" + today + ".pdf", new ByteArrayResource(pdf));
            if (excel != null) helper.addAttachment("medicine-order-" + today + ".xlsx", new ByteArrayResource(excel));
            mail.send(email);
        } catch (MessagingException | MailException | java.io.UnsupportedEncodingException e) {
            log.error("Failed to email medicine order to supplier {}", supplier.getId(), e);
            throw new ApiException(org.springframework.http.HttpStatus.BAD_GATEWAY,
                    "Could not email the order. Check SMTP settings and try again.");
        }
        audit.log("MEDICINE_ORDER_EMAIL", "Supplier", supplier.getId(),
                "Medicine order emailed to " + supplier.getEmail());
    }

    private MedicineOrder getInBranch(String id) {
        String branchId = BranchContext.requireBranchId();
        return orders.findById(id).filter(order -> branchId.equals(order.getBranchId()))
                .orElseThrow(() -> ApiException.notFound("Medicine order item not found."));
    }

    private byte[] buildExcel(List<MedicineOrder> items) {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("Medicine order");
            CellStyle headerStyle = workbook.createCellStyle();
            var font = workbook.createFont();
            font.setBold(true);
            headerStyle.setFont(font);
            headerStyle.setFillForegroundColor(IndexedColors.LIGHT_GREEN.getIndex());
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);

            Row header = sheet.createRow(0);
            for (int column = 0; column < EXPORT_HEADERS.size(); column++) {
                var cell = header.createCell(column);
                cell.setCellValue(EXPORT_HEADERS.get(column));
                cell.setCellStyle(headerStyle);
            }
            for (int index = 0; index < items.size(); index++) {
                MedicineOrder item = items.get(index);
                Row row = sheet.createRow(index + 1);
                row.createCell(0).setCellValue(index + 1);
                row.createCell(1).setCellValue(item.getMedicineName());
                row.createCell(2).setCellValue(item.getStrength() == null ? "" : item.getStrength());
                row.createCell(3).setCellValue(item.getQuantity());
                row.createCell(4).setCellValue(item.getUnit());
                row.createCell(5).setCellValue(item.getPriority());
                row.createCell(6).setCellValue(item.getNote() == null ? "" : item.getNote());
            }
            for (int column = 0; column < EXPORT_HEADERS.size(); column++) sheet.autoSizeColumn(column);
            workbook.write(output);
            return output.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not create the medicine order workbook.", e);
        }
    }

    private static void validate(MedicineOrderRequest request) {
        if (request == null || request.medicineName() == null || request.medicineName().isBlank())
            throw ApiException.bad("Enter a medicine name.");
        if (request.quantity() == null || request.quantity() < 1 || request.quantity() > 100_000)
            throw ApiException.bad("Quantity must be between 1 and 100000.");
        if (!UNITS.contains(request.unit())) throw ApiException.bad("Choose a valid order unit.");
        if (!PRIORITIES.contains(request.priority())) throw ApiException.bad("Choose a valid priority.");
    }

    private static void touch(MedicineOrder order, String username) {
        order.setUpdatedBy(username);
        order.setUpdatedAt(LocalDateTime.now(InventoryService.IST));
    }

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) return null;
        return value.trim();
    }
}
