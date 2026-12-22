package com.pharmacy.bill;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Backup for the AI: when Batch no. or HSN is empty, find the item's own line in the bill text
 * and read the value from it. Bills print one product per line, usually
 * "... ITEM NAME ... BATCH  EXPIRY ... HSN ... MRP RATE ...".
 */
public final class BillLineFiller {
	private BillLineFiller() {}

	private static final Pattern EXPIRY = Pattern.compile("^(\\d{1,2}[/\\-.]\\d{2,4}|\\d{1,2}[/\\-.]\\d{1,2}[/\\-.]\\d{2,4}|(JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)[/\\-]?\\d{2,4})$", Pattern.CASE_INSENSITIVE);
	private static final Pattern HSN = Pattern.compile("^(\\d{8}|\\d{6}|\\d{4})$");
	private static final Pattern MONEY = Pattern.compile("^-?\\d{1,3}(,\\d{3})*(\\.\\d+)?$|^-?\\d+\\.\\d+$");
	private static final Pattern BATCH = Pattern.compile("^[A-Z0-9][A-Z0-9\\-/]{2,15}$");

	public static void fill(JsonNode bill, String text) {
		JsonNode items = bill.path("items");
		if (!items.isArray() || text == null) return;
		String[] lines = text.split("\\R");
		for (JsonNode n : items) {
			if (!(n instanceof ObjectNode it)) continue;
			boolean needBatch = blank(it.path("batchNo"));
			boolean needHsn = blank(it.path("hsn"));
			if (!needBatch && !needHsn) continue;
			String line = findLine(lines, it.path("itemName").asText(""));
			if (line == null) continue;
			List<String> tokens = tokensAfterName(line, it.path("itemName").asText(""));
			if (needHsn) {
				for (String t : tokens) if (HSN.matcher(t).matches() && t.length() >= 6) { it.put("hsn", t); break; }
			}
			if (needBatch) {
				String b = batch(tokens, it.path("hsn").asText(""), it.path("expiryDate").asText(""));
				if (b != null) it.put("batchNo", b);
			}
		}
	}

	/** The text line that holds this item: the one sharing the most leading characters of the name. */
	private static String findLine(String[] lines, String name) {
		String key = normal(name);
		if (key.length() < 3) return null;
		String probe = key.length() > 12 ? key.substring(0, 12) : key;
		for (String l : lines) if (normal(l).contains(probe)) return l;
		String first = key.split(" ")[0];
		if (first.length() < 4) return null;
		for (String l : lines) if (normal(l).contains(first)) return l;
		return null;
	}

	/** Tokens printed after the item name on its line (batch, expiry, HSN, prices come after the name). */
	private static List<String> tokensAfterName(String line, String name) {
		String upper = line.toUpperCase(Locale.ROOT);
		String[] words = name.toUpperCase(Locale.ROOT).trim().split("\\s+");
		int cut = 0;
		for (String w : words) {
			if (w.length() < 2) continue;
			int i = upper.indexOf(w, cut);
			if (i >= 0) cut = i + w.length();
		}
		List<String> out = new ArrayList<>();
		for (String t : upper.substring(cut).split("[\\s|]+")) {
			String c = t.replaceAll("^[^A-Z0-9]+|[^A-Z0-9]+$", "");
			if (!c.isEmpty()) out.add(c);
		}
		return out;
	}

	private static String batch(List<String> tokens, String hsn, String expiry) {
		// 1) the token just before the expiry date is almost always the batch
		for (int i = 1; i < tokens.size(); i++) {
			if (EXPIRY.matcher(tokens.get(i)).matches() || tokens.get(i).equals(expiry.toUpperCase(Locale.ROOT))) {
				String b = tokens.get(i - 1);
				if (looksLikeBatch(b, hsn)) return b;
				// an all-digit batch (e.g. 26490855) is fine here when the item's HSN is already known and different
				if (!hsn.isBlank() && !b.equals(hsn) && b.matches("\\d{5,12}")) return b;
			}
		}
		// 2) some bills print Batch then HSN (e.g. "C0926031 30049011"): take the token just before the HSN
		if (!hsn.isBlank()) {
			for (int i = 1; i < tokens.size(); i++) {
				if (tokens.get(i).equals(hsn)) {
					String b = tokens.get(i - 1);
					if (looksLikeBatch(b, hsn) || b.matches("[A-Z]{0,4}\\d{5,12}")) return b;
				}
			}
		}
		// 3) otherwise the first letter+digit code that is not HSN, expiry or a price
		for (String t : tokens) if (looksLikeBatch(t, hsn) && t.matches(".*[A-Z].*") && t.matches(".*\\d.*")) return t;
		return null;
	}

	private static boolean looksLikeBatch(String t, String hsn) {
		if (!BATCH.matcher(t).matches()) return false;
		if (t.equals(hsn) || HSN.matcher(t).matches()) return false;
		if (EXPIRY.matcher(t).matches() || MONEY.matcher(t).matches()) return false;
		if (t.matches("\\d{1,3}")) return false; // quantities
		if (t.matches("(TAB|TABS|CAP|CAPS|SYP|INJ|ML|MG|GM|GMS|NOS|PCS|STRIP|BOX|CREAM|GEL|DROPS)")) return false;
		return true;
	}

	private static String normal(String s) {
		return s == null ? "" : s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9 ]", " ").replaceAll("\\s+", " ").trim();
	}

	private static boolean blank(JsonNode n) {
		return n == null || n.isNull() || n.asText("").isBlank();
	}
}
