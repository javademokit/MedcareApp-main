package com.medora.kafka.medoraAI.bill;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Sends the bill text to the local Ollama model and gets the fields back as JSON. */
@Component
public class BillAiExtractor {
	private static final Logger log = LoggerFactory.getLogger(BillAiExtractor.class);
	private static final int MAX_TEXT = 12000;

	@Value("${spring.ai.ollama.base-url:http://localhost:11434}")
	private String ollamaBaseUrl;

	@Value("${medora.bill.model:${spring.ai.ollama.chat.model:llama3.2}}")
	private String model;

	@Value("${medora.bill.timeout-seconds:180}")
	private int timeoutSeconds;

	/** Local Ollama vision model that reads the bill photo directly. */
	@Value("${medora.bill.vision-model:qwen2.5vl:7b}")
	private String visionModel;

	@Value("${medora.bill.vision-timeout-seconds:300}")
	private int visionTimeoutSeconds;

	/** Thrown when the vision model is not downloaded, so the caller can fall back to OCR. */
	public static class VisionModelMissing extends RuntimeException {
		public VisionModelMissing(String model) { super(model); }
	}

	public String visionModel() { return visionModel; }

	/** Sends one bill image to the local vision model and gets the standard fields back. */
	public JsonNode extractFromImage(byte[] jpeg) {
		ObjectNode body = mapper.createObjectNode();
		body.put("model", visionModel);
		body.put("stream", false);
		body.put("format", "json");
		body.set("options", mapper.valueToTree(Map.of("temperature", 0, "num_ctx", 8192)));
		ObjectNode user = mapper.createObjectNode();
		user.put("role", "user");
		user.put("content", "Read every product line of the bill in this image (look carefully at the Batch, Exp, HSN, MRP "
				+ "and Rate columns, and the grand total at the bottom) and return the JSON.");
		user.putArray("images").add(java.util.Base64.getEncoder().encodeToString(jpeg));
		body.set("messages", mapper.createArrayNode()
				.add(mapper.valueToTree(Map.of("role", "system", "content", PROMPT)))
				.add(user));
		return call(body, visionTimeoutSeconds, visionModel, true);
	}

	private final ObjectMapper mapper = new ObjectMapper();
	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

	static final String PROMPT = """
			You read pharmacy / medical bills and supplier invoices (mostly from India). Every bill has a different layout,
			but you must always return the SAME fields. Return ONLY one JSON object:
			{
			  "items": [
			    { "qty": number or null, "freeQty": number or null, "itemName": "", "batchNo": "",
			      "expiryDate": "", "hsn": "", "mrp": number or null, "sellRate": number or null }
			  ],
			  "invoiceTotal": number or null
			}
			How to map the bill's columns (headings differ from bill to bill):
			- qty: Qty, Quantity, Qnty, Pcs, Units sold/billed.
			- freeQty: Free, F.Qty, FQty, Fr, Sch, Scheme, Bonus. Use 0 or null when there is no free quantity.
			- itemName: Product, Item, Description, Particulars, Medicine name (include pack/strength text, e.g. "SARIDON TAB 10'S").
			- batchNo: Batch, B.No, Batch No, Lot.
			- expiryDate: Exp, Expiry, Exp.Dt (keep as printed, e.g. 06/28 or 30-06-2028).
			- hsn: HSN, HSN Code, HSN/SAC - a 4 to 8 digit code such as 30049011. It is NEVER the quantity.
			- mrp: MRP, M.R.P.
			- sellRate: S.Rate, Sale Rate, Selling Rate, Rate, PTR, Price (the per-unit price the customer/retailer is charged; not MRP, not the line amount).
			- batchNo is printed on almost every pharma bill line, usually just before the expiry date (e.g. 3CD1350, NIH02605, GUTC28071). Always fill it.
			- invoiceTotal: the overall bill amount - Grand Total, Invoice Amount, Net Amount, Net Payable, Bill Amt, Total Amount (the final amount to pay, after tax and round-off). Not a single item's value.
			Rules:
			- One entry per product line. Never add tax, discount, total or summary lines as items.
			- Copy values exactly as printed; numbers without currency symbols or commas (1,250.00 -> 1250.00).
			- Use null or "" when a value is not on the bill. Never invent or calculate values.
			""";

	public JsonNode extract(String billText) {
		return extractText(billText);
	}

	private JsonNode extractText(String billText) {
		String text = billText.length() > MAX_TEXT ? billText.substring(0, MAX_TEXT) : billText;
		ObjectNode body = mapper.createObjectNode();
		body.put("model", model);
		body.put("stream", false);
		body.put("format", "json");
		body.set("options", mapper.valueToTree(Map.of("temperature", 0)));
		body.set("messages", mapper.valueToTree(List.of(
				Map.of("role", "system", "content", PROMPT),
				Map.of("role", "user", "content", "BILL TEXT:\n" + text))));
		return call(body, timeoutSeconds, model, false);
	}

	private JsonNode call(ObjectNode body, int timeout, String usedModel, boolean vision) {
		HttpResponse<String> res;
		try {
			HttpRequest req = HttpRequest.newBuilder(URI.create(ollamaBaseUrl.replaceAll("/+$", "") + "/api/chat"))
					.timeout(Duration.ofSeconds(timeout))
					.header("Content-Type", "application/json")
					.POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
					.build();
			res = http.send(req, HttpResponse.BodyHandlers.ofString());
		} catch (java.net.http.HttpTimeoutException e) {
			throw new BillExtractionException(HttpStatus.GATEWAY_TIMEOUT, "The AI took too long to read this bill. Try again, or upload a clearer/smaller file.");
		} catch (IOException e) {
			throw new BillExtractionException(HttpStatus.SERVICE_UNAVAILABLE,
					"The AI (Ollama) is not running. Start the Ollama app or run: ollama serve");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new BillExtractionException(HttpStatus.SERVICE_UNAVAILABLE, "Bill reading was interrupted.");
		}
		if (res.statusCode() == 404 || (res.statusCode() / 100 != 2 && res.body() != null && res.body().contains("not found"))) {
			if (vision) throw new VisionModelMissing(usedModel);
			throw new BillExtractionException(HttpStatus.SERVICE_UNAVAILABLE,
					"The AI model '" + usedModel + "' is not downloaded. Run: ollama pull " + usedModel);
		}
		if (res.statusCode() / 100 != 2) {
			log.warn("Ollama returned {}: {}", res.statusCode(), res.body());
			throw new BillExtractionException(HttpStatus.BAD_GATEWAY, "The AI could not read this bill (Ollama error " + res.statusCode() + ").");
		}
		try {
			String content = mapper.readTree(res.body()).path("message").path("content").asText("");
			int a = content.indexOf('{'), b = content.lastIndexOf('}');
			if (a < 0 || b <= a) throw new IOException("no JSON object in reply");
			return mapper.readTree(content.substring(a, b + 1));
		} catch (IOException e) {
			log.warn("Could not parse AI reply for bill", e);
			throw new BillExtractionException(HttpStatus.BAD_GATEWAY, "The AI reply could not be understood. Please try again.");
		}
	}
}
