package com.pharmacy.service;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Medicine;
import com.pharmacy.model.DoseType;
import com.pharmacy.model.DosingRule;
import com.pharmacy.model.PatientGroup;
import com.pharmacy.repo.Repos.MedicineRepository;
import com.pharmacy.web.Dto.DosingRuleRequest;
import com.pharmacy.web.Dto.MedicineImportResponse;
import com.pharmacy.web.Dto.MedicineRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.apache.poi.EncryptedDocumentException;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DataValidationConstraint;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
public class MedicineService {
    public static final Set<String> SCHEDULES = Set.of("OTC", "G", "H", "H1", "X", "NDPS");
    private static final Set<String> STORAGE_OPTIONS = Set.of("ROOM", "COLD", "PROTECT_LIGHT");
    private static final List<BigDecimal> GST_RATES = List.of(
            BigDecimal.ZERO, BigDecimal.valueOf(5), BigDecimal.valueOf(12), BigDecimal.valueOf(18), BigDecimal.valueOf(28));
    private static final List<String> IMPORT_HEADERS = List.of(
            "Brand Name", "Salt / Generic Name", "Manufacturer", "Dosage Form", "Units Per Pack",
            "HSN Code", "GST Percent", "Schedule", "Storage", "Reorder Level", "Barcode", "Patient Group");
    private static final List<String> STOCK_IMPORT_HEADERS = List.of(
            "Medicine Name", "Salt / Generic Name", "Batch No", "Mfg Date", "Expiry Date", "Packs", "Free Packs",
            "Purchase Rate/Pack", "MRP/Pack");
    private static final Set<String> REQUIRED_IMPORT_HEADERS = Set.of("brandname", "unitsperpack", "gstpercent", "schedule");
    private static final int MAX_IMPORT_ROWS = 500;
    private static final long MAX_IMPORT_BYTES = 10 * 1024 * 1024;
    private final MedicineRepository repo;
    private final MongoTemplate mongo;
    private final AuditService audit;
    private final Validator validator;

    public List<Medicine> search(String q, int limit, PatientGroup patientGroup) {
        List<Criteria> filters = new ArrayList<>();
        filters.add(where("active").is(true));
        if (patientGroup == PatientGroup.PEDIATRIC || patientGroup == PatientGroup.ADULT) {
            filters.add(where("patientGroup").in(patientGroup, PatientGroup.BOTH));
        }
        if (q != null && !q.isBlank()) {
            Pattern p = Pattern.compile(Pattern.quote(q.trim()), Pattern.CASE_INSENSITIVE);
            filters.add(new Criteria().orOperator(
                    where("brandName").regex(p), where("genericName").regex(p), where("barcode").is(q.trim())));
        }
        Criteria c = new Criteria().andOperator(filters.toArray(Criteria[]::new));
        return mongo.find(query(c).with(Sort.by("brandName")).limit(limit), Medicine.class);
    }

    public Medicine get(String id) {
        return repo.findById(id).orElseThrow(() -> ApiException.notFound("Medicine not found"));
    }

    public Medicine create(MedicineRequest r) {
        Medicine m = apply(new Medicine(), r);
        m.setActive(true);
        m = repo.save(m);
        if (setDosingRuleMedicineIds(m)) m = repo.save(m);
        audit.log("CREATE", "Medicine", m.getId(), m.getBrandName());
        return m;
    }

    public Medicine update(String id, MedicineRequest r) {
        Medicine m = apply(get(id), r);
        setDosingRuleMedicineIds(m);
        m = repo.save(m);
        audit.log("UPDATE", "Medicine", id, m.getBrandName());
        return m;
    }

    public byte[] medicineImportTemplate() {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Sheet medicines = workbook.createSheet("Medicines");
            Row header = medicines.createRow(0);
            var headerStyle = workbook.createCellStyle();
            var headerFont = workbook.createFont();
            headerFont.setBold(true);
            headerStyle.setFont(headerFont);
            for (int i = 0; i < IMPORT_HEADERS.size(); i++) {
                Cell cell = header.createCell(i);
                cell.setCellValue(IMPORT_HEADERS.get(i));
                cell.setCellStyle(headerStyle);
                medicines.setColumnWidth(i, 22 * 256);
            }
            var barcodeStyle = workbook.createCellStyle();
            barcodeStyle.setDataFormat(workbook.createDataFormat().getFormat("@"));
            medicines.setDefaultColumnStyle(IMPORT_HEADERS.indexOf("Barcode"), barcodeStyle);
            medicines.createFreezePane(0, 1);
            DataValidationHelper validationHelper = medicines.getDataValidationHelper();
            DataValidationConstraint schedules = validationHelper.createExplicitListConstraint(
                    SCHEDULES.stream().map(schedule -> "OTC".equals(schedule) ? "Available" : schedule)
                            .sorted().toArray(String[]::new));
            medicines.addValidationData(validationHelper.createValidation(schedules,
                    new CellRangeAddressList(1, MAX_IMPORT_ROWS, IMPORT_HEADERS.indexOf("Schedule"), IMPORT_HEADERS.indexOf("Schedule"))));
            DataValidationConstraint storageOptions = validationHelper.createExplicitListConstraint(
                    STORAGE_OPTIONS.stream().sorted().toArray(String[]::new));
            medicines.addValidationData(validationHelper.createValidation(storageOptions,
                    new CellRangeAddressList(1, MAX_IMPORT_ROWS, IMPORT_HEADERS.indexOf("Storage"), IMPORT_HEADERS.indexOf("Storage"))));
            DataValidationConstraint gstRates = validationHelper.createExplicitListConstraint(
                    GST_RATES.stream().map(BigDecimal::toPlainString).toArray(String[]::new));
            medicines.addValidationData(validationHelper.createValidation(gstRates,
                    new CellRangeAddressList(1, MAX_IMPORT_ROWS, IMPORT_HEADERS.indexOf("GST Percent"), IMPORT_HEADERS.indexOf("GST Percent"))));
            DataValidationConstraint patientGroups = validationHelper.createExplicitListConstraint(
                    java.util.Arrays.stream(PatientGroup.values()).map(PatientGroup::name).toArray(String[]::new));
            medicines.addValidationData(validationHelper.createValidation(patientGroups,
                    new CellRangeAddressList(1, MAX_IMPORT_ROWS, IMPORT_HEADERS.indexOf("Patient Group"), IMPORT_HEADERS.indexOf("Patient Group"))));

            Sheet stock = workbook.createSheet("Stock");
            Row stockHeader = stock.createRow(0);
            var stockHeaderStyle = workbook.createCellStyle();
            stockHeaderStyle.setFont(headerFont);
            for (int i = 0; i < STOCK_IMPORT_HEADERS.size(); i++) {
                Cell cell = stockHeader.createCell(i);
                cell.setCellValue(STOCK_IMPORT_HEADERS.get(i));
                cell.setCellStyle(stockHeaderStyle);
                stock.setColumnWidth(i, 22 * 256);
            }
            var dateStyle = workbook.createCellStyle();
            dateStyle.setDataFormat(workbook.createDataFormat().getFormat("dd mmm yyyy"));
            stock.setDefaultColumnStyle(3, dateStyle);
            stock.setDefaultColumnStyle(4, dateStyle);
            stock.createFreezePane(0, 1);

            Sheet instructions = workbook.createSheet("Instructions");
            String[] notes = {
                    "Enter one medicine per row on the Medicines sheet. Do not change the header row.",
                    "Required: Brand Name, Units Per Pack, GST Percent, and Schedule.",
                    "Optional: Salt / Generic Name (the active ingredient, not the brand), Manufacturer, Dosage Form, HSN Code, Storage, Reorder Level, Barcode, and Patient Group.",
                    "Allowed schedules: Available (stored as OTC), G, H, H1, X, NDPS.",
                    "Allowed patient groups: PEDIATRIC, ADULT, BOTH. Leave Patient Group blank if it is not classified.",
                    "Allowed GST Percent: 0, 5, 12, 18, 28.",
                    "Allowed storage values: ROOM, COLD, PROTECT_LIGHT. Blank storage defaults to ROOM; blank reorder level defaults to 0.",
                    "The Stock sheet is for bulk supplier invoice imports. Use Purchases > Import stock Excel, select one supplier and enter the supplier invoice details.",
                    "Stock sheet columns: Medicine Name, Salt / Generic Name, Batch No, Mfg Date, Expiry Date, Packs, Free Packs, Purchase Rate/Pack, MRP/Pack. Salt / Generic Name is optional and is saved when a missing medicine is created.",
                    "For stock imports, missing medicines can be created automatically by an Admin or Manager. New medicines default to OTC; review and set the correct schedule on Medicines before dispensing.",
                    "Import medicines reads the Medicines sheet only; Import stock Excel reads the Stock sheet only. Each import updates its own records.",
                    "Up to 500 rows per sheet. Medicine imports reject duplicate barcode or matching medicine details; stock imports reject the entire invoice if any row is invalid."
            };
            for (int i = 0; i < notes.length; i++) {
                instructions.createRow(i).createCell(0).setCellValue(notes[i]);
            }
            instructions.setColumnWidth(0, 110 * 256);
            workbook.write(output);
            return output.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not create the medicine import template", e);
        }
    }

    public MedicineImportResponse importExcel(MultipartFile file) {
        if (file == null || file.isEmpty()) throw ApiException.bad("Choose an Excel workbook to import.");
        if (file.getSize() > MAX_IMPORT_BYTES) throw ApiException.bad("Excel workbook must be 10 MB or smaller.");

        try (var input = file.getInputStream(); var workbook = WorkbookFactory.create(input)) {
            if (workbook.getNumberOfSheets() == 0) throw ApiException.bad("The Excel workbook has no sheets.");
            Sheet sheet = workbook.getSheet("Medicines");
            if (sheet == null) sheet = workbook.getSheetAt(0);
            if (sheet.getLastRowNum() > MAX_IMPORT_ROWS)
                throw ApiException.bad("Excel workbook can contain at most " + MAX_IMPORT_ROWS + " medicine rows.");
            DataFormatter formatter = new DataFormatter();
            FormulaEvaluator evaluator = workbook.getCreationHelper().createFormulaEvaluator();
            Row headerRow = sheet.getRow(0);
            if (headerRow == null) throw ApiException.bad("The medicine header row is missing.");

            Map<String, Integer> columns = readHeaderColumns(headerRow, formatter, evaluator);
            Set<String> missingHeaders = new TreeSet<>(REQUIRED_IMPORT_HEADERS);
            missingHeaders.removeAll(columns.keySet());
            if (!missingHeaders.isEmpty())
                throw ApiException.bad("Missing required columns: " + String.join(", ", missingHeaders));

            int dataRows = 0;
            for (int rowIndex = 1; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
                Row row = sheet.getRow(rowIndex);
                if (row != null && !isBlankRow(row, formatter, evaluator) && ++dataRows > MAX_IMPORT_ROWS)
                    throw ApiException.bad("Excel workbook can contain at most " + MAX_IMPORT_ROWS + " medicine rows.");
            }
            if (dataRows == 0) throw ApiException.bad("The workbook contains no medicine rows.");

            Set<String> existingBarcodes = new HashSet<>();
            Set<String> existingDetails = new HashSet<>();
            for (Medicine medicine : repo.findAll()) {
                existingDetails.add(medicineDetailsKey(medicine));
                if (medicine.getBarcode() != null && !medicine.getBarcode().isBlank())
                    existingBarcodes.add(normalized(medicine.getBarcode()));
            }
            List<String> errors = new ArrayList<>();
            int imported = 0;

            for (int rowIndex = 1; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
                Row row = sheet.getRow(rowIndex);
                if (row == null || isBlankRow(row, formatter, evaluator)) continue;
                int displayRow = rowIndex + 1;
                MedicineRequest request;
                try {
                    request = readMedicineRequest(row, columns, formatter, evaluator);
                } catch (IllegalArgumentException e) {
                    errors.add("Row " + displayRow + ": " + e.getMessage());
                    continue;
                }

                List<String> validationErrors = validator.validate(request).stream()
                        .map(v -> v.getPropertyPath() + " " + v.getMessage()).distinct().sorted().toList();
                if (!validationErrors.isEmpty()) {
                    errors.add("Row " + displayRow + ": " + String.join(", ", validationErrors));
                    continue;
                }
                if (!SCHEDULES.contains(request.schedule())) {
                    errors.add("Row " + displayRow + ": Schedule must be one of " + String.join(", ", SCHEDULES));
                    continue;
                }
                if (!STORAGE_OPTIONS.contains(request.storage())) {
                    errors.add("Row " + displayRow + ": Storage must be ROOM, COLD, or PROTECT_LIGHT.");
                    continue;
                }
                if (GST_RATES.stream().noneMatch(rate -> rate.compareTo(request.gstPercent()) == 0)) {
                    errors.add("Row " + displayRow + ": GST Percent must be 0, 5, 12, 18, or 28.");
                    continue;
                }
                String details = medicineDetailsKey(request);
                String barcode = request.barcode() == null ? "" : normalized(request.barcode());
                if (existingDetails.contains(details) || (!barcode.isEmpty() && existingBarcodes.contains(barcode))) {
                    errors.add("Row " + displayRow + ": This medicine already exists (duplicate barcode or medicine details).");
                    continue;
                }
                create(request);
                existingDetails.add(details);
                if (!barcode.isEmpty()) existingBarcodes.add(barcode);
                imported++;
            }
            return new MedicineImportResponse(imported, errors.size(), errors);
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

    private static MedicineRequest readMedicineRequest(Row row, Map<String, Integer> columns,
                                                       DataFormatter formatter, FormulaEvaluator evaluator) {
        String brandName = value(row, columns, "brandname", formatter, evaluator);
        String genericName = optional(value(row, columns, "genericname", formatter, evaluator));
        String manufacturer = optional(value(row, columns, "manufacturer", formatter, evaluator));
        String dosageForm = optional(value(row, columns, "dosageform", formatter, evaluator));
        String unitsText = value(row, columns, "unitsperpack", formatter, evaluator);
        if (unitsText.isEmpty()) throw new IllegalArgumentException("Units Per Pack is required.");
        int unitsPerPack = parseWholeNumber(unitsText, "Units Per Pack");
        String hsnCode = optional(value(row, columns, "hscode", formatter, evaluator));
        String gstText = value(row, columns, "gstpercent", formatter, evaluator);
        if (gstText.isEmpty()) throw new IllegalArgumentException("GST Percent is required.");
        BigDecimal gstPercent = parseDecimal(gstText, "GST Percent");
        String scheduleText = value(row, columns, "schedule", formatter, evaluator).trim().toUpperCase(Locale.ROOT);
        String schedule = "AVAILABLE".equals(scheduleText) ? "OTC" : scheduleText;
        String storageText = value(row, columns, "storage", formatter, evaluator);
        String storage = storageText.isEmpty() ? "ROOM" : storageText.toUpperCase(Locale.ROOT);
        String reorderText = value(row, columns, "reorderlevel", formatter, evaluator);
        int reorderLevel = reorderText.isEmpty() ? 0 : parseWholeNumber(reorderText, "Reorder Level");
        String barcode = optional(value(row, columns, "barcode", formatter, evaluator));
        String patientGroupText = value(row, columns, "patientgroup", formatter, evaluator);
        PatientGroup patientGroup = null;
        if (!patientGroupText.isBlank()) {
            try {
                patientGroup = PatientGroup.valueOf(patientGroupText.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Patient Group must be PEDIATRIC, ADULT, or BOTH.");
            }
        }
        return new MedicineRequest(brandName, genericName, manufacturer, dosageForm, unitsPerPack,
                hsnCode, gstPercent, schedule, storage, reorderLevel, barcode, patientGroup, null);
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
            case "brand" -> "brandname";
            case "saltgenericname" -> "genericname";
            case "hsn" -> "hscode";
            case "gst" -> "gstpercent";
            case "reorderat" -> "reorderlevel";
            default -> normalized;
        };
    }

    private static String optional(String value) { return value.isBlank() ? null : value; }

    private static int parseWholeNumber(String value, String label) {
        try {
            return new BigDecimal(value.replace(",", "")).intValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            throw new IllegalArgumentException(label + " must be a whole number.");
        }
    }

    private static BigDecimal parseDecimal(String value, String label) {
        try {
            return new BigDecimal(value.replace("%", "").replace(",", "").trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(label + " must be a number.");
        }
    }

    private static String medicineDetailsKey(Medicine medicine) {
        return medicineDetailsKey(medicine.getBrandName(), medicine.getGenericName(), medicine.getManufacturer(),
                medicine.getDosageForm(), medicine.getUnitsPerPack());
    }

    private static String medicineDetailsKey(MedicineRequest medicine) {
        return medicineDetailsKey(medicine.brandName(), medicine.genericName(), medicine.manufacturer(),
                medicine.dosageForm(), medicine.unitsPerPack());
    }

    private static String medicineDetailsKey(String brand, String generic, String manufacturer,
                                             String dosageForm, int unitsPerPack) {
        return normalized(brand) + "|" + normalized(generic) + "|" + normalized(manufacturer)
                + "|" + normalized(dosageForm) + "|" + unitsPerPack;
    }

    private static String normalized(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    public void deactivate(String id) {
        Medicine m = get(id);
        m.setActive(false);
        repo.save(m);
        audit.log("DEACTIVATE", "Medicine", id, m.getBrandName());
    }

    private Medicine apply(Medicine m, MedicineRequest r) {
        if (!SCHEDULES.contains(r.schedule())) throw ApiException.bad("Schedule must be one of " + SCHEDULES);
        m.setPatientGroup(r.patientGroup());
        if (r.dosingRules() != null) m.setDosingRules(mapDosingRules(r.dosingRules(), m.getId()));
        m.setBrandName(r.brandName().trim());
        m.setGenericName(r.genericName());
        m.setManufacturer(r.manufacturer());
        m.setDosageForm(r.dosageForm());
        m.setUnitsPerPack(r.unitsPerPack());
        m.setHsnCode(r.hsnCode());
        m.setGstPercent(r.gstPercent());
        m.setSchedule(r.schedule());
        m.setStorage(r.storage() == null ? "ROOM" : r.storage());
        m.setReorderLevel(r.reorderLevel());
        m.setBarcode(r.barcode());
        return m;
    }

    private static List<DosingRule> mapDosingRules(List<DosingRuleRequest> requests, String medicineId) {
        return requests.stream().map(rule -> {
            if (rule.group() == null || rule.doseType() == null)
                throw ApiException.bad("Each dosing rule must include a patient group and dose type.");
            if (!validRange(rule.minAgeMonths(), rule.maxAgeMonths())
                    || !validRange(rule.minWeightKg(), rule.maxWeightKg()))
                throw ApiException.bad("Dosing rule minimum values cannot exceed their maximum values.");
            if (rule.minAgeMonths() != null && rule.minAgeMonths() < 0
                    || rule.maxAgeMonths() != null && rule.maxAgeMonths() < 0
                    || rule.minWeightKg() != null && rule.minWeightKg() < 0
                    || rule.maxWeightKg() != null && rule.maxWeightKg() < 0
                    || rule.maxDailyDoseMg() != null && rule.maxDailyDoseMg() <= 0
                    || rule.timesPerDay() != null && rule.timesPerDay() <= 0)
                throw ApiException.bad("Dosing rule age, weight, maximum dose, and frequency values are invalid.");
            if (rule.doseType() == DoseType.WEIGHT_BASED
                    && (rule.doseMgPerKg() == null || rule.doseMgPerKg() <= 0 || rule.fixedDoseMg() != null))
                throw ApiException.bad("Weight-based rules require a positive mg/kg value.");
            if (rule.doseType() == DoseType.FIXED
                    && (rule.fixedDoseMg() == null || rule.fixedDoseMg() <= 0 || rule.doseMgPerKg() != null))
                throw ApiException.bad("Fixed-dose rules require a positive fixed dose in mg.");
            return DosingRule.builder()
                    .id(java.util.UUID.randomUUID().toString())
                    .medicineId(medicineId)
                    .group(rule.group())
                    .minAgeMonths(rule.minAgeMonths())
                    .maxAgeMonths(rule.maxAgeMonths())
                    .minWeightKg(rule.minWeightKg())
                    .maxWeightKg(rule.maxWeightKg())
                    .doseType(rule.doseType())
                    .doseMgPerKg(rule.doseMgPerKg())
                    .fixedDoseMg(rule.fixedDoseMg())
                    .maxDailyDoseMg(rule.maxDailyDoseMg())
                    .timesPerDay(rule.timesPerDay())
                    .build();
        }).toList();
    }

    private static boolean validRange(Number min, Number max) {
        return min == null || max == null || min.doubleValue() <= max.doubleValue();
    }

    private static boolean setDosingRuleMedicineIds(Medicine medicine) {
        if (medicine.getDosingRules() == null || medicine.getDosingRules().isEmpty()) return false;
        medicine.getDosingRules().forEach(rule -> rule.setMedicineId(medicine.getId()));
        return true;
    }
}
