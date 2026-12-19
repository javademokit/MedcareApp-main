package com.pharmacy.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pharmacy.common.ApiException;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MultipartFile;

/** Sends photos of a supplier invoice to ChatGPT and returns the details as structured fields. Nothing is saved. */
@Service
@RequiredArgsConstructor
public class InvoiceImageReader {
    private static final Logger log = LoggerFactory.getLogger(InvoiceImageReader.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_FILES = 5;

    private static final String PROMPT = """
            You read photographed or scanned Indian pharmacy supplier tax invoices (GST invoices from wholesalers and distributors). \
            The buyer is a pharmacy; extract what the SUPPLIER printed. Several images are pages of ONE invoice, in order; merge all item rows in printed order.
            Rules: copy values exactly as printed. Never calculate, guess or fill a value from another cell. If a cell is blank, cut off or unclear return null; \
            a wrong value is worse than null. Identify columns by their headers. qty is the billed quantity, not the free or scheme quantity. \
            If both an old MRP and a current MRP exist use the current one. rate is the supplier's rate per unit before GST (Rate, PTR, S.Rate). \
            expiry exactly as printed (for example 06/28). invoiceDate exactly as printed. Numbers are plain digits with a dot decimal, no symbols or commas. \
            Keep repeated medicine names with different batches as separate rows. Ignore subtotal rows, bank details and terms. \
            In notes, briefly say anything a person should double-check, such as a skewed photo or cropped column.""";

    private final AiSettingsService ai;

    public JsonNode read(List<MultipartFile> files) {
        String key = ai.apiKey();
        if (key == null) throw ApiException.bad("The ChatGPT key is not set. An admin can add it in Settings, under the AI tab.");
        if (files == null || files.isEmpty()) throw ApiException.bad("Choose at least one invoice photo.");
        if (files.size() > MAX_FILES) throw ApiException.bad("Choose at most " + MAX_FILES + " photos at a time.");

        List<Object> content = new ArrayList<>();
        content.add(Map.of("type", "text", "text", "Read this invoice and return the details."));
        for (MultipartFile f : files) {
            String type = f.getContentType() == null ? "" : f.getContentType();
            if (!type.startsWith("image/")) throw ApiException.bad("Only photos are accepted here (JPG, PNG or WebP). For a PDF, use the stock import.");
            content.add(Map.of("type", "image_url", "image_url", Map.of(
                    "url", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(prepare(f)), "detail", "high")));
        }
        Map<String, Object> body = Map.of(
                "model", ai.model(),
                "temperature", 0,
                "messages", List.of(Map.of("role", "system", "content", PROMPT), Map.of("role", "user", "content", content)),
                "response_format", Map.of("type", "json_schema", "json_schema", Map.of("name", "invoice", "strict", true, "schema", schema())));
        try {
            RestClient client = RestClient.builder()
                    .requestFactory(new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()) {{ setReadTimeout(Duration.ofSeconds(150)); }})
                    .baseUrl("https://api.openai.com/v1").build();
            JsonNode res = client.post().uri("/chat/completions").header("Authorization", "Bearer " + key)
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class);
            String json = res.path("choices").path(0).path("message").path("content").asText("");
            if (json.isBlank()) throw ApiException.bad("ChatGPT returned nothing. Try a clearer photo.");
            return MAPPER.readTree(json);
        } catch (RestClientResponseException e) {
            log.warn("OpenAI rejected the invoice read: HTTP {} {}", e.getStatusCode().value(), e.getResponseBodyAsString());
            int c = e.getStatusCode().value();
            if (c == 401) throw ApiException.bad("OpenAI rejected the key. Check it in Settings, under the AI tab.");
            if (c == 429) throw ApiException.bad("OpenAI says the limit or credit is used up. Check your OpenAI billing and try again.");
            throw ApiException.bad("OpenAI could not read the photos (error " + c + "). Try again with a clearer photo.");
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Invoice read failed: {}", e.toString());
            throw ApiException.bad("Could not reach ChatGPT. Check the internet connection and try again.");
        }
    }

    /** Shrinks very large photos and converts to JPEG so uploads stay small and fast. */
    private static byte[] prepare(MultipartFile f) {
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(f.getBytes()));
            if (img == null) throw ApiException.bad("One of the files is not a readable photo. Use JPG, PNG or WebP.");
            int max = 2200, w = img.getWidth(), h = img.getHeight();
            if (Math.max(w, h) > max) {
                double r = (double) max / Math.max(w, h);
                w = (int) (w * r); h = (int) (h * r);
            }
            BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = out.createGraphics();
            g.setColor(java.awt.Color.WHITE); g.fillRect(0, 0, w, h);
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(img, 0, 0, w, h, null); g.dispose();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            ImageIO.write(out, "jpg", bos);
            return bos.toByteArray();
        } catch (ApiException e) { throw e; } catch (Exception e) { throw ApiException.bad("Could not open one of the photos."); }
    }

    private static JsonNode schema() {
        String nS = "{\"type\":[\"string\",\"null\"]}", nN = "{\"type\":[\"number\",\"null\"]}";
        String[] header = {"supplierName:S", "supplierGstin:S", "supplierAddress:S", "supplierPhone:S", "drugLicenceNo:S", "invoiceNo:S", "invoiceDate:S",
                "totalItems:N", "subtotal:N", "discountAmount:N", "taxableAmount:N", "cgstAmount:N", "sgstAmount:N", "igstAmount:N", "roundOff:N", "grandTotal:N"};
        String[] item = {"itemName:S", "manufacturer:S", "packing:S", "hsnCode:S", "batchNo:S", "expiry:S", "qty:N", "freeQty:N", "mrp:N", "rate:N",
                "discountPercent:N", "gstPercent:N", "totalAmount:N"};
        try {
            return MAPPER.readTree("{\"type\":\"object\",\"additionalProperties\":false,\"required\":[\"header\",\"items\",\"notes\"],\"properties\":{"
                    + "\"header\":" + obj(header, nS, nN) + ",\"items\":{\"type\":\"array\",\"items\":" + obj(item, nS, nN) + "},\"notes\":" + nS + "}}");
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static String obj(String[] fields, String nS, String nN) {
        StringBuilder req = new StringBuilder(), props = new StringBuilder();
        for (String f : fields) {
            String[] p = f.split(":");
            if (req.length() > 0) { req.append(","); props.append(","); }
            req.append("\"").append(p[0]).append("\"");
            props.append("\"").append(p[0]).append("\":").append("S".equals(p[1]) ? nS : nN);
        }
        return "{\"type\":\"object\",\"additionalProperties\":false,\"required\":[" + req + "],\"properties\":{" + props + "}}";
    }
}
