package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pharmacy.model.Medicine;
import com.pharmacy.repo.Repos.MedicineRepository;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.data.mongodb.core.MongoTemplate;

@ExtendWith(MockitoExtension.class)
class MedicineServiceImportTest {
    private static final String[] HEADERS = {
            "Brand Name", "Generic Name", "Manufacturer", "Dosage Form", "Units Per Pack",
            "HSN Code", "GST Percent", "Schedule", "Storage", "Reorder Level", "Barcode"
    };

    @Mock private MedicineRepository medicines;
    @Mock private MongoTemplate mongo;
    @Mock private AuditService audit;
    private ValidatorFactory validatorFactory;
    private MedicineService service;

    @BeforeEach
    void setUp() {
        validatorFactory = Validation.buildDefaultValidatorFactory();
        Validator validator = validatorFactory.getValidator();
        service = new MedicineService(medicines, mongo, audit, validator);
    }

    @AfterEach
    void tearDown() {
        validatorFactory.close();
    }

    @Test
    void importsMedicineDetailsAndUsesMedicineFormDefaults() throws IOException {
        when(medicines.findAll()).thenReturn(List.of());
        when(medicines.save(any(Medicine.class))).thenAnswer(call -> call.getArgument(0));

        var result = service.importExcel(workbook(row(
                "Example Brand", "Example Salt", "Example Maker", "Tablet", "10",
                "3004", "12", "otc", "", "", "0012345")));

        assertEquals(1, result.imported());
        assertEquals(0, result.rejected());
        ArgumentCaptor<Medicine> imported = ArgumentCaptor.forClass(Medicine.class);
        verify(medicines).save(imported.capture());
        assertEquals("Example Brand", imported.getValue().getBrandName());
        assertEquals("Example Salt", imported.getValue().getGenericName());
        assertEquals(10, imported.getValue().getUnitsPerPack());
        assertEquals("OTC", imported.getValue().getSchedule());
        assertEquals("ROOM", imported.getValue().getStorage());
        assertEquals("0012345", imported.getValue().getBarcode());
    }

    @Test
    void reportsDuplicateAndInvalidRowsWithoutImportingThem() throws IOException {
        when(medicines.findAll()).thenReturn(List.of());
        when(medicines.save(any(Medicine.class))).thenAnswer(call -> call.getArgument(0));

        var result = service.importExcel(workbook(
                row("Same Brand", "Same Salt", "Maker", "Tablet", "10", "3004", "12", "OTC", "ROOM", "0", ""),
                row("Same Brand", "Same Salt", "Maker", "Tablet", "10", "3004", "12", "OTC", "ROOM", "0", ""),
                row("Bad Schedule", "Salt", "Maker", "Tablet", "10", "3004", "12", "UNKNOWN", "ROOM", "0", "")));

        assertEquals(1, result.imported());
        assertEquals(2, result.rejected());
        assertTrue(result.errors().get(0).contains("Row 3"));
        assertTrue(result.errors().get(0).contains("already exists"));
        assertTrue(result.errors().get(1).contains("Row 4"));
        assertTrue(result.errors().get(1).contains("Schedule"));
    }

    @Test
    void generatedTemplateContainsMedicineColumns() throws IOException {
        byte[] template = service.medicineImportTemplate();
        try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(template))) {
            assertEquals("Brand Name", workbook.getSheet("Medicines").getRow(0).getCell(0).getStringCellValue());
            assertEquals("Barcode", workbook.getSheet("Medicines").getRow(0).getCell(10).getStringCellValue());
        }
    }

    private static MockMultipartFile workbook(String[]... rows) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("Medicines");
            var header = sheet.createRow(0);
            for (int i = 0; i < HEADERS.length; i++) header.createCell(i).setCellValue(HEADERS[i]);
            for (int i = 0; i < rows.length; i++) {
                var row = sheet.createRow(i + 1);
                for (int j = 0; j < rows[i].length; j++) row.createCell(j).setCellValue(rows[i][j]);
            }
            workbook.write(output);
            return new MockMultipartFile("file", "medicines.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", output.toByteArray());
        }
    }

    private static String[] row(String... values) { return values; }
}
