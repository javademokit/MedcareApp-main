package com.pharmacy.service;

import com.pharmacy.model.Supplier;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Compares the supplier printed on a bill with the supplier list, so a bill is not booked under the wrong supplier. */
final class SupplierCheck {
    private SupplierCheck() {}

    /** What the bill shows: the seller's name and GSTIN from a scan, or the whole text of a digital PDF. */
    record Printed(String name, String gstin, String text) {}

    /** The warning, and the listed supplier the bill seems to belong to (null when it is not in the list). */
    record Mismatch(String warning, String suggestedSupplierId) {}

    /** Words many suppliers share; they do not tell two suppliers apart. */
    private static final Set<String> COMMON = Set.of("PHARMA", "PHARMACY", "PHARMACEUTICAL", "PHARMACEUTICALS", "DISTRIBUTOR",
            "DISTRIBUTORS", "PRIVATE", "LIMITED", "PVT", "LTD", "LLP", "CO", "COMPANY", "AND", "THE", "SRI", "SHREE", "SHRI", "SREE",
            "NEW", "MEDICAL", "MEDICALS", "MEDISALES", "AGENCY", "AGENCIES", "SALES", "TRADERS", "TRADING", "ENTERPRISE", "ENTERPRISES",
            "DRUG", "DRUGS", "HEALTHCARE", "SURGICAL", "SURGICALS", "INDIA", "BANGALORE", "BENGALURU");

    /** Null when the bill fits the selected supplier or the printed supplier is unknown. */
    static Mismatch check(Printed printed, Supplier selected, List<Supplier> all) {
        if (printed == null || fits(printed, selected)) return null;
        Supplier other = all.stream().filter(s -> !Boolean.FALSE.equals(s.getActive()) && !selected.getId().equals(s.getId()))
                .filter(s -> fits(printed, s)).findFirst().orElse(null);
        if (other != null)
            return new Mismatch("Supplier check: this bill looks like it is from " + other.getName() + ", but "
                    + selected.getName() + " is selected.", other.getId());
        if (printed.name() == null || words(printed.name()).isEmpty()) return null;
        return new Mismatch("Supplier check: this bill looks like it is from " + printed.name().trim() + ", which is not in your supplier list, but "
                + selected.getName() + " is selected.", null);
    }

    private static boolean fits(Printed printed, Supplier supplier) {
        String gstin = code(supplier.getGstin());
        if (gstin.length() == 15 && (gstin.equals(code(printed.gstin())) || code(printed.text()).contains(gstin))) return true;
        List<String> own = words(supplier.getName());
        List<String> seen = words(printed.name() != null ? printed.name() : printed.text());
        if (own.isEmpty()) return code(printed.name() != null ? printed.name() : printed.text()).contains(code(supplier.getName()));
        return seen.stream().anyMatch(word -> alike(own.get(0), word));
    }

    private static List<String> words(String name) {
        return name == null ? List.of() : Arrays.stream(name.toUpperCase(Locale.ROOT).split("[^A-Z0-9]+"))
                .filter(word -> word.length() >= 3 && !COMMON.contains(word)).toList();
    }

    /** One misread letter is allowed in a longer word: MAHENDRA / MAHINDRA. */
    private static boolean alike(String a, String b) {
        if (a.equals(b)) return true;
        if (a.length() < 6 || a.length() != b.length()) return false;
        int off = 0;
        for (int i = 0; i < a.length(); i++) if (a.charAt(i) != b.charAt(i)) off++;
        return off == 1;
    }

    private static String code(String value) {
        return value == null ? "" : value.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }
}
