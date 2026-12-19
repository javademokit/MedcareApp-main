package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pharmacy.model.Supplier;
import com.pharmacy.common.ApiException;
import com.pharmacy.model.MedicineOrder;
import com.pharmacy.repo.Repos.MedicineOrderRepository;
import com.pharmacy.repo.Repos.SupplierRepository;
import com.pharmacy.web.Dto.MedicineOrderRequest;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayInputStream;
import java.util.Properties;
import java.util.List;
import java.util.Optional;
import org.mockito.ArgumentCaptor;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class MedicineOrderServiceTest {
    @Mock private MedicineOrderRepository orders;
    @Mock private SupplierRepository suppliers;
    @Mock private AuditService audit;
    @Mock private ObjectProvider<JavaMailSender> mailSenders;
    @Mock private PharmacyProfileService profile;
    @Mock private BranchService branches;
    @Mock private EmailSettingsService emailSettings;

    private MedicineOrderService service;

    @BeforeEach
    void setUp() {
        service = new MedicineOrderService(orders, suppliers, audit, mailSenders, profile, branches, emailSettings);
        BranchContextTestSupport.setBranch("branch-1");
    }

    @AfterEach
    void clearBranch() {
        BranchContextTestSupport.clear();
    }

    @Test
    void createStoresAnUnreviewedOrderForTheActiveBranch() {
        when(orders.save(any(MedicineOrder.class))).thenAnswer(call -> call.getArgument(0));
        MedicineOrderRequest request = new MedicineOrderRequest(
                "Paracetamol", "500 mg", 20, "strips", "URGENT", "Any brand");

        MedicineOrder result = service.create(request, "manager");

        assertEquals("branch-1", result.getBranchId());
        assertEquals("Paracetamol", result.getMedicineName());
        assertEquals(20, result.getQuantity());
        assertFalse(result.isReviewed());
        assertEquals("manager", result.getCreatedBy());
    }

    @Test
    void cannotDeleteAnOrderFromAnotherBranch() {
        MedicineOrder otherBranchOrder = MedicineOrder.builder()
                .id("order-2").branchId("branch-2").medicineName("Cetirizine").build();
        when(orders.findById("order-2")).thenReturn(Optional.of(otherBranchOrder));

        assertThrows(ApiException.class, () -> service.delete("order-2"));

        verify(orders, never()).delete(any(MedicineOrder.class));
    }

    @Test
    void excelExportContainsTheActiveBranchOrderItems() throws Exception {
        MedicineOrder order = MedicineOrder.builder()
                .id("order-1").branchId("branch-1").medicineName("Paracetamol")
                .strength("500 mg").quantity(20).unit("strips").priority("URGENT").reviewed(true).build();
        when(orders.findAllByBranchIdOrderByCreatedAtDesc("branch-1")).thenReturn(List.of(order));

        try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(service.export()))) {
            var sheet = workbook.getSheet("Medicine order");
            assertEquals("Medicine", sheet.getRow(0).getCell(1).getStringCellValue());
            assertEquals("Paracetamol", sheet.getRow(1).getCell(1).getStringCellValue());
            assertEquals(20, (int) sheet.getRow(1).getCell(3).getNumericCellValue());
        }
    }

    @Test
    void emailSendsWorkbookToSupplierEmailWhenSmtpIsConfigured() throws Exception {
        ReflectionTestUtils.setField(service, "mailHost", "smtp.example.com");
        ReflectionTestUtils.setField(service, "mailFrom", "pharmacy@example.com");
        ReflectionTestUtils.setField(service, "pharmacyName", "Test Pharmacy");
        JavaMailSender mail = org.mockito.Mockito.mock(JavaMailSender.class);
        when(mailSenders.getIfAvailable()).thenReturn(mail);
        when(mail.createMimeMessage()).thenReturn(new MimeMessage(Session.getInstance(new Properties())));
        when(suppliers.findById("supplier-1")).thenReturn(Optional.of(Supplier.builder()
                .id("supplier-1").name("Supplier").email("orders@supplier.example").active(true).build()));
        when(orders.findAllByBranchIdOrderByCreatedAtDesc("branch-1")).thenReturn(List.of(MedicineOrder.builder()
                .branchId("branch-1").medicineName("Paracetamol").quantity(20)
                .unit("strips").priority("NORMAL").build()));

        service.sendToSupplier("supplier-1", "Please supply these items.", "EXCEL");

        ArgumentCaptor<MimeMessage> message = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mail).send(message.capture());
        MimeMessage sent = message.getValue();
        assertEquals("orders@supplier.example", sent.getAllRecipients()[0].toString());
        assertEquals("pharmacy@example.com", sent.getFrom()[0].toString());
        var attachment = ((jakarta.mail.Multipart) sent.getContent()).getBodyPart(1);
        assertTrue(attachment.getFileName().startsWith("medicine-order-"));
        assertTrue(attachment.getFileName().endsWith(".xlsx"));
        try (var workbook = WorkbookFactory.create(attachment.getInputStream())) {
            assertEquals("Paracetamol", workbook.getSheet("Medicine order")
                    .getRow(1).getCell(1).getStringCellValue());
        }
    }

    @Test
    void refusesToEmailWhenSupplierExistsButSmtpIsNotConfigured() {
        assertThrows(ApiException.class, () -> service.sendToSupplier("supplier-1", "Please supply these items.", "EXCEL"));

        verify(suppliers, never()).findById("supplier-1");
    }
}
