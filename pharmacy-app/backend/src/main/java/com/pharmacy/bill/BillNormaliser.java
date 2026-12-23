package com.pharmacy.bill;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

/** Turns the AI's reply into the standard bill fields (same rules as the tested Medora AI bill reader). */
public final class BillNormaliser {
	private BillNormaliser() {}

	private static final String[] HEADER_FIELDS = {"invoiceNo", "invoiceDate"};

	/** Items of all pages together; the bill total from the last page that has one. */
	public static JsonNode mergePages(List<JsonNode> pages) {
		com.fasterxml.jackson.databind.ObjectMapper m = new com.fasterxml.jackson.databind.ObjectMapper();
		com.fasterxml.jackson.databind.node.ObjectNode out = m.createObjectNode();
		com.fasterxml.jackson.databind.node.ArrayNode items = out.putArray("items");
		JsonNode total = null;
		for (JsonNode p : pages) {
			if (p.path("items").isArray()) p.path("items").forEach(items::add);
			JsonNode t = p.get("invoiceTotal");
			if (t != null && !t.isNull() && !t.asText("").isBlank()) total = t;
		}
		out.set("invoiceTotal", total == null ? m.nullNode() : total);
		for (String f : HEADER_FIELDS) {
			for (JsonNode p : pages) {
				if (!p.path(f).asText("").isBlank() && !p.path(f).isNull()) { out.set(f, p.get(f)); break; }
			}
		}
		return out;
	}

	public static boolean hasGaps(JsonNode bill) {
		for (JsonNode it : bill.path("items")) {
			if (it.path("batchNo").asText("").isBlank() || it.path("hsn").asText("").isBlank()) return true;
		}
		return false;
	}

	static final String[] ITEM_FIELDS = {"qty", "freeQty", "itemName", "batchNo", "expiryDate", "hsn", "mrp", "sellRate", "lineAmount", "pack", "gst"};
	private static final java.util.regex.Pattern HSN = java.util.regex.Pattern.compile("^\\d{4,8}$");

	/**
	 * Keeps only the standard fields, in a fixed shape, and fixes the common AI mix-up where the
	 * HSN code (e.g. 30049011) lands in the quantity column.
	 */
	public static JsonNode normalise(JsonNode raw) {
		com.fasterxml.jackson.databind.ObjectMapper m = new com.fasterxml.jackson.databind.ObjectMapper();
		com.fasterxml.jackson.databind.node.ObjectNode out = m.createObjectNode();
		com.fasterxml.jackson.databind.node.ArrayNode items = out.putArray("items");
		JsonNode src = raw.path("items");
		if (src.isArray()) {
			for (JsonNode it : src) {
				com.fasterxml.jackson.databind.node.ObjectNode row = m.createObjectNode();
				for (String f : ITEM_FIELDS) {
					JsonNode v = it.get(f);
					if (v == null) v = alias(it, f);
					row.set(f, v == null || v.isMissingNode() ? m.nullNode() : v);
				}
				String qtyText = row.path("qty").asText("").replace(".0", "").trim();
				String hsnText = row.path("hsn").asText("").trim();
				if (HSN.matcher(qtyText).matches() && qtyText.length() >= 6 && (hsnText.isEmpty() || hsnText.equals(qtyText))) {
					row.put("hsn", qtyText);
					row.putNull("qty");
				}
				boolean empty = true;
				for (String f : ITEM_FIELDS) if (!row.path(f).isNull() && !row.path(f).asText("").isBlank()) { empty = false; break; }
				if (!empty && !row.path("itemName").asText("").isBlank()) items.add(row);
			}
		}
		JsonNode total = raw.get("invoiceTotal");
		if (total == null || total.isNull()) total = raw.get("totalAmount");
		out.set("invoiceTotal", total == null ? m.nullNode() : total);
		for (String f : HEADER_FIELDS) out.set(f, raw.hasNonNull(f) ? raw.get(f) : m.nullNode());
		return out;
	}

	/** Accepts the older / alternative key names the model sometimes uses. */
	private static JsonNode alias(JsonNode it, String field) {
		String[] names = switch (field) {
			case "qty" -> new String[]{"quantity", "Qty"};
			case "freeQty" -> new String[]{"free", "fqty", "freeQuantity", "scheme"};
			case "itemName" -> new String[]{"description", "item", "product", "name"};
			case "batchNo" -> new String[]{"batch", "batchNumber"};
			case "expiryDate" -> new String[]{"expiry", "exp"};
			case "hsn" -> new String[]{"hsnCode", "HSN"};
			case "sellRate" -> new String[]{"rate", "sRate", "saleRate", "sellingRate", "price"};
			case "pack" -> new String[]{"packing", "packSize"};
			case "gst" -> new String[]{"gstPercent", "tax", "gstRate"};
			case "lineAmount" -> new String[]{"lineAmount", "lineTotal", "totalAmt", "totalAmount", "netValue", "netAmt", "netAmount", "value", "amount", "amt", "total"};
			default -> new String[0];
		};
		for (String n : names) if (it.hasNonNull(n)) return it.get(n);
		// the same names as a bill prints them: "Net Value", "TOTAL_AMT", "Total Amt."
		for (String n : names) {
			var fields = it.fields();
			while (fields.hasNext()) {
				var e = fields.next();
				if (!e.getValue().isNull() && e.getKey().replaceAll("[^A-Za-z]", "").equalsIgnoreCase(n)) return e.getValue();
			}
		}
		return null;
	}

	/** The row total under whichever name the model returned it. */
	public static JsonNode lineAmount(JsonNode item) { return alias(item, "lineAmount"); }
}
