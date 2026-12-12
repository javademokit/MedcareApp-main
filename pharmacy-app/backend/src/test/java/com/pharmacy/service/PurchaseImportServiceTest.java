package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
import com.pharmacy.web.Dto.MedicineRequest;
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
            "Purchase Rate/Pack", "MRP/Pack", "Salt / Generic Name"
    };

    @Mock private SupplierRepository suppliers;
    @Mock private MedicineRepository medicines;
    @Mock private GrnRepository grns;
    @Mock private PurchaseService purchases;
    @Mock private MedicineService medicineService;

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
    void parsesCustomerTemplateBaseUnitsAndMonthExpiry() throws IOException {
        Medicine medicine = Medicine.builder().id("medicine-1").brandName("Example Brand")
                .genericName("Example Salt").barcode("MED-001").unitsPerPack(10).active(true).build();
        var file = customerTemplateWorkbook("Example Brand", "MED-001", "B-204", "12/2027",
                "15", "2", "1.25", "2.00", "12", "5");

        GrnItemReq item = PurchaseImportService.parseStockWorkbook(file, List.of(medicine)).get(0);

        assertEquals("medicine-1", item.medicineId());
        assertEquals(LocalDate.of(2027, 12, 31), item.expiryDate());
        assertEquals(15, item.qty());
        assertEquals(2, item.freeQty());
        assertEquals(new BigDecimal("1.25"), item.rate());
        assertEquals(new BigDecimal("2.00"), item.mrp());
        assertEquals(new BigDecimal("12"), item.gstPercent());
        assertEquals(new BigDecimal("5"), item.discountPercent());
    }

    @Test
    void parsesCustomerTemplatePackQuantitiesWhenSelected() throws IOException {
        Medicine medicine = Medicine.builder().id("medicine-1").brandName("Example Brand")
                .unitsPerPack(10).active(true).build();
        var file = customerTemplateWorkbook("Example Brand", "", "B-205", "12/2027",
                "15", "2", "12.50", "20.00", "12", "5");

        GrnItemReq item = PurchaseImportService.parseStockWorkbook(file, List.of(medicine), "PACK", java.util.Map.of())
                .get(0);

        assertEquals(15, item.packs());
        assertEquals(2, item.freePacks());
        assertNull(item.qty());
        assertEquals(new BigDecimal("12.50"), item.rate());
    }

    @Test
    void rejectsLegacyXlsFileExtension() throws IOException {
        var file = workbook(row("Example Brand", "b-101", "", LocalDate.now().plusYears(2).toString(),
                "5", "0", "12", "20"));
        var renamed = new MockMultipartFile("file", "stock.xls", file.getContentType(), file.getBytes());

        assertThrows(ApiException.class, () -> PurchaseImportService.parseStockWorkbook(renamed, List.of()));
    }

    @Test
    void importsWorkbookForSelectedSupplierThroughGrnFlow() throws IOException {
        LocalDate expiry = LocalDate.now().plusYears(2);
        Supplier supplier = Supplier.builder().id("supplier-1").name("Example Supplier").build();
        Medicine medicine = Medicine.builder().id("medicine-1").brandName("Example Brand")
                .unitsPerPack(10).active(true).build();
        Grn expected = Grn.builder().supplierInvoiceNo("INV-100").build();
        when(suppliers.findById("supplier-1")).thenReturn(Optional.of(supplier));
        when(grns.existsBySupplierIdAndSupplierInvoiceNoIgnoreCase("supplier-1", "INV-100")).thenReturn(false);
        when(medicines.findAll()).thenReturn(List.of(medicine));
        when(purchases.createGrn(any(GrnRequest.class), any(String.class))).thenReturn(expected);
        var service = new PurchaseImportService(suppliers, medicines, grns, purchases, medicineService);
        var file = workbook(row("Example Brand", "b-101", "", expiry.toString(), "5", "0", "12", "20"));
        LocalDate invoiceDate = LocalDate.now();

        Grn result = service.importStock("supplier-1", " INV-100 ", invoiceDate, file);

        assertEquals(expected, result);
        ArgumentCaptor<GrnRequest> request = ArgumentCaptor.forClass(GrnRequest.class);
        verify(purchases).createGrn(request.capture(), org.mockito.ArgumentMatchers.eq("EXCEL_IMPORT"));
        assertEquals("supplier-1", request.getValue().supplierId());
        assertEquals("INV-100", request.getValue().supplierInvoiceNo());
        assertEquals(invoiceDate, request.getValue().invoiceDate());
        assertEquals("medicine-1", request.getValue().items().get(0).medicineId());
    }

    @Test
    void readsSupplierInvoiceNumberAndDateFromWorkbookForImport() throws IOException {
        Supplier supplier = Supplier.builder().id("supplier-1").name("Example Distributor")
                .gstin("29ABCDE1234F1Z5").build();
        Medicine medicine = Medicine.builder().id("medicine-1").brandName("Example Brand")
                .unitsPerPack(10).active(true).build();
        when(suppliers.findById("supplier-1")).thenReturn(Optional.of(supplier));
        when(grns.existsBySupplierIdAndSupplierInvoiceNoIgnoreCase("supplier-1", "INV-200"))
                .thenReturn(false);
        when(medicines.findAll()).thenReturn(List.of(medicine));
        when(purchases.createGrn(any(GrnRequest.class), any(String.class)))
                .thenReturn(Grn.builder().supplierInvoiceNo("INV-200").build());
        var service = new PurchaseImportService(suppliers, medicines, grns, purchases, medicineService);
        var file = customerTemplateWorkbook("Example Brand", "", "B-101",
                LocalDate.now().plusYears(2).toString(), "10", "0", "1.20", "2.00", "12", "0");

        service.importStock("supplier-1", null, null, file, "BASE_UNIT", List.of(), true);

        ArgumentCaptor<GrnRequest> request = ArgumentCaptor.forClass(GrnRequest.class);
        verify(purchases).createGrn(request.capture(), org.mockito.ArgumentMatchers.eq("EXCEL_IMPORT"));
        assertEquals("supplier-1", request.getValue().supplierId());
        assertEquals("INV-200", request.getValue().supplierInvoiceNo());
        assertEquals(LocalDate.now(), request.getValue().invoiceDate());
    }

    @Test
    void previewsDuplicateWorkbookInvoiceForSelectedSupplier() throws IOException {
        Supplier supplier = Supplier.builder().id("supplier-1").name("Example Distributor")
                .gstin("29ABCDE1234F1Z5").build();
        when(suppliers.findById("supplier-1")).thenReturn(Optional.of(supplier));
        when(grns.existsBySupplierIdAndSupplierInvoiceNoIgnoreCase("supplier-1", "INV-200"))
                .thenReturn(true);
        when(medicines.findAll()).thenReturn(List.of());
        var service = new PurchaseImportService(suppliers, medicines, grns, purchases, medicineService);
        var file = customerTemplateWorkbook("Example Brand", "", "B-101",
                LocalDate.now().plusYears(2).toString(), "10", "0", "1.20", "2.00", "12", "0");

        var preview = service.previewStock("supplier-1", null, null, file);

        assertEquals("supplier-1", preview.supplierId());
        assertEquals("INV-200", preview.supplierInvoiceNo());
        assertEquals(LocalDate.now(), preview.invoiceDate());
        assertTrue(preview.duplicateInvoice());
        assertThrows(ApiException.class, () -> service.importStock(
                "supplier-1", null, null, file, "BASE_UNIT", List.of(), true));
        verify(purchases, never()).createGrn(any(GrnRequest.class), any(String.class));
    }

    @Test
    void requiresSupplierSelectionForWorkbookPreview() throws IOException {
        var service = new PurchaseImportService(suppliers, medicines, grns, purchases, medicineService);
        var file = customerTemplateWorkbook("Example Brand", "", "B-101",
                LocalDate.now().plusYears(2).toString(), "10", "0", "1.20", "2.00", "12", "0");

        ApiException error = assertThrows(ApiException.class, () -> service.previewStock(file));

        assertEquals("Select a supplier from the supplier list before importing this workbook.", error.getMessage());
    }

    @Test
    void previewsUnmatchedMedicinesWithoutCreatingCatalogueOrStockRecords() throws IOException {
        Supplier supplier = Supplier.builder().id("supplier-1").name("Example Supplier").build();
        Medicine medicine = Medicine.builder().id("medicine-1").brandName("Example Brand")
                .unitsPerPack(10).active(true).build();
        when(suppliers.findById("supplier-1")).thenReturn(Optional.of(supplier));
        when(grns.existsBySupplierIdAndSupplierInvoiceNoIgnoreCase("supplier-1", "INV-101")).thenReturn(false);
        when(medicines.findAll()).thenReturn(List.of(medicine));
        var service = new PurchaseImportService(suppliers, medicines, grns, purchases, medicineService);
        var file = workbook(row("Unknown Tablet 15s", "b-101", "", LocalDate.now().plusYears(2).toString(),
                "5", "0", "12", "20", "Example Salt"));

        var preview = service.previewStock("supplier-1", "INV-101", LocalDate.now(), file);

        assertEquals(1, preview.totalRows());
        assertEquals("BASE_UNIT", preview.quantityUnit());
        assertEquals(1, preview.unmatchedMedicines().size());
        assertEquals("Unknown Tablet 15s", preview.unmatchedMedicines().get(0).name());
        assertEquals("Example Salt", preview.unmatchedMedicines().get(0).suggestedGenericName());
        assertEquals(List.of(2), preview.unmatchedMedicines().get(0).rowNumbers());
        assertEquals(15, preview.unmatchedMedicines().get(0).suggestedUnitsPerPack());
        verify(medicineService, never()).create(any(MedicineRequest.class));
        verify(purchases, never()).createGrn(any(GrnRequest.class), any(String.class));
    }

    @Test
    void createsUnknownMedicineFromWorkbookAndImportsInvoice() throws IOException {
        Supplier supplier = Supplier.builder().id("supplier-1").name("Example Distributor")
                .gstin("29ABCDE1234F1Z5").build();
        Medicine createdMedicine = Medicine.builder().id("medicine-new").brandName("Unknown Tablet 15s")
                .unitsPerPack(15).active(true).build();
        Grn expected = Grn.builder().supplierInvoiceNo("INV-200").build();
        when(suppliers.findById("supplier-1")).thenReturn(Optional.of(supplier));
        when(grns.existsBySupplierIdAndSupplierInvoiceNoIgnoreCase("supplier-1", "INV-200")).thenReturn(false);
        when(medicines.findAll()).thenReturn(List.of(), List.of(createdMedicine));
        when(medicineService.create(any(MedicineRequest.class))).thenReturn(createdMedicine);
        when(purchases.createGrn(any(GrnRequest.class), any(String.class))).thenReturn(expected);
        var service = new PurchaseImportService(suppliers, medicines, grns, purchases, medicineService);
        var file = customerTemplateWorkbook("Unknown Tablet 15s", "NEW-101", "b-101",
                LocalDate.now().plusYears(2).toString(), "5", "0", "12", "20", "12", "0", "Example Salt");

        Grn result = service.importStock("supplier-1", "INV-200", LocalDate.now(), file);

        assertEquals(expected, result);
        ArgumentCaptor<MedicineRequest> medicineRequest = ArgumentCaptor.forClass(MedicineRequest.class);
        verify(medicineService).create(medicineRequest.capture());
        assertEquals("Unknown Tablet 15s", medicineRequest.getValue().brandName());
        assertEquals("Example Salt", medicineRequest.getValue().genericName());
        assertEquals(15, medicineRequest.getValue().unitsPerPack());
        assertEquals(new BigDecimal("12"), medicineRequest.getValue().gstPercent());
        assertEquals("Tablet", medicineRequest.getValue().dosageForm());
        assertEquals("OTC", medicineRequest.getValue().schedule());
        ArgumentCaptor<GrnRequest> grnRequest = ArgumentCaptor.forClass(GrnRequest.class);
        verify(purchases).createGrn(grnRequest.capture(), org.mockito.ArgumentMatchers.eq("EXCEL_IMPORT"));
        assertEquals("medicine-new", grnRequest.getValue().items().get(0).medicineId());
    }

    @Test
    void doesNotAutoCreateUnknownMedicineForRolesWithoutCataloguePermission() throws IOException {
        Supplier supplier = Supplier.builder().id("supplier-1").name("Example Supplier").build();
        when(suppliers.findById("supplier-1")).thenReturn(Optional.of(supplier));
        when(grns.existsBySupplierIdAndSupplierInvoiceNoIgnoreCase("supplier-1", "INV-100")).thenReturn(false);
        when(medicines.findAll()).thenReturn(List.of());
        var service = new PurchaseImportService(suppliers, medicines, grns, purchases, medicineService);
        var file = workbook(row("Unknown Brand", "b-101", "", LocalDate.now().plusYears(2).toString(),
                "5", "0", "12", "20"));

        assertThrows(ApiException.class, () -> service.importStock(
                "supplier-1", "INV-100", LocalDate.now(), file, "BASE_UNIT", List.of(), false));
        verify(medicineService, never()).create(any(MedicineRequest.class));
        verify(purchases, never()).createGrn(any(GrnRequest.class), any(String.class));
    }

    @Test
    void rejectsWorkbookSupplierMetadataThatDoesNotMatchImportDialog() throws IOException {
        Supplier supplier = Supplier.builder().id("supplier-1").name("Example Supplier")
                .gstin("27ABCDE1234F1Z5").build();
        when(suppliers.findById("supplier-1")).thenReturn(Optional.of(supplier));
        var service = new PurchaseImportService(suppliers, medicines, grns, purchases, medicineService);
        var file = customerTemplateWorkbook("Example Brand", "", "B-101", "12/2027",
                "10", "0", "1.20", "2.00", "12", "0");

        assertThrows(ApiException.class, () -> service.importStock(
                "supplier-1", "INV-200", LocalDate.now(), file));
        verify(purchases, never()).createGrn(any(GrnRequest.class), any(String.class));
    }

    @Test
    void explainsWorkbookInvoiceNumberWhenItDoesNotMatchDialog() throws IOException {
        Supplier supplier = Supplier.builder().id("supplier-1").name("Example Distributor")
                .gstin("29ABCDE1234F1Z5").build();
        when(suppliers.findById("supplier-1")).thenReturn(Optional.of(supplier));
        var service = new PurchaseImportService(suppliers, medicines, grns, purchases, medicineService);
        var file = customerTemplateWorkbook("Example Brand", "", "B-101", LocalDate.now().toString(),
                "10", "0", "1.20", "2.00", "12", "0");

        ApiException error = assertThrows(ApiException.class, () -> service.previewStock(
                "supplier-1", "INV-201", LocalDate.now(), file));

        assertTrue(error.getMessage().contains("Invoice No in the file"));
    }

    @Test
    void generatedStockTemplateIncludesSaltGenericNameColumn() throws IOException {
        var service = new PurchaseImportService(suppliers, medicines, grns, purchases, medicineService);

        try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(service.stockImportTemplate()))) {
            assertEquals("Salt / Generic Name",
                    workbook.getSheet("Stock").getRow(0).getCell(5).getStringCellValue());
        }
    }

    @Test
    void rejectsConflictingGenericNamesForSameUnmatchedMedicine() throws IOException {
        Medicine medicine = Medicine.builder().id("medicine-1").brandName("Example Brand")
                .unitsPerPack(10).active(true).build();
        Supplier supplier = Supplier.builder().id("supplier-1").name("Example Supplier").build();
        when(suppliers.findById("supplier-1")).thenReturn(Optional.of(supplier));
        when(medicines.findAll()).thenReturn(List.of(medicine));
        var service = new PurchaseImportService(suppliers, medicines, grns, purchases, medicineService);
        var file = workbook(
                row("Unknown Brand", "b-101", "", LocalDate.now().plusYears(2).toString(),
                        "5", "0", "12", "20", "Salt A"),
                row("Unknown Brand", "b-102", "", LocalDate.now().plusYears(2).toString(),
                        "5", "0", "12", "20", "Salt B"));

        ApiException error = assertThrows(ApiException.class, () -> service.previewStock(
                "supplier-1", "INV-101", LocalDate.now(), file));

        assertTrue(error.getMessage().contains("Conflicting Salt / Generic Name"));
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

    private static MockMultipartFile customerTemplateWorkbook(String medicine, String code, String batch,
                                                               String expiry, String qty, String freeQty,
                                                               String rate, String mrp, String gst,
                                                               String discount) throws IOException {
        return customerTemplateWorkbook(medicine, code, batch, expiry, qty, freeQty, rate, mrp, gst, discount, "");
    }

    private static MockMultipartFile customerTemplateWorkbook(String medicine, String code, String batch,
                                                               String expiry, String qty, String freeQty,
                                                               String rate, String mrp, String gst,
                                                               String discount, String genericName) throws IOException {
        String[] headers = {"Supplier GSTIN", "Supplier Name", "Invoice No", "Invoice Date",
                "Medicine Name", "Salt / Generic Name", "Medicine Code / Barcode", "Batch No", "Expiry (MM/YYYY)", "Qty",
                "Free Qty", "Purchase Rate (PTR)", "MRP", "GST %", "Discount %"};
        String[] values = {"29ABCDE1234F1Z5", "Example Distributor", "INV-200", LocalDate.now().toString(),
                medicine, genericName, code, batch, expiry, qty, freeQty, rate, mrp, gst, discount};
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("Stock");
            var header = sheet.createRow(0);
            var row = sheet.createRow(1);
            for (int i = 0; i < headers.length; i++) {
                header.createCell(i).setCellValue(headers[i]);
                row.createCell(i).setCellValue(values[i]);
            }
            workbook.write(output);
            return new MockMultipartFile("file", "stock.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", output.toByteArray());
        }
    }

    private static String[] row(String... values) { return values; }
}
