package com.pharmacy.bill;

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
	public static final int MAX_TEXT = 12000;

	@Value("${pharmacy.ai.local-bill.base-url:http://localhost:11434}")
	private String ollamaBaseUrl;

	@Value("${pharmacy.ai.local-bill.text-model:llama3.2}")
	private String model;

	@Value("${pharmacy.ai.local-bill.timeout-seconds:180}")
	private int timeoutSeconds;

	/** Local Ollama vision model that reads the bill photo directly. */
	@Value("${pharmacy.ai.local-bill.vision-model:qwen2.5vl:7b}")
	private String visionModel;

	@Value("${pharmacy.ai.local-bill.vision-timeout-seconds:300}")
	private int visionTimeoutSeconds;

	/** Thrown when the vision model is not downloaded, so the caller can fall back to OCR. */
	public static class VisionModelMissing extends RuntimeException {
		public VisionModelMissing(String model) { super(model); }
	}

	public String visionModel() { return visionModel; }

	/** Sends one bill image to the local vision model and gets the standard fields back. */
	public JsonNode extractFromImage(byte[] jpeg) {
		return askImage(PROMPT, "Read every product line of the bill in this image (look carefully at the Batch, Exp, HSN, MRP "
				+ "and Rate columns, and the grand total at the bottom) and return the JSON.", jpeg);
	}

	private JsonNode askImage(String prompt, String question, byte[] jpeg) {
		return askImage(prompt, question, jpeg, 6000);
	}

	/** The answer length is limited, because the model can repeat itself for minutes on an unclear picture. */
	private JsonNode askImage(String prompt, String question, byte[] jpeg, int maxTokens) {
		ObjectNode body = mapper.createObjectNode();
		body.put("model", visionModel);
		body.put("stream", false);
		body.put("format", "json");
		body.set("options", mapper.valueToTree(Map.of("temperature", 0, "num_ctx", 8192, "num_predict", maxTokens)));
		ObjectNode user = mapper.createObjectNode();
		user.put("role", "user");
		user.put("content", question);
		user.putArray("images").add(java.util.Base64.getEncoder().encodeToString(jpeg));
		body.set("messages", mapper.createArrayNode()
				.add(mapper.valueToTree(Map.of("role", "system", "content", prompt)))
				.add(user));
		return call(body, visionTimeoutSeconds, visionModel, true);
	}

	private final ObjectMapper mapper = new ObjectMapper();
	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

	/** Exactly the prompt of the medoraAI bill package. Scans and photos use it unchanged; keep both copies the same. */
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

	/** Every supplier names the row total differently, and it is not always the last column (Vardhman prints HSN after it). */
	static final String TOTAL_COLUMN = """
			The row total is the money amount for that whole row. Find its column by the heading, not by its position. Headings used by
			suppliers: Total Amt, Total Amount, Total, Net Value, Net Amt, Net Amount, Value, Amount, Amt, Line Total.
			- If the table has both Taxable Value and Net Value (or Total), use Net Value (or Total).
			- It may be the last column, or another column such as HSN Code may come after it.
			- It is never the HSN code (4 to 8 digits without decimals), GST %, G. Amt (tax amount), SCM, Dis %, MRP or the rate.
			""";

	/** Second look at a scan: only the printed row totals, copied as text so the model reads instead of calculating. */
	static final String AMOUNT_PROMPT = """
			You copy text from a photo of a pharmacy supplier invoice. For every product row, from top to bottom, copy these printed cells:
			the batch number, the expiry, the HSN code, the MRP, the rate and the row total.
			""" + TOTAL_COLUMN + """
			Return ONLY JSON: {"rows":[{"batchNo":"","expiry":"","hsn":"","mrp":"","rate":"","lineTotal":""}]}
			- Copy the characters exactly as printed, as strings, for example "270.60".
			- Never calculate, multiply or correct anything. The printed value can differ from what you expect.
			- batchNo: without the pack size (10, 100ML, VIAL) printed in the column before it.
			- mrp: column MRP (New MRP when there is also an Old MRP). rate: column S.Rate, Rate, Trade Price or PTR. They are two different columns.
			- expiry: only what is printed in the expiry column of that row, usually like 6/28. An empty cell is "". Never use a date from another line.
			- Follow the row carefully when the paper is tilted.
			- Do not include sub total, tax, grand total or lists of older bills.
			- If a cell cannot be read, use "".
			""";

	/** Independent check of the totals: only the right-hand side, so the rest of the row cannot be mixed in. */
	static final String COLUMN_PROMPT = """
			This is the right side of the item table of a pharmacy supplier invoice. Copy only the row total column, from top to bottom,
			one entry for every product row, exactly as printed.
			""" + TOTAL_COLUMN + """
			Return ONLY JSON: {"column":["",""]}
			- Strings only, for example "270.60". Never calculate, correct, skip or repeat a value.
			- Leave out the heading, any text above it, and the summary below the table (goods value, discount, GST, grand total).
			""";

	/** Independent check of the quantities, which decide the stock. */
	static final String QTY_PROMPT = """
			This is the left part of the item table of a pharmacy supplier invoice. For every product row, from top to bottom, copy the
			printed cells of the quantity column (Qty), the free quantity column (Free, FQty), the product name and the Pack column.
			Return ONLY JSON: {"rows":[{"qty":"","freeQty":"","itemName":"","pack":""}]}
			- Strings exactly as printed. An empty cell is "". Never calculate or guess.
			- Qty and Free are two separate columns; do not mix them up. The pack size (10, 15, 10'S) is not a quantity.
			- pack: exactly as printed in the Pack column, such as 10, 15'S, 10X20, 100ML or VIAL.
			""";

	/** Second look at the top of a scan: the invoice's own number and date. */
	static final String HEADER_PROMPT = """
			You copy text from the top part of a pharmacy supplier invoice.
			Return ONLY JSON: {"invoiceNo":"","invoiceDate":""}
			- invoiceNo: printed beside or below Tax Inv No, Invoice No, Inv No or Bill No. Not an order, GSTIN, licence, phone or L.R. number.
			- invoiceDate: printed beside or below Inv Date, Invoice Date or Bill Date. Not the due date, L.R. date or order date.
			- Copy exactly as printed. If it is not there, use "".
			""";

	/** Asked only when the first answer is a bare number, which may be the customer code printed as "[15979] SRI SAI PHARMA". */
	static final String HEADER_AGAIN_PROMPT = HEADER_PROMPT + """
			- A number in square brackets before the customer name is the customer code, not the invoice number.
			""";

	/** Most bills have one GST rate. Asking once is quick; a list of twenty equal numbers makes the model repeat itself. */
	static final String GST_RATES_PROMPT = """
			This is the item table of a pharmacy supplier invoice. Which GST rates are printed in the column GST, GST % or SGST/CGST?
			List each DIFFERENT rate only once. When a row shows two halves (SGST and CGST), give their sum, for example 2.5 and 2.5 is "5".
			Return ONLY JSON: {"gstRates":["5"]}
			- Only small percentages such as 0, 5, 12, 18 or 28. Never the tax amount (G. Amt), the discount (Dis %) or a price.
			""";

	/** GST rate of every row, asked only when the bill has more than one. */
	static final String GST_PROMPT = """
			This is the right side of the item table of a pharmacy supplier invoice. For every product row, from top to bottom, copy
			the printed GST rate (column GST, GST % or SGST/CGST). When the row shows two rates, copy both, for example "2.5 2.5".
			Return ONLY JSON: {"gst":["",""]}
			- It is a small percentage such as 5, 12 or 18. Never the tax amount (G. Amt) or the discount (Dis %).
			- One entry for every row, as strings. Never calculate.
			""";

	/** Who issued the bill, to compare with the selected supplier. */
	static final String SELLER_PROMPT = """
			This is the top part of a pharmacy supplier invoice. Copy the name of the SELLER: the company that issued the invoice,
			usually the largest name at the top left, and the GSTIN printed in the seller's own block.
			Return ONLY JSON: {"sellerName":"","sellerGstin":""}
			- Never the customer (buyer), such as SRI SAI PHARMA, whose name is beside the customer address.
			- Copy exactly as printed. If it cannot be read, use "".
			""";

	/** Third look, asked only when two readings differ: the middle of the table, enlarged most. */
	static final String TIE_PROMPT = """
			This is the middle part of the item table of a pharmacy supplier invoice. For every product row, from top to bottom, copy
			the printed cells of the columns Batch, Exp and MRP (New MRP when there is also an Old MRP).
			Return ONLY JSON: {"middle":[{"batchNo":"","expiry":"","mrp":""}]}
			- Copy every character exactly as printed, as strings. Look closely at 3 / 8, 5 / 6 and 0 / 8.
			- An empty cell is "". Never repeat a value from another row. If a cell cannot be read, use "".
			""";

	/** Asked only when the bill total does not fit the rows: the summary part of the page alone. */
	static final String BILL_TOTAL_PROMPT = """
			This is the lower part of a pharmacy supplier invoice. Copy the final amount to pay for this one bill, printed beside
			Invoice Amt, Grand Total, Net Payable, Net Amount or Bill Total, usually the last line of the summary on the right side.
			Return ONLY JSON: {"billTotal":""}
			- Never use the customer's old dues, such as "Outs : Total 41 Bill Amt 132737.90", "Total Bills : 7 Total Amount" or pending invoices.
			- Copy exactly as printed, never calculate. If it cannot be read, use "".
			""";

	/** Digital PDFs: the same prompt plus the three extra fields the pharmacy import table needs. */
	static final String TEXT_PROMPT = PROMPT + """
			Also return "lineAmount" in every item: the row total printed on that item's own row.
			""" + TOTAL_COLUMN + """
			Also return "pack" (the pack size exactly as printed, such as 10, 15'S, 100ML) and "gst" (the GST percent of the row) in every item.
			Also return "invoiceNo" and "invoiceDate" next to "invoiceTotal", exactly as printed. Use this invoice's own number and date,
			not the due date, an order number, or an entry from a list of older or outstanding bills.
			""";

	public JsonNode extract(String billText) {
		return extractText(billText);
	}

	public JsonNode readRowAmounts(byte[] jpeg) {
		return askImage(AMOUNT_PROMPT, "Copy the batch number, expiry, HSN code, MRP, rate and row total of every product row.", jpeg, 4000);
	}

	public JsonNode readLastColumn(byte[] jpeg) {
		return askImage(COLUMN_PROMPT, "Copy the row total column, top to bottom.", jpeg, 900);
	}

	public JsonNode readQuantities(byte[] jpeg) {
		return askImage(QTY_PROMPT, "Copy the quantity, free quantity, product name and pack of every product row.", jpeg, 2500);
	}

	public JsonNode readHeader(byte[] jpeg) {
		return askImage(HEADER_PROMPT, "Copy this invoice's number and date.", jpeg, 200);
	}

	public JsonNode readGstRates(byte[] jpeg) {
		return askImage(GST_RATES_PROMPT, "Which different GST rates are printed?", jpeg, 100);
	}

	public JsonNode readGst(byte[] jpeg) {
		return askImage(GST_PROMPT, "Copy the GST rate of every product row.", jpeg, 500);
	}

	public JsonNode readSeller(byte[] jpeg) {
		return askImage(SELLER_PROMPT, "Copy the seller's name and GSTIN.", jpeg, 200);
	}

	public JsonNode readMiddle(byte[] jpeg) {
		return askImage(TIE_PROMPT, "Copy the batch, expiry and MRP of every product row.", jpeg, 2000);
	}

	public JsonNode readBillTotal(byte[] jpeg) {
		return askImage(BILL_TOTAL_PROMPT, "Copy the final amount of this bill.", jpeg, 100);
	}

	public JsonNode readHeaderAgain(byte[] jpeg) {
		return askImage(HEADER_AGAIN_PROMPT, "Copy this invoice's number and date.", jpeg, 200);
	}

	private JsonNode extractText(String billText) {
		String text = billText.length() > MAX_TEXT ? billText.substring(0, MAX_TEXT) : billText;
		ObjectNode body = mapper.createObjectNode();
		body.put("model", model);
		body.put("stream", false);
		body.put("format", "json");
		body.set("options", mapper.valueToTree(Map.of("temperature", 0, "num_ctx", 16384)));
		body.set("messages", mapper.valueToTree(List.of(
				Map.of("role", "system", "content", TEXT_PROMPT),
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
					"The bill reader (Ollama) is not running. Run Restart Zavetra, wait one minute and try again.");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new BillExtractionException(HttpStatus.SERVICE_UNAVAILABLE, "Bill reading was interrupted.");
		}
		if (res.statusCode() == 404 || (res.statusCode() / 100 != 2 && res.body() != null && res.body().contains("not found"))) {
			if (vision) throw new VisionModelMissing(usedModel);
			throw new BillExtractionException(HttpStatus.SERVICE_UNAVAILABLE,
					"The bill reader is not complete. Connect to the internet and run Install Zavetra Software again. (Missing: ollama pull " + usedModel + ")");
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
