package com.pharmacy.service;

import com.pharmacy.model.Supplier;
import com.pharmacy.web.Dto.SupplierRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class SupplierValidation {
    private static final Set<String> STATE_CODES = Set.of(
            "01", "02", "03", "04", "05", "06", "07", "08", "09", "10",
            "11", "12", "13", "14", "15", "16", "17", "18", "19", "20",
            "21", "22", "23", "24", "25", "26", "27", "28", "29", "30",
            "31", "32", "33", "34", "35", "36", "37", "38", "97", "99");
    private static final String GSTIN_PATTERN = "^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z]{1}[1-9A-Z]{1}Z[0-9A-Z]{1}$";
    private static final String LICENCE_PATTERN = "^[A-Z0-9./ -]{5,30}$";
    private static final String PHONE_PATTERN = "^[6-9][0-9]{9}$";
    private static final String PAN_PATTERN = "^[A-Z]{5}[0-9]{4}[A-Z]$";

    private SupplierValidation() {}

    public static String normalizeName(String name) {
        return name == null ? "" : name.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    public static String normalizeGstin(String gstin) {
        return gstin == null ? "" : gstin.trim().toUpperCase(Locale.ROOT);
    }

    public static String normalizeLicence(String licence) {
        return licence == null ? "" : licence.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }

    public static String normalizePan(String pan) {
        return pan == null ? "" : pan.trim().toUpperCase(Locale.ROOT);
    }

    public static String panError(String pan) {
        String normalized = normalizePan(pan);
        if (!normalized.isBlank() && !normalized.matches(PAN_PATTERN))
            return "PAN must be 10 characters, e.g. ABCDE1234F.";
        return null;
    }

    public static String licenceError(String licence) {
        if (licence == null || !normalizeLicence(licence).matches(LICENCE_PATTERN))
            return "Drug licence number is required and must be 5-30 letters, numbers, spaces, /, - or ..";
        return null;
    }

    public static String normalizePhone(String phone) {
        if (phone == null) return "";
        String value = phone.trim().replaceAll("[\\s().-]", "");
        if (value.startsWith("+91")) value = value.substring(3);
        else if (value.startsWith("0091")) value = value.substring(4);
        value = value.replaceAll("\\D", "");
        if (value.length() == 12 && value.startsWith("91")) value = value.substring(2);
        if (value.length() == 11 && value.startsWith("0")) value = value.substring(1);
        return value;
    }

    public static String gstinError(String gstin) {
        if (gstin == null || gstin.isBlank()) return "GSTIN is required.";
        String normalized = normalizeGstin(gstin);
        if (!normalized.matches(GSTIN_PATTERN) || !STATE_CODES.contains(normalized.substring(0, 2)))
            return "GSTIN must be 15 characters, e.g. 29ABCDE1234F1Z5.";
        return null;
    }

    public static List<String> issues(Supplier supplier) {
        List<String> issues = new ArrayList<>();
        if (supplier.getName() == null || supplier.getName().isBlank()) issues.add("Supplier name is missing.");
        if (gstinError(supplier.getGstin()) != null) issues.add(gstinError(supplier.getGstin()));
        String phone = normalizePhone(supplier.getPhone());
        if (!phone.matches(PHONE_PATTERN)) issues.add("Phone must be a valid 10-digit Indian mobile number.");
        else if (!phone.equals(supplier.getPhone())) issues.add("Phone needs normalization to " + phone + ".");
        String licence = normalizeLicence(supplier.getDrugLicenceNo());
        if (!licence.matches(LICENCE_PATTERN))
            issues.add("Drug licence number must be 5-30 letters, numbers, spaces, /, - or ..");
        String panError = panError(supplier.getPanCardNo());
        if (panError != null) issues.add(panError);
        if (supplier.getAddress() == null || supplier.getAddress().isBlank()) issues.add("Supplier address is missing.");
        return issues;
    }

    public static String validate(SupplierRequest request) {
        if (request.name() == null || request.name().trim().isEmpty())
            return "Supplier name is required.";
        if (request.name().trim().length() > 150) return "Supplier name must be 150 characters or fewer.";
        String gstinError = gstinError(request.gstin());
        if (gstinError != null) return gstinError;
        String licenceError = licenceError(request.drugLicenceNo());
        if (licenceError != null) return licenceError;
        String panError = panError(request.panCardNo());
        if (panError != null) return panError;
        if (!normalizePhone(request.phone()).matches(PHONE_PATTERN))
            return "Phone must be a 10-digit Indian mobile number, e.g. 8095042235.";
        if (request.address() == null || request.address().isBlank()) return "Address is required.";
        if (request.email() != null && !request.email().isBlank()
                && !request.email().trim().matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"))
            return "Enter a valid email address.";
        return null;
    }

    public static int editDistance(String left, String right) {
        int[] previous = new int[right.length() + 1];
        for (int j = 0; j <= right.length(); j++) previous[j] = j;
        for (int i = 1; i <= left.length(); i++) {
            int[] current = new int[right.length() + 1];
            current[0] = i;
            for (int j = 1; j <= right.length(); j++) {
                int substitution = previous[j - 1] + (left.charAt(i - 1) == right.charAt(j - 1) ? 0 : 1);
                current[j] = Math.min(Math.min(previous[j] + 1, current[j - 1] + 1), substitution);
            }
            previous = current;
        }
        return previous[right.length()];
    }
}
