package com.medora.kafka.medoraAI.bill;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Upload a bill (PDF or image) and get all its details back as structured data. */
@RestController
@RequestMapping("/api/bills")
public class BillExtractionController {
	private static final Set<String> ALLOWED = Set.of("pdf", "png", "jpg", "jpeg", "webp", "bmp", "tif", "tiff", "gif");

	private final BillTextReader reader;
	private final BillAiExtractor ai;

	public BillExtractionController(BillTextReader reader, BillAiExtractor ai) {
		this.reader = reader;
		this.ai = ai;
	}

	@PostMapping(value = "/extract", consumes = "multipart/form-data")
	public Map<String, Object> extract(@RequestParam("file") MultipartFile file) throws IOException {
		if (file == null || file.isEmpty()) throw new BillExtractionException(HttpStatus.BAD_REQUEST, "Choose a bill file to upload.");
		String name = file.getOriginalFilename() == null ? "bill" : file.getOriginalFilename();
		String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
		if (!ALLOWED.contains(ext)) {
			throw new BillExtractionException(HttpStatus.BAD_REQUEST, "Upload a PDF or an image (JPG, PNG, WEBP).");
		}
		long started = System.currentTimeMillis();
		byte[] bytes = file.getBytes();
		String type = file.getContentType();
		List<String> notes = new ArrayList<>();
		String method;
		String rawText = null;
		int pages = 1;
		JsonNode bill;

		String layer = BillTextReader.isPdf(name, type) ? reader.pdfTextLayer(bytes) : null;
		if (layer != null) {
			// digital PDF: the printed text is exact, the text model is enough
			bill = normalise(ai.extract(layer));
			rawText = layer;
			method = "PDF text + " + "local AI";
			BillLineFiller.fill(bill, layer);
		} else {
			// photo or scanned PDF: the local vision model reads the image itself
			JsonNode vision = null;
			try {
				List<byte[]> images = reader.pageImages(bytes, name, type, 3);
				pages = images.size();
				vision = mergePages(images.stream().map(ai::extractFromImage).toList());
			} catch (BillAiExtractor.VisionModelMissing e) {
				notes.add("For much better accuracy on photos, download the vision model once: ollama pull " + ai.visionModel());
			}
			if (vision != null) {
				bill = normalise(vision);
				method = "Local vision AI (" + ai.visionModel() + ")";
				if (hasGaps(bill)) {
					// fill any missing batch / HSN from the OCR text of the same bill
					try {
						BillTextReader.Result ocr = reader.read(bytes, name, type);
						rawText = ocr.text();
						BillLineFiller.fill(bill, rawText);
					} catch (BillExtractionException ignored) { /* OCR is only a helper here */ }
				}
			} else {
				BillTextReader.Result text = reader.read(bytes, name, type);
				if (text.text().replaceAll("\\s+", "").length() < 10) {
					throw new BillExtractionException(HttpStatus.UNPROCESSABLE_ENTITY,
							"No readable text was found on this bill. Upload a clearer, straight photo or the original PDF.");
				}
				pages = text.pages();
				rawText = text.text();
				bill = normalise(ai.extract(rawText));
				BillLineFiller.fill(bill, rawText);
				method = text.method() + " + local AI";
			}
		}

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("fileName", name);
		out.put("method", method);
		out.put("pages", pages);
		out.put("bill", bill);
		List<String> w = warnings(bill);
		w.addAll(notes);
		out.put("warnings", w);
		out.put("rawText", rawText == null ? "" : rawText.length() > 8000 ? rawText.substring(0, 8000) : rawText);
		out.put("seconds", Math.round((System.currentTimeMillis() - started) / 100.0) / 10.0);
		return out;
	}

	/** Items of all pages together; the bill total from the last page that has one. */
	static JsonNode mergePages(List<JsonNode> pages) {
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
		return out;
	}

	private static boolean hasGaps(JsonNode bill) {
		for (JsonNode it : bill.path("items")) {
			if (it.path("batchNo").asText("").isBlank() || it.path("hsn").asText("").isBlank()) return true;
		}
		return false;
	}

	static final String[] ITEM_FIELDS = {"qty", "freeQty", "itemName", "batchNo", "expiryDate", "hsn", "mrp", "sellRate"};
	private static final java.util.regex.Pattern HSN = java.util.regex.Pattern.compile("^\\d{4,8}$");

	/**
	 * Keeps only the standard fields, in a fixed shape, and fixes the common AI mix-up where the
	 * HSN code (e.g. 30049011) lands in the quantity column.
	 */
	static JsonNode normalise(JsonNode raw) {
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
			default -> new String[0];
		};
		for (String n : names) if (it.hasNonNull(n)) return it.get(n);
		return null;
	}

	/** Simple sanity checks so the user knows what to double-check. */
	static List<String> warnings(JsonNode bill) {
		List<String> w = new ArrayList<>();
		JsonNode items = bill.path("items");
		if (!items.isArray() || items.isEmpty()) w.add("No item lines were found. Check the bill text below.");
		if (num(bill.path("invoiceTotal")) == null) w.add("Total Amount (bill total) was not found on the bill.");
		int missingQty = 0, missingBatch = 0;
		if (items.isArray()) for (JsonNode it : items) {
			if (num(it.path("qty")) == null) missingQty++;
			if (it.path("batchNo").asText("").isBlank()) missingBatch++;
		}
		if (missingQty > 0) w.add(missingQty + " item(s) have no quantity - please check them.");
		if (missingBatch > 0) w.add(missingBatch + " item(s) have no batch number.");
		return w;
	}

	private static BigDecimal num(JsonNode n) {
		if (n == null || n.isNull() || n.isMissingNode()) return null;
		if (n.isNumber()) return n.decimalValue();
		java.util.regex.Matcher m = java.util.regex.Pattern.compile("-?\\d+(\\.\\d+)?").matcher(n.asText("").replace(",", ""));
		return m.find() ? new BigDecimal(m.group()) : null;
	}

	@ExceptionHandler(BillExtractionException.class)
	public ProblemDetail handle(BillExtractionException e) {
		ProblemDetail pd = ProblemDetail.forStatusAndDetail(e.getStatus(), e.getMessage());
		pd.setTitle("Bill could not be read");
		return pd;
	}
}
