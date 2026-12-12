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
import com.pharmacy.web.Dto.MedicineRequest;
import com.pharmacy.web.Dto.StockImportMedicineResolution;
import com.pharmacy.web.Dto.StockImportPreview;
import com.pharmacy.web.Dto.UnmatchedStockMedicine;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
import org.apache.poi.ooxml.POIXMLException;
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
            "medicinename", "batchno", "expirydate", "rate", "mrp");
    private static final int MAX_IMPORT_ROWS = 5_000;
    private static final int MAX_PACKS_PER_LINE = 100_000;
    private static final long MAX_IMPORT_BYTES = 5 * 1024 * 1024;
    private static final List<DateTimeFormatter> TEXT_DATE_FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("d MMM uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("d/M/uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("d-M-uuuu", Locale.ENGLISH));

    private final SupplierRepository suppliers;
    private final MedicineRepository medicines;
    private final GrnRepository grns;
    private final PurchaseService purchases;
    private final MedicineService medicineService;

    private static final Pattern PACK_SIZE_SUFFIX = Pattern.compile("(?i)(\\d+)s\\s*$");
    private static final Pattern DOSAGE_FORM = Pattern.compile(
            "(?i)\\b(tablet|capsule|syrup|suspension|injection|cream|ointment|drops)\\b");

    public byte[] stockImportTemplate() {
        List<String> headers = List.of("Supplier GSTIN", "Supplier Name", "Invoice No", "Invoice Date",
                "Medicine Name", "Salt / Generic Name", "Medicine Code / Barcode", "Batch No", "Expiry (MM/YYYY)",
                "Qty", "Free Qty", "Purchase Rate (PTR)", "MRP", "GST %", "Discount %");
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Sheet stock = workbook.createSheet("Stock");
            Row header = stock.createRow(0);
            var style = workbook.createCellStyle();
            var font = workbook.createFont();
            font.setBold(true);
            style.setFont(font);
            for (int i = 0; i < headers.size(); i++) {
                Cell cell = header.createCell(i);
                cell.setCellValue(headers.get(i));
                cell.setCellStyle(style);
                stock.setColumnWidth(i, 22 * 256);
            }
            String[] example = {"29ABCDE1234F1Z5", "Example Distributor", "EXAMPLE-001", "31/12/2026",
                    "Example Brand", "Example Salt", "DELETE SAMPLE", "BATCH-001", "12/2027",
                    "10", "0", "1.20", "2.00", "12", "0"};
            Row exampleRow = stock.createRow(1);
            for (int i = 0; i < example.length; i++) exampleRow.createCell(i).setCellValue(example[i]);
            stock.createFreezePane(0, 1);
            Sheet instructions = workbook.createSheet("Instructions");
            String[] notes = {
                    "Delete the sample row before importing. In this version, one workbook is used for one invoice.",
                    "Supplier GSTIN or Supplier Name, Invoice No, and Invoice Date are read from this workbook automatically. Keep these values the same on every populated row.",
                    "Supplier GSTIN is matched first; Supplier Name is used when GSTIN is blank. The supplier must already exist.",
                    "Invoice No is required text. Invoice Date must be a valid DD/MM/YYYY or Excel date.",
                    "Medicine Name: required. Salt / Generic Name: optional active ingredient, not the brand; saved for newly created medicines only. Medicine Code / Barcode: optional, preferred match key.",
                    "Batch No: required. Expiry (MM/YYYY): required; expiry is stored as the last day of the month.",
                    "Qty: required positive whole number. Free Qty: optional whole number, defaults to 0. Both use the medicine's stock base unit.",
                    "Purchase Rate (PTR) and MRP are per stock base unit. GST %: required 0, 5, 12, 18, or 28. Discount %: optional 0-100.",
                    "All invoices are previewed before commit. By default any invalid invoice blocks the entire file; admins can import valid invoices only.",
                    "Accepted files are .xlsx only, maximum 5 MB and 5,000 non-empty rows."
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
        return importStock(supplierId, invoiceNo, invoiceDate, file, "BASE_UNIT", List.of(), true);
    }

    @Transactional
    public Grn importStock(String supplierId, String invoiceNo, LocalDate invoiceDate, MultipartFile file,
                           String quantityUnit, List<StockImportMedicineResolution> resolutions) {
        return importStock(supplierId, invoiceNo, invoiceDate, file, quantityUnit, resolutions, true);
    }

    @Transactional
    public Grn importStock(String supplierId, String invoiceNo, LocalDate invoiceDate, MultipartFile file,
                           String quantityUnit, List<StockImportMedicineResolution> resolutions,
                           boolean autoCreateMissingMedicines) {
        ResolvedInvoice resolved = resolveInvoice(supplierId, invoiceNo, invoiceDate, readInvoiceMetadata(file));
        return importResolvedStock(resolved, file, quantityUnit, resolutions, autoCreateMissingMedicines);
    }

    public Grn importStock(MultipartFile file, String quantityUnit,
                           List<StockImportMedicineResolution> resolutions,
                           boolean autoCreateMissingMedicines) {
        ResolvedInvoice resolved = resolveInvoice(null, null, null, readInvoiceMetadata(file));
        return importResolvedStock(resolved, file, quantityUnit, resolutions, autoCreateMissingMedicines);
    }

    private Grn importResolvedStock(ResolvedInvoice resolved, MultipartFile file, String quantityUnit,
                                    List<StockImportMedicineResolution> resolutions,
                                    boolean autoCreateMissingMedicines) {
        if (!"BASE_UNIT".equals(quantityUnit) && !"PACK".equals(quantityUnit))
            throw ApiException.bad("Quantity unit must be BASE_UNIT or PACK.");
        Supplier supplier = resolved.supplier();
        String normalizedInvoiceNo = resolved.invoiceNo();
        if (duplicateInvoice(supplier.getId(), normalizedInvoiceNo))
            throw ApiException.conflict("This supplier invoice number has already been imported.");

        List<Medicine> catalog = new ArrayList<>(medicines.findAll());
        List<UnmatchedStockMedicine> unmatched = inspectStockWorkbook(file, catalog).unmatchedMedicines();
        Map<String, String> mappings = applyMedicineResolutions(
                unmatched, catalog, resolutions, autoCreateMissingMedicines);
        catalog = new ArrayList<>(medicines.findAll());
        List<GrnItemReq> items = parseStockWorkbook(file, catalog, quantityUnit, mappings);
        return purchases.createGrn(new GrnRequest(supplier.getId(), normalizedInvoiceNo, resolved.invoiceDate(), items),
                "EXCEL_IMPORT");
    }

    public StockImportPreview previewStock(String supplierId, String invoiceNo, LocalDate invoiceDate,
                                            MultipartFile file) {
        ResolvedInvoice resolved = resolveInvoice(supplierId, invoiceNo, invoiceDate, readInvoiceMetadata(file));
        return previewStock(resolved, file);
    }

    public StockImportPreview previewStock(MultipartFile file) {
        ResolvedInvoice resolved = resolveInvoice(null, null, null, readInvoiceMetadata(file));
        return previewStock(resolved, file);
    }

    private StockImportPreview previewStock(ResolvedInvoice resolved, MultipartFile file) {
        StockImportPreview preview = inspectStockWorkbook(file, medicines.findAll());
        Supplier supplier = resolved.supplier();
        return new StockImportPreview(preview.totalRows(), preview.quantityUnit(), preview.unmatchedMedicines(),
                supplier.getId(), supplier.getName(), resolved.invoiceNo(), resolved.invoiceDate(),
                duplicateInvoice(supplier.getId(), resolved.invoiceNo()));
    }

    private Map<String, String> applyMedicineResolutions(List<UnmatchedStockMedicine> unmatched,
                                                         List<Medicine> catalog,
                                                         List<StockImportMedicineResolution> resolutions,
                                                         boolean autoCreateMissingMedicines) {
        Map<String, UnmatchedStockMedicine> unmatchedByName = unmatched.stream()
                .collect(java.util.stream.Collectors.toMap(item -> normalizeName(item.name()), item -> item));
        Map<String, Medicine> catalogById = new HashMap<>();
        catalog.stream().filter(Medicine::isActive).forEach(item -> catalogById.put(item.getId(), item));
        Map<String, String> mappings = new HashMap<>();
        for (StockImportMedicineResolution resolution : resolutions == null ? List.<StockImportMedicineResolution>of() : resolutions) {
            if (resolution == null || resolution.sourceName() == null || resolution.sourceName().isBlank())
                throw ApiException.bad("Each medicine resolution must include its source name.");
            String sourceKey = normalizeName(resolution.sourceName());
            if (!unmatchedByName.containsKey(sourceKey))
                throw ApiException.bad("Medicine resolution does not match an unmatched workbook medicine.");
            if (mappings.containsKey(sourceKey))
                throw ApiException.bad("A workbook medicine can only have one resolution.");
            if (resolution.medicineId() != null && !resolution.medicineId().isBlank()) {
                if (resolution.createMedicine() != null)
                    throw ApiException.bad("Choose either an existing medicine or create a new one, not both.");
                Medicine selected = catalogById.get(resolution.medicineId());
                if (selected == null)
                    throw ApiException.bad("The selected catalogue medicine is missing or inactive.");
                mappings.put(sourceKey, selected.getId());
                continue;
            }
            MedicineRequest request = resolution.createMedicine();
            validateMedicineToCreate(request);
            String normalizedBrand = normalizeName(request.brandName());
            boolean duplicate = catalog.stream().filter(Medicine::isActive)
                    .anyMatch(existing -> normalizeName(existing.getBrandName()).equals(normalizedBrand));
            if (duplicate) throw ApiException.conflict("A medicine with this brand name already exists; map the workbook row to it instead.");
            Medicine created = medicineService.create(request);
            catalogById.put(created.getId(), created);
            catalog.add(created);
            mappings.put(sourceKey, created.getId());
        }
        for (UnmatchedStockMedicine medicine : unmatched) {
            String sourceKey = normalizeName(medicine.name());
            if (mappings.containsKey(sourceKey)) continue;
            if (!autoCreateMissingMedicines)
                throw ApiException.bad("Only an Admin or Manager can automatically create missing medicines during import.");
            MedicineRequest request = automaticMedicineRequest(medicine);
            validateMedicineToCreate(request);
            Medicine created = medicineService.create(request);
            catalogById.put(created.getId(), created);
            catalog.add(created);
            mappings.put(sourceKey, created.getId());
        }
        return mappings;
    }

    private static MedicineRequest automaticMedicineRequest(UnmatchedStockMedicine unmatched) {
        int unitsPerPack = unmatched.suggestedUnitsPerPack() == null ? 1 : unmatched.suggestedUnitsPerPack();
        BigDecimal gstPercent = unmatched.suggestedGstPercent() == null
                ? BigDecimal.ZERO : unmatched.suggestedGstPercent();
        Matcher dosageForm = DOSAGE_FORM.matcher(unmatched.name());
        String inferredDosageForm = dosageForm.find() ? dosageForm.group(1) : null;
        return new MedicineRequest(unmatched.name().trim(), unmatched.suggestedGenericName(), null, inferredDosageForm,
                unitsPerPack, null, gstPercent, "OTC", "ROOM", 0, null, null, null);
    }

    private static void validateMedicineToCreate(MedicineRequest medicine) {
        if (medicine == null || medicine.brandName() == null || medicine.brandName().isBlank())
            throw ApiException.bad("New medicines require a brand name.");
        if (medicine.unitsPerPack() < 1)
            throw ApiException.bad("New medicines require Units Per Pack of at least 1.");
        if (medicine.gstPercent() == null
                || !List.of("0", "5", "12", "18", "28").contains(medicine.gstPercent().stripTrailingZeros().toPlainString()))
            throw ApiException.bad("New medicine GST must be 0, 5, 12, 18, or 28.");
        if (medicine.schedule() == null || !MedicineService.SCHEDULES.contains(medicine.schedule()))
            throw ApiException.bad("Select a valid medicine schedule before importing.");
    }

    private static StockImportPreview inspectStockWorkbook(MultipartFile file, List<Medicine> catalog) {
        validateFile(file);
        try (var input = file.getInputStream(); var workbook = WorkbookFactory.create(input)) {
            if (workbook.getNumberOfSheets() == 0) throw ApiException.bad("The Excel workbook has no sheets.");
            Sheet sheet = workbook.getSheet("Stock");
            if (sheet == null) sheet = workbook.getSheetAt(0);
            if (sheet.getLastRowNum() > MAX_IMPORT_ROWS)
                throw ApiException.bad("Excel workbook can contain at most " + MAX_IMPORT_ROWS + " stock rows.");
            DataFormatter formatter = new DataFormatter();
            FormulaEvaluator evaluator = workbook.getCreationHelper().createFormulaEvaluator();
            Row header = sheet.getRow(0);
            if (header == null) throw ApiException.bad("The stock header row is missing.");
            Map<String, Integer> columns = readHeaderColumns(header, formatter, evaluator);
            Set<String> missingHeaders = new TreeSet<>(REQUIRED_HEADERS);
            missingHeaders.removeAll(columns.keySet());
            if (!missingHeaders.isEmpty())
                throw ApiException.bad("Missing required columns: " + String.join(", ", missingHeaders));
            if (!columns.containsKey("packs") && !columns.containsKey("qty"))
                throw ApiException.bad("Missing required quantity column: Qty or Packs.");
            Map<String, Map<String, Medicine>> medicineNames = medicineNames(catalog);
            Map<String, Medicine> medicineBarcodes = medicineBarcodes(catalog);
            Map<String, List<Integer>> missingRows = new java.util.LinkedHashMap<>();
            Map<String, BigDecimal> suggestedGst = new HashMap<>();
            Map<String, String> suggestedGenericNames = new HashMap<>();
            int totalRows = 0;
            for (int index = 1; index <= sheet.getLastRowNum(); index++) {
                Row row = sheet.getRow(index);
                if (row == null || isBlankRow(row, formatter, evaluator)) continue;
                if (++totalRows > MAX_IMPORT_ROWS)
                    throw ApiException.bad("Excel workbook can contain at most " + MAX_IMPORT_ROWS + " stock rows.");
                String name = value(row, columns, "medicinename", formatter, evaluator);
                String code = value(row, columns, "medicinecodebarcode", formatter, evaluator);
                if (name.isBlank() && code.isBlank()) continue;
                try {
                    findMedicine(name, code, medicineNames, medicineBarcodes);
                } catch (IllegalArgumentException error) {
                    if (!error.getMessage().contains("is not in the active medicine catalogue")) throw error;
                    String key = normalizeName(name);
                    missingRows.computeIfAbsent(key, unused -> new ArrayList<>()).add(index + 1);
                    if (columns.containsKey("gstpercent")) {
                        String gstValue = value(row, columns, "gstpercent", formatter, evaluator);
                        if (!gstValue.isBlank()) suggestedGst.putIfAbsent(key, decimal(gstValue, "GST %"));
                    }
                    String genericName = value(row, columns, "genericname", formatter, evaluator).trim();
                    if (!genericName.isBlank()) {
                        String previousGenericName = suggestedGenericNames.putIfAbsent(key, genericName);
                        if (previousGenericName != null
                                && !normalizeName(previousGenericName).equals(normalizeName(genericName)))
                            throw ApiException.bad("Conflicting Salt / Generic Name values for unmatched medicine '"
                                    + name + "'.");
                    }
                }
            }
            List<UnmatchedStockMedicine> unmatched = new ArrayList<>();
            for (Map.Entry<String, List<Integer>> entry : missingRows.entrySet()) {
                String name = entry.getKey();
                String displayedName = name;
                for (int rowNumber : entry.getValue()) {
                    Row row = sheet.getRow(rowNumber - 1);
                    String rowName = value(row, columns, "medicinename", formatter, evaluator);
                    if (!rowName.isBlank()) { displayedName = rowName; break; }
                }
                Matcher matcher = PACK_SIZE_SUFFIX.matcher(displayedName);
                Integer unitsPerPack = matcher.find() ? Integer.valueOf(matcher.group(1)) : null;
                unmatched.add(new UnmatchedStockMedicine(displayedName, entry.getValue(),
                        suggestedGst.get(name), unitsPerPack, suggestedGenericNames.get(name)));
            }
            return new StockImportPreview(totalRows, suggestedQuantityUnit(workbook), unmatched);
        } catch (IOException | EncryptedDocumentException | POIXMLException e) {
            throw ApiException.bad("Could not read the Excel workbook. Use a valid .xlsx file.");
        }
    }

    private static String suggestedQuantityUnit(org.apache.poi.ss.usermodel.Workbook workbook) {
        Sheet instructions = workbook.getSheet("Instructions");
        if (instructions == null) return "BASE_UNIT";
        DataFormatter formatter = new DataFormatter();
        StringBuilder text = new StringBuilder();
        for (Row row : instructions) {
            for (Cell cell : row) text.append(' ').append(formatter.formatCellValue(cell).toLowerCase(Locale.ROOT));
        }
        String notes = text.toString();
        if (notes.contains("qty is in packs/strips") || notes.contains("ptr is the price per pack")) return "PACK";
        return "BASE_UNIT";
    }

    private InvoiceMetadata readInvoiceMetadata(MultipartFile file) {
        validateFile(file);
        try (var input = file.getInputStream(); var workbook = WorkbookFactory.create(input)) {
            Sheet sheet = workbook.getSheet("Stock");
            if (sheet == null && workbook.getNumberOfSheets() > 0) sheet = workbook.getSheetAt(0);
            if (sheet == null) throw ApiException.bad("The Excel workbook has no stock sheet.");
            DataFormatter formatter = new DataFormatter();
            FormulaEvaluator evaluator = workbook.getCreationHelper().createFormulaEvaluator();
            Row header = sheet.getRow(0);
            if (header == null) throw ApiException.bad("The stock header row is missing.");
            Map<String, Integer> columns = readHeaderColumns(header, formatter, evaluator);
            Set<String> supplierGstins = new LinkedHashSet<>();
            Set<String> supplierNames = new LinkedHashSet<>();
            Set<String> invoiceNumbers = new LinkedHashSet<>();
            Set<LocalDate> invoiceDates = new LinkedHashSet<>();
            for (int rowIndex = 1; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
                Row row = sheet.getRow(rowIndex);
                if (row == null || isBlankRow(row, formatter, evaluator)) continue;
                int displayRow = rowIndex + 1;
                addConsistentValue(supplierGstins, value(row, columns, "suppliergstin", formatter, evaluator),
                        "Supplier GSTIN", displayRow);
                addConsistentValue(supplierNames, value(row, columns, "suppliername", formatter, evaluator),
                        "Supplier Name", displayRow);
                addConsistentValue(invoiceNumbers, value(row, columns, "invoiceno", formatter, evaluator),
                        "Invoice No", displayRow);
                if (!value(row, columns, "invoicedate", formatter, evaluator).isBlank()) {
                    try {
                        LocalDate date = dateValue(row, columns.get("invoicedate"), formatter, evaluator, "Invoice Date");
                        if (date != null) invoiceDates.add(date);
                    } catch (IllegalArgumentException exception) {
                        throw ApiException.bad("Row " + displayRow + ": " + exception.getMessage());
                    }
                }
            }
            if (invoiceDates.size() > 1)
                throw ApiException.bad("Invoice Date must be the same on every populated workbook row.");
            return new InvoiceMetadata(first(supplierGstins), first(supplierNames), first(invoiceNumbers),
                    invoiceDates.stream().findFirst().orElse(null));
        } catch (IOException | EncryptedDocumentException | POIXMLException e) {
            throw ApiException.bad("Could not read the Excel workbook. Use a valid .xlsx file.");
        }
    }

    private static void addConsistentValue(Set<String> values, String candidate, String label, int row) {
        if (candidate == null || candidate.isBlank()) return;
        String normalized = candidate.trim();
        if (values.stream().anyMatch(existing -> !sameMetadataValue(existing, normalized, label)))
            throw ApiException.bad("Row " + row + ": " + label + " must be the same on every populated workbook row.");
        values.add(normalized);
    }

    private static boolean sameMetadataValue(String first, String second, String label) {
        return switch (label) {
            case "Supplier GSTIN" -> normalizeCode(first).equals(normalizeCode(second));
            case "Supplier Name" -> normalizeName(first).equals(normalizeName(second));
            default -> first.trim().equalsIgnoreCase(second.trim());
        };
    }

    private ResolvedInvoice resolveInvoice(String supplierId, String invoiceNo, LocalDate invoiceDate,
                                           InvoiceMetadata metadata) {
        if (supplierId == null || supplierId.isBlank())
            throw ApiException.bad("Select a supplier from the supplier list before importing this workbook.");
        Supplier supplier = suppliers.findById(supplierId).filter(record -> !Boolean.FALSE.equals(record.getActive()))
                .orElseThrow(() -> ApiException.notFound("Active supplier not found."));
        if (metadata.supplierGstin() != null && !metadata.supplierGstin().isBlank()
                && (supplier.getGstin() == null
                || !normalizeCode(metadata.supplierGstin()).equals(normalizeCode(supplier.getGstin()))))
            throw ApiException.bad("Supplier GSTIN in the file does not match the resolved supplier.");
        if ((metadata.supplierGstin() == null || metadata.supplierGstin().isBlank())
                && metadata.supplierName() != null && !metadata.supplierName().isBlank()
                && !normalizeName(metadata.supplierName()).equals(normalizeName(supplier.getName())))
            throw ApiException.bad("Supplier name in the file does not match the resolved supplier.");

        String extractedInvoiceNo = metadata.invoiceNo();
        if (extractedInvoiceNo != null && !extractedInvoiceNo.isBlank()
                && invoiceNo != null && !invoiceNo.isBlank()
                && !extractedInvoiceNo.trim().equalsIgnoreCase(invoiceNo.trim()))
            throw ApiException.bad("Invoice No in the file does not match the supplied invoice number.");
        String resolvedInvoiceNo = extractedInvoiceNo == null || extractedInvoiceNo.isBlank()
                ? invoiceNo : extractedInvoiceNo;
        if (resolvedInvoiceNo == null || resolvedInvoiceNo.isBlank())
            throw ApiException.bad("Invoice No is missing from the workbook.");

        LocalDate extractedInvoiceDate = metadata.invoiceDate();
        if (extractedInvoiceDate != null && invoiceDate != null && !extractedInvoiceDate.equals(invoiceDate))
            throw ApiException.bad("Invoice Date in the file does not match the supplied invoice date.");
        LocalDate resolvedInvoiceDate = extractedInvoiceDate == null ? invoiceDate : extractedInvoiceDate;
        if (resolvedInvoiceDate == null)
            throw ApiException.bad("Invoice Date is missing from the workbook.");
        return new ResolvedInvoice(supplier, resolvedInvoiceNo.trim(), resolvedInvoiceDate);
    }

    private boolean duplicateInvoice(String supplierId, String invoiceNo) {
        return grns.existsBySupplierIdAndSupplierInvoiceNoIgnoreCase(supplierId, invoiceNo.trim());
    }

    private static String first(Set<String> values) {
        return values.stream().findFirst().orElse(null);
    }

    private record InvoiceMetadata(String supplierGstin, String supplierName, String invoiceNo,
                                   LocalDate invoiceDate) {}
    private record ResolvedInvoice(Supplier supplier, String invoiceNo, LocalDate invoiceDate) {}

    static List<GrnItemReq> parseStockWorkbook(MultipartFile file, List<Medicine> catalog) {
        return parseStockWorkbook(file, catalog, "BASE_UNIT", Map.of());
    }

    static List<GrnItemReq> parseStockWorkbook(MultipartFile file, List<Medicine> catalog,
                                               String quantityUnit, Map<String, String> medicineMappings) {
        validateFile(file);
        if (!"BASE_UNIT".equals(quantityUnit) && !"PACK".equals(quantityUnit))
            throw ApiException.bad("Quantity unit must be BASE_UNIT or PACK.");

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
            if (!columns.containsKey("packs") && !columns.containsKey("qty"))
                throw ApiException.bad("Missing required quantity column: Qty or Packs.");

            Map<String, Map<String, Medicine>> medicineNames = medicineNames(catalog);
            Map<String, Medicine> medicineBarcodes = medicineBarcodes(catalog);
            Map<String, Medicine> medicineById = catalog.stream().filter(Medicine::isActive)
                    .collect(java.util.stream.Collectors.toMap(Medicine::getId, medicine -> medicine, (a, b) -> a));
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
                    String medicineCode = value(row, columns, "medicinecodebarcode", formatter, evaluator);
                    if (medicineName.isBlank() && medicineCode.isBlank())
                        throw new IllegalArgumentException("Medicine Name or Medicine Code / Barcode is required.");
                    String resolvedId = medicineMappings == null ? null : medicineMappings.get(normalizeName(medicineName));
                    Medicine medicine = resolvedId == null
                            ? findMedicine(medicineName, medicineCode, medicineNames, medicineBarcodes)
                            : medicineById.get(resolvedId);
                    if (medicine == null) throw new IllegalArgumentException("Selected medicine is missing or inactive.");
                    String batchNo = value(row, columns, "batchno", formatter, evaluator);
                    if (batchNo.isBlank()) throw new IllegalArgumentException("Batch No is required.");
                    batchNo = batchNo.trim().toUpperCase(Locale.ROOT);

                    LocalDate mfgDate = dateValue(row, columns.get("mfgdate"), formatter, evaluator, "Mfg Date");
                    LocalDate expiryDate = dateValue(row, columns.get("expirydate"), formatter, evaluator, "Expiry Date");
                    if (expiryDate == null) throw new IllegalArgumentException("Expiry Date is required.");
                    if (!expiryDate.isAfter(today)) throw new IllegalArgumentException("Expiry Date must be in the future.");
                    if (mfgDate != null && mfgDate.isAfter(expiryDate))
                        throw new IllegalArgumentException("Mfg Date must not be after Expiry Date.");

                    boolean packQuantities = columns.containsKey("packs")
                            || ("PACK".equals(quantityUnit) && columns.containsKey("qty"));
                    Integer packs = null;
                    Integer freePacks = null;
                    Integer qty = null;
                    Integer freeQty = null;
                    if (packQuantities) {
                        String quantityColumn = columns.containsKey("packs") ? "packs" : "qty";
                        String freeColumn = columns.containsKey("freepacks") ? "freepacks" : "freeqty";
                        packs = wholeNumber(value(row, columns, quantityColumn, formatter, evaluator), "Qty", 1);
                        freePacks = optionalWholeNumber(value(row, columns, freeColumn, formatter, evaluator), "Free Qty");
                        if (packs > MAX_PACKS_PER_LINE || freePacks > MAX_PACKS_PER_LINE)
                            throw new IllegalArgumentException("Qty and Free Qty cannot exceed " + MAX_PACKS_PER_LINE + " per row.");
                        long stockUnits = ((long) packs + freePacks) * medicine.getUnitsPerPack();
                        if (medicine.getUnitsPerPack() < 1 || stockUnits > Integer.MAX_VALUE)
                            throw new IllegalArgumentException("The pack quantity exceeds the stock limit for this medicine.");
                    } else {
                        qty = wholeNumber(value(row, columns, "qty", formatter, evaluator), "Qty", 1);
                        freeQty = optionalWholeNumber(value(row, columns, "freeqty", formatter, evaluator), "Free Qty");
                        if (qty > MAX_PACKS_PER_LINE || freeQty > MAX_PACKS_PER_LINE)
                            throw new IllegalArgumentException("Qty and Free Qty cannot exceed " + MAX_PACKS_PER_LINE + " per row.");
                    }

                    BigDecimal rate = decimal(value(row, columns, "rate", formatter, evaluator),
                            packQuantities ? "Purchase Rate/Pack" : "Purchase Rate (PTR)");
                    BigDecimal mrp = decimal(value(row, columns, "mrp", formatter, evaluator),
                            packQuantities ? "MRP/Pack" : "MRP");
                    BigDecimal discount = optionalDecimal(value(row, columns, "discountpercent", formatter, evaluator), "Discount %");
                    if (discount != null && discount.compareTo(BigDecimal.valueOf(100)) > 0)
                        throw new IllegalArgumentException("Discount % cannot exceed 100.");
                    BigDecimal gst = optionalDecimal(value(row, columns, "gstpercent", formatter, evaluator), "GST %");
                    if (columns.containsKey("qty") && gst == null)
                        throw new IllegalArgumentException("GST % is required.");
                    if (gst != null && !List.of("0", "5", "12", "18", "28").contains(gst.stripTrailingZeros().toPlainString()))
                        throw new IllegalArgumentException("GST % must be 0, 5, 12, 18, or 28.");
                    String batchKey = medicine.getId() + "|" + batchNo;
                    if (!batchKeys.add(batchKey))
                        throw new IllegalArgumentException("This medicine and batch are listed more than once.");

                    items.add(new GrnItemReq(medicine.getId(), batchNo, mfgDate, expiryDate, packs, freePacks,
                            rate, mrp, discount, qty, freeQty, gst));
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
        } catch (IOException | EncryptedDocumentException | POIXMLException e) {
            throw ApiException.bad("Could not read the Excel workbook. Use a valid .xlsx file.");
        }
    }

    private static void validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) throw ApiException.bad("Choose a stock Excel workbook to import.");
        String filename = file.getOriginalFilename();
        if (filename == null || !filename.toLowerCase(Locale.ROOT).endsWith(".xlsx"))
            throw ApiException.bad("Stock import accepts .xlsx files only.");
        String contentType = file.getContentType();
        if (contentType != null && !contentType.isBlank()
                && !contentType.equals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                && !contentType.equals("application/octet-stream"))
            throw ApiException.bad("The selected file must be a valid .xlsx workbook.");
        if (file.getSize() > MAX_IMPORT_BYTES) throw ApiException.bad("Excel workbook must be 5 MB or smaller.");

        try (var input = file.getInputStream()) {
            byte[] signature = input.readNBytes(4);
            if (signature.length < 4 || signature[0] != 'P' || signature[1] != 'K')
                throw ApiException.bad("The selected file is not a valid .xlsx workbook.");
        } catch (IOException e) {
            throw ApiException.bad("Could not read the Excel workbook.");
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

    private static Map<String, Medicine> medicineBarcodes(List<Medicine> catalog) {
        Map<String, Medicine> barcodes = new HashMap<>();
        for (Medicine medicine : catalog) {
            if (medicine.isActive() && medicine.getBarcode() != null && !medicine.getBarcode().isBlank())
                barcodes.put(normalizeName(medicine.getBarcode()), medicine);
        }
        return barcodes;
    }

    private static void addMedicineName(Map<String, Map<String, Medicine>> names, String name, Medicine medicine) {
        String key = normalizeName(name);
        if (!key.isEmpty()) names.computeIfAbsent(key, unused -> new HashMap<>()).put(medicine.getId(), medicine);
    }

    private static Medicine findMedicine(String name, String code,
                                         Map<String, Map<String, Medicine>> medicines,
                                         Map<String, Medicine> barcodes) {
        Medicine barcodeMatch = code.isBlank() ? null : barcodes.get(normalizeName(code));
        if (barcodeMatch != null) return barcodeMatch;
        if (name.isBlank()) throw new IllegalArgumentException("Medicine code or barcode does not match the catalogue.");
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
        if ("Expiry Date".equals(label) && value.matches("\\d{1,2}[-/]\\d{2,4}")) {
            try {
                String[] parts = value.split("[-/]");
                int month = Integer.parseInt(parts[0]);
                int year = Integer.parseInt(parts[1]);
                if (parts[1].length() == 2) year += 2000;
                return YearMonth.of(year, month).atEndOfMonth();
            } catch (NumberFormatException | java.time.DateTimeException e) {
                throw new IllegalArgumentException(label + " must use MM/YYYY or MM-YY.");
            }
        }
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

    private static BigDecimal optionalDecimal(String value, String label) {
        return value.isBlank() ? null : decimal(value, label);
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
            case "salt", "generic", "genericname", "saltgeneric", "saltgenericname" -> "genericname";
            case "medicinecode", "barcode", "medicinecodebarcode" -> "medicinecodebarcode";
            case "suppliergstin" -> "suppliergstin";
            case "suppliername" -> "suppliername";
            case "invoiceno", "supplierinvoiceno" -> "invoiceno";
            case "invoicedate" -> "invoicedate";
            case "batch", "batchnumber" -> "batchno";
            case "manufacturingdate", "manufacturedate", "mfg" -> "mfgdate";
            case "expiry", "expirydate", "expirymmyyyy" -> "expirydate";
            case "free" -> "freepacks";
            case "freeqty", "freequantity" -> "freeqty";
            case "quantity", "qty" -> "qty";
            case "purchaserate", "purchaseratepack", "rateperpack", "purchaserateptr", "ptr" -> "rate";
            case "mrppack", "mrpperpack" -> "mrp";
            case "gst" -> "gstpercent";
            case "discount" -> "discountpercent";
            default -> normalized;
        };
    }

    private static String normalizeName(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static String normalizeCode(String value) {
        return value == null ? "" : value.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
    }
}
