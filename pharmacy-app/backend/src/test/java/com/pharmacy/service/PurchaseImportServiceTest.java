package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Grn;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.Supplier;
import com.pharmacy.repo.Repos.GrnRepository;
import com.pharmacy.repo.Repos.MedicineRepository;
import com.pharmacy.repo.Repos.SupplierRepository;
import com.pharmacy.web.Dto.GrnItemReq;
import com.pharmacy.web.Dto.GrnRequest;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.mock.web.MockMultipartFile;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PurchaseImportServiceTest {
    private static final String[] HEADERS = {
            "Medicine Name", "Batch No", "Mfg Date", "Expiry Date", "Packs", "Free Packs",
            "Purchase Rate/Pack", "MRP/Pack"
    };

    @Mock private SupplierRepository suppliers;
    @Mock private MedicineRepository medicines;
    @Mock private GrnRepository grns;
    @Mock private PurchaseService purchases;

    @Test
    void parsesStockRowsIntoPurchaseItems() throws IOException {
        Medicine medicine = Medicine.builder().id("medicine-1").brandName("Example Brand")
                .genericName("Example Salt").unitsPerPack(10).active(true).build();
        LocalDate expiry = LocalDate.now().plusYears(2);
        MockMultipartFile file = workbook(row("Example Brand", "b-101", "", expiry.toString(),
                "5", "1", "12.50", "20.00"));

        List<GrnItemReq> items = PurchaseImportService.parseStockWorkbook(file, List.of(medicine));

        assertEquals(1, items.size());
        GrnItemReq item = items.get(0);
        assertEquals("medicine-1", item.medicineId());
        assertEquals("B-101", item.batchNo());
        assertEquals(expiry, item.expiryDate());
        assertEquals(5, item.packs());
        assertEquals(1, item.freePacks());
        assertEquals(new BigDecimal("12.50"), item.rate());
        assertEquals(new BigDecimal("20.00"), item.mrp());
    }

    @Test
    void rejectsWholeWorkbookWhenAnyMedicineIsUnknown() throws IOException {
        Medicine medicine = Medicine.builder().id("medicine-1").brandName("Example Brand")
                .unitsPerPack(10).active(true).build();
        MockMultipartFile file = workbook(
                row("Example Brand", "b-101", "", LocalDate.now().plusYears(2).toString(), "5", "0", "12", "20"),
                row("Not In Catalogue", "b-102", "", LocalDate.now().plusYears(2).toString(), "2", "0", "8", "12"));

        assertThrows(ApiException.class, () -> PurchaseImportService.parseStockWorkbook(file, List.of(medicine)));
    }

    @Test
    void stockTemplateIncludesBatchAndInvoiceInstructions() throws IOException {
        var service = new PurchaseImportService(suppliers, medicines, grns, purchases);
        try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(service.stockImportTemplate()))) {
            assertEquals("Medicine Name", workbook.getSheet("Stock").getRow(0).getCell(0).getStringCellValue());
            assertEquals("MRP/Pack", workbook.getSheet("Stock").getRow(0).getCell(7).getStringCellValue());
            assertEquals("Instructions", workbook.getSheetName(1));
        }
    }

    @Test
    void importsWorkbookForSelectedSupplierThroughGrnFlow() throws IOException {
        LocalDate expiry = LocalDate.now().plusYears(2);
        Supplier supplier = Supplier.builder().id("supplier-1").name("Example Supplier").build();
        Medicine medicine = Medicine.builder().id("medicine-1").brandName("Example Brand")
                .unitsPerPack(10).active(true).build();
        Grn expected = Grn.builder().supplierInvoiceNo("INV-100").build();
        when(suppliers.findById("supplier-1")).thenReturn(Optional.of(supplier));
        when(grns.existsBySupplierIdAndSupplierInvoiceNo("supplier-1", "INV-100")).thenReturn(false);
        when(medicines.findAll()).thenReturn(List.of(medicine));
        when(purchases.createGrn(any(GrnRequest.class))).thenReturn(expected);
        var service = new PurchaseImportService(suppliers, medicines, grns, purchases);
        var file = workbook(row("Example Brand", "b-101", "", expiry.toString(), "5", "0", "12", "20"));
        LocalDate invoiceDate = LocalDate.now();

        Grn result = service.importStock("supplier-1", " INV-100 ", invoiceDate, file);

        assertEquals(expected, result);
        ArgumentCaptor<GrnRequest> request = ArgumentCaptor.forClass(GrnRequest.class);
        verify(purchases).createGrn(request.capture());
        assertEquals("supplier-1", request.getValue().supplierId());
        assertEquals("INV-100", request.getValue().supplierInvoiceNo());
        assertEquals(invoiceDate, request.getValue().invoiceDate());
        assertEquals("medicine-1", request.getValue().items().get(0).medicineId());
    }

    @Test
    void doesNotCallGrnFlowWhenWorkbookContainsUnknownMedicine() throws IOException {
        Supplier supplier = Supplier.builder().id("supplier-1").name("Example Supplier").build();
        Medicine medicine = Medicine.builder().id("medicine-1").brandName("Example Brand")
                .unitsPerPack(10).active(true).build();
        when(suppliers.findById("supplier-1")).thenReturn(Optional.of(supplier));
        when(grns.existsBySupplierIdAndSupplierInvoiceNo("supplier-1", "INV-100")).thenReturn(false);
        when(medicines.findAll()).thenReturn(List.of(medicine));
        var service = new PurchaseImportService(suppliers, medicines, grns, purchases);
        var file = workbook(row("Unknown Brand", "b-101", "", LocalDate.now().plusYears(2).toString(),
                "5", "0", "12", "20"));

        assertThrows(ApiException.class, () -> service.importStock("supplier-1", "INV-100", LocalDate.now(), file));
        verify(purchases, never()).createGrn(any(GrnRequest.class));
    }

    private static MockMultipartFile workbook(String[]... rows) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("Stock");
            var header = sheet.createRow(0);
            for (int i = 0; i < HEADERS.length; i++) header.createCell(i).setCellValue(HEADERS[i]);
            for (int i = 0; i < rows.length; i++) {
                var row = sheet.createRow(i + 1);
                for (int j = 0; j < rows[i].length; j++) row.createCell(j).setCellValue(rows[i][j]);
            }
            workbook.write(output);
            return new MockMultipartFile("file", "stock.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", output.toByteArray());
        }
    }

    private static String[] row(String... values) { return values; }
}
