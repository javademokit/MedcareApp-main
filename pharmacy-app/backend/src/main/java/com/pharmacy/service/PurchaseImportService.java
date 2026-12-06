package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Grn;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.Supplier;
import com.pharmacy.repo.Repos.GrnRepository;
import com.pharmacy.repo.Repos.MedicineRepository;
import com.pharmacy.repo.Repos.SupplierRepository;
import com.pharmacy.web.Dto.GrnItemReq;
import com.pharmacy.web.Dto.GrnRequest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.apache.poi.EncryptedDocumentException;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
public class PurchaseImportService {
    private static final List<String> HEADERS = List.of(
            "Medicine Name", "Batch No", "Mfg Date", "Expiry Date", "Packs", "Free Packs",
            "Purchase Rate/Pack", "MRP/Pack");
    private static final Set<String> REQUIRED_HEADERS = Set.of(
            "medicinename", "batchno", "expirydate", "packs", "rate", "mrp");
    private static final int MAX_IMPORT_ROWS = 500;
    private static final int MAX_PACKS_PER_LINE = 100_000;
    private static final long MAX_IMPORT_BYTES = 10 * 1024 * 1024;
    private static final List<DateTimeFormatter> TEXT_DATE_FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("d MMM uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("d/M/uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("d-M-uuuu", Locale.ENGLISH));

    private final SupplierRepository suppliers;
    private final MedicineRepository medicines;
    private final GrnRepository grns;
    private final PurchaseService purchases;

    public byte[] stockImportTemplate() {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Sheet stock = workbook.createSheet("Stock");
            Row header = stock.createRow(0);
            var headerStyle = workbook.createCellStyle();
            var headerFont = workbook.createFont();
            headerFont.setBold(true);
            headerStyle.setFont(headerFont);
            for (int i = 0; i < HEADERS.size(); i++) {
                Cell cell = header.createCell(i);
                cell.setCellValue(HEADERS.get(i));
                cell.setCellStyle(headerStyle);
                stock.setColumnWidth(i, 22 * 256);
            }
            var dateStyle = workbook.createCellStyle();
            dateStyle.setDataFormat(workbook.createDataFormat().getFormat("dd mmm yyyy"));
            stock.setDefaultColumnStyle(2, dateStyle);
            stock.setDefaultColumnStyle(3, dateStyle);
            stock.createFreezePane(0, 1);

            Sheet instructions = workbook.createSheet("Instructions");
            String[] notes = {
                    "Use one workbook for one supplier invoice. Select the supplier and enter the invoice number and date in the import form.",
                    "Medicine Name must exactly match one active medicine Brand Name or Generic Name in the medicine catalogue.",
                    "Add new medicines to the catalogue before importing their stock. If a name is missing or ambiguous, the whole invoice is rejected.",
                    "Required columns: Medicine Name, Batch No, Expiry Date, Packs, Purchase Rate/Pack, and MRP/Pack.",
                    "Mfg Date and Free Packs are optional; Free Packs defaults to 0. Packs are paid packs; free packs are not included in the invoice total.",
                    "Stock is added in full packs using the medicine's Units Per Pack. Expired batches are rejected.",
                    "Do not change the header row. Up to 500 item rows and 10 MB per workbook are supported."
            };
            for (int i = 0; i < notes.length; i++) instructions.createRow(i).createCell(0).setCellValue(notes[i]);
            instructions.setColumnWidth(0, 120 * 256);
            workbook.write(output);
            return output.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not create the stock import template", e);
        }
    }

    @Transactional
    public Grn importStock(String supplierId, String invoiceNo, LocalDate invoiceDate, MultipartFile file) {
        if (supplierId == null || supplierId.isBlank()) throw ApiException.bad("Select a supplier.");
        if (invoiceNo == null || invoiceNo.isBlank()) throw ApiException.bad("Enter the supplier invoice number.");
        if (invoiceDate == null) throw ApiException.bad("Enter the supplier invoice date.");
        Supplier supplier = suppliers.findById(supplierId)
                .orElseThrow(() -> ApiException.notFound("Supplier not found"));
        String normalizedInvoiceNo = invoiceNo.trim();
        if (grns.existsBySupplierIdAndSupplierInvoiceNo(supplier.getId(), normalizedInvoiceNo))
            throw ApiException.conflict("This supplier invoice number is already entered");

        List<GrnItemReq> items = parseStockWorkbook(file, medicines.findAll());
        return purchases.createGrn(new GrnRequest(supplier.getId(), normalizedInvoiceNo, invoiceDate, items));
    }

    static List<GrnItemReq> parseStockWorkbook(MultipartFile file, List<Medicine> catalog) {
        if (file == null || file.isEmpty()) throw ApiException.bad("Choose a stock Excel workbook to import.");
        if (file.getSize() > MAX_IMPORT_BYTES) throw ApiException.bad("Excel workbook must be 10 MB or smaller.");

        try (var input = file.getInputStream(); var workbook = WorkbookFactory.create(input)) {
            if (workbook.getNumberOfSheets() == 0) throw ApiException.bad("The Excel workbook has no sheets.");
            Sheet sheet = workbook.getSheet("Stock");
            if (sheet == null) sheet = workbook.getSheetAt(0);
            if (sheet.getLastRowNum() > MAX_IMPORT_ROWS)
                throw ApiException.bad("Excel workbook can contain at most " + MAX_IMPORT_ROWS + " stock rows.");

            DataFormatter formatter = new DataFormatter();
            FormulaEvaluator evaluator = workbook.getCreationHelper().createFormulaEvaluator();
            Row headerRow = sheet.getRow(0);
            if (headerRow == null) throw ApiException.bad("The stock header row is missing.");
            Map<String, Integer> columns = readHeaderColumns(headerRow, formatter, evaluator);
            Set<String> missingHeaders = new TreeSet<>(REQUIRED_HEADERS);
            missingHeaders.removeAll(columns.keySet());
            if (!missingHeaders.isEmpty())
                throw ApiException.bad("Missing required columns: " + String.join(", ", missingHeaders));

            Map<String, Map<String, Medicine>> medicineNames = medicineNames(catalog);
            List<GrnItemReq> items = new ArrayList<>();
            List<String> errors = new ArrayList<>();
            Set<String> batchKeys = new HashSet<>();
            LocalDate today = LocalDate.now(InventoryService.IST);
            int dataRows = 0;

            for (int rowIndex = 1; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
                Row row = sheet.getRow(rowIndex);
                if (row == null || isBlankRow(row, formatter, evaluator)) continue;
                if (++dataRows > MAX_IMPORT_ROWS)
                    throw ApiException.bad("Excel workbook can contain at most " + MAX_IMPORT_ROWS + " stock rows.");

                int displayRow = rowIndex + 1;
                try {
                    String medicineName = value(row, columns, "medicinename", formatter, evaluator);
                    if (medicineName.isBlank()) throw new IllegalArgumentException("Medicine Name is required.");
                    Medicine medicine = findMedicine(medicineName, medicineNames);
                    String batchNo = value(row, columns, "batchno", formatter, evaluator);
                    if (batchNo.isBlank()) throw new IllegalArgumentException("Batch No is required.");
                    batchNo = batchNo.trim().toUpperCase(Locale.ROOT);

                    LocalDate mfgDate = dateValue(row, columns.get("mfgdate"), formatter, evaluator, "Mfg Date");
                    LocalDate expiryDate = dateValue(row, columns.get("expirydate"), formatter, evaluator, "Expiry Date");
                    if (expiryDate == null) throw new IllegalArgumentException("Expiry Date is required.");
                    if (!expiryDate.isAfter(today)) throw new IllegalArgumentException("Expiry Date must be in the future.");
                    if (mfgDate != null && mfgDate.isAfter(expiryDate))
                        throw new IllegalArgumentException("Mfg Date must not be after Expiry Date.");

                    int packs = wholeNumber(value(row, columns, "packs", formatter, evaluator), "Packs", 1);
                    int freePacks = optionalWholeNumber(value(row, columns, "freepacks", formatter, evaluator), "Free Packs");
                    if (packs > MAX_PACKS_PER_LINE || freePacks > MAX_PACKS_PER_LINE)
                        throw new IllegalArgumentException("Packs and Free Packs cannot exceed " + MAX_PACKS_PER_LINE + " per row.");
                    long units = ((long) packs + freePacks) * medicine.getUnitsPerPack();
                    if (medicine.getUnitsPerPack() < 1 || units > Integer.MAX_VALUE)
                        throw new IllegalArgumentException("The pack quantity exceeds the stock limit for this medicine.");

                    BigDecimal rate = decimal(value(row, columns, "rate", formatter, evaluator), "Purchase Rate/Pack");
                    BigDecimal mrp = decimal(value(row, columns, "mrp", formatter, evaluator), "MRP/Pack");
                    String batchKey = medicine.getId() + "|" + batchNo;
                    if (!batchKeys.add(batchKey))
                        throw new IllegalArgumentException("This medicine and batch are listed more than once.");

                    items.add(new GrnItemReq(medicine.getId(), batchNo, mfgDate, expiryDate, packs, freePacks, rate, mrp));
                } catch (IllegalArgumentException e) {
                    errors.add("Row " + displayRow + ": " + e.getMessage());
                }
            }
            if (dataRows == 0) throw ApiException.bad("The workbook contains no stock rows.");
            if (!errors.isEmpty()) {
                int shown = Math.min(errors.size(), 20);
                String details = String.join("; ", errors.subList(0, shown));
                if (errors.size() > shown) details += "; and " + (errors.size() - shown) + " more row errors";
                throw ApiException.bad("Import cancelled; no stock was received. " + details);
            }
            return items;
        } catch (IOException | EncryptedDocumentException e) {
            throw ApiException.bad("Could not read the Excel workbook. Use a valid .xlsx or .xls file.");
        }
    }

    private static Map<String, Integer> readHeaderColumns(Row header, DataFormatter formatter, FormulaEvaluator evaluator) {
        Map<String, Integer> columns = new HashMap<>();
        for (int i = 0; i < header.getLastCellNum(); i++) {
            String name = normalizeHeader(cellText(header, i, formatter, evaluator));
            if (!name.isEmpty()) columns.put(name, i);
        }
        return columns;
    }

    private static Map<String, Map<String, Medicine>> medicineNames(List<Medicine> catalog) {
        Map<String, Map<String, Medicine>> names = new HashMap<>();
        for (Medicine medicine : catalog) {
            if (!medicine.isActive()) continue;
            addMedicineName(names, medicine.getBrandName(), medicine);
            addMedicineName(names, medicine.getGenericName(), medicine);
        }
        return names;
    }

    private static void addMedicineName(Map<String, Map<String, Medicine>> names, String name, Medicine medicine) {
        String key = normalizeName(name);
        if (!key.isEmpty()) names.computeIfAbsent(key, unused -> new HashMap<>()).put(medicine.getId(), medicine);
    }

    private static Medicine findMedicine(String name, Map<String, Map<String, Medicine>> medicines) {
        Map<String, Medicine> matches = medicines.get(normalizeName(name));
        if (matches == null || matches.isEmpty())
            throw new IllegalArgumentException("Medicine '" + name + "' is not in the active medicine catalogue.");
        if (matches.size() > 1)
            throw new IllegalArgumentException("Medicine '" + name + "' matches multiple catalogue records; use its unique Brand Name.");
        return matches.values().iterator().next();
    }

    private static LocalDate dateValue(Row row, Integer column, DataFormatter formatter,
                                       FormulaEvaluator evaluator, String label) {
        if (column == null) return null;
        Cell cell = row.getCell(column, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if (cell == null || cell.getCellType() == CellType.BLANK) return null;
        if (cell.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell))
            return DateUtil.getLocalDateTime(cell.getNumericCellValue()).toLocalDate();
        String value = formatter.formatCellValue(cell, evaluator).trim();
        if (value.isEmpty()) return null;
        for (DateTimeFormatter format : TEXT_DATE_FORMATS) {
            try {
                return LocalDate.parse(value, format);
            } catch (DateTimeParseException ignored) {
                // Try the next supported spreadsheet date format.
            }
        }
        throw new IllegalArgumentException(label + " must be a valid date (for example 2027-01-20).");
    }

    private static int wholeNumber(String value, String label, int minimum) {
        if (value.isBlank()) throw new IllegalArgumentException(label + " is required.");
        try {
            int number = new BigDecimal(value.replace(",", "")).intValueExact();
            if (number < minimum) throw new IllegalArgumentException(label + " must be at least " + minimum + ".");
            return number;
        } catch (NumberFormatException | ArithmeticException e) {
            throw new IllegalArgumentException(label + " must be a whole number.");
        }
    }

    private static int optionalWholeNumber(String value, String label) {
        return value.isBlank() ? 0 : wholeNumber(value, label, 0);
    }

    private static BigDecimal decimal(String value, String label) {
        if (value.isBlank()) throw new IllegalArgumentException(label + " is required.");
        try {
            BigDecimal number = new BigDecimal(value.replace(",", "").replace("₹", "").replace("Rs.", "").trim());
            if (number.signum() < 0) throw new IllegalArgumentException(label + " cannot be negative.");
            return number;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(label + " must be a valid amount.");
        }
    }

    private static String value(Row row, Map<String, Integer> columns, String key,
                                DataFormatter formatter, FormulaEvaluator evaluator) {
        Integer index = columns.get(key);
        return index == null ? "" : cellText(row, index, formatter, evaluator);
    }

    private static String cellText(Row row, int index, DataFormatter formatter, FormulaEvaluator evaluator) {
        Cell cell = row.getCell(index, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        return cell == null ? "" : formatter.formatCellValue(cell, evaluator).trim();
    }

    private static boolean isBlankRow(Row row, DataFormatter formatter, FormulaEvaluator evaluator) {
        for (int i = Math.max(0, row.getFirstCellNum()); i < row.getLastCellNum(); i++)
            if (!cellText(row, i, formatter, evaluator).isEmpty()) return false;
        return true;
    }

    private static String normalizeHeader(String header) {
        String normalized = header.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return switch (normalized) {
            case "medicine", "brand", "brandname" -> "medicinename";
            case "batch", "batchnumber" -> "batchno";
            case "manufacturingdate", "manufacturedate", "mfg" -> "mfgdate";
            case "expiry", "expirydate" -> "expirydate";
            case "free" -> "freepacks";
            case "purchaserate", "purchaseratepack", "rateperpack" -> "rate";
            case "mrppack", "mrpperpack" -> "mrp";
            default -> normalized;
        };
    }

    private static String normalizeName(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }
}
