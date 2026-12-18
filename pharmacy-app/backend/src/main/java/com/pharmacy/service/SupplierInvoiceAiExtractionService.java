package com.pharmacy.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pharmacy.common.ApiException;
import com.pharmacy.web.Dto.SupplierPdfInvoice;
import com.pharmacy.web.Dto.SupplierPdfLine;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MultipartFile;

/**
 * Layout-agnostic supplier invoice reader. Renders every PDF page to an image, asks Claude (vision) to
 * fill a strict tool schema using the editable prompt in prompts/supplier-invoice-extraction.txt, then maps
 * the answer onto the same SupplierPdfInvoice contract the upload controller and review table already use.
 * Nothing is guessed server-side: unreadable cells stay null so the UI highlights them for manual entry.
 */
@Service
public class SupplierInvoiceAiExtractionService {
    private static final Logger log = LoggerFactory.getLogger(SupplierInvoiceAiExtractionService.class);
    private static final long MAX_FILE_BYTES = 15L * 1024 * 1024;
    private static final int MAX_PAGES = 6;
    private static final int MAX_EDGE_PX = 2000;
    private static final String TOOL_NAME = "record_invoice";
    private static final Pattern MONTH_YEAR = Pattern.compile("^(\\d{1,2})\\s*[/\\-.]\\s*(\\d{2}|\\d{4})$");
    private static final DateTimeFormatter[] DATE_FORMATS = {
            DateTimeFormatter.ofPattern("d-M-uuuu"), DateTimeFormatter.ofPattern("d/M/uuuu"),
            DateTimeFormatter.ofPattern("d.M.uuuu"), DateTimeFormatter.ofPattern("d-M-uu"),
            DateTimeFormatter.ofPattern("d/M/uu"), DateTimeFormatter.ofPattern("uuuu-M-d"),
            DateTimeFormatter.ofPattern("d-MMM-uuuu", Locale.ENGLISH), DateTimeFormatter.ofPattern("d MMM uuuu", Locale.ENGLISH)
    };

    private final boolean enabled;
    private final boolean ollama;
    private final boolean gemini;
    private final String apiKey;
    private final String model;
    private final int maxTokens;
    private final RestClient client;
    private final ObjectMapper mapper;
    private final String systemPrompt;

    public SupplierInvoiceAiExtractionService(
            RestClient.Builder builder, ObjectMapper mapper,
            @Value("${pharmacy.ai.invoice.enabled:true}") boolean enabled,
            @Value("${pharmacy.ai.invoice.provider:anthropic}") String provider,
            @Value("${pharmacy.ai.invoice.base-url:https://api.anthropic.com}") String baseUrl,
            @Value("${pharmacy.ai.invoice.model:claude-sonnet-5-5}") String model,
            @Value("${pharmacy.ai.invoice.max-tokens:8192}") int maxTokens,
            @Value("${pharmacy.ai.invoice.timeout-seconds:120}") int timeoutSeconds,
            @Value("${pharmacy.ai.invoice.api-key:}") String apiKey) {
        this.enabled = enabled;
        this.ollama = "ollama".equalsIgnoreCase(provider == null ? "" : provider.trim());
        this.gemini = "gemini".equalsIgnoreCase(provider == null ? "" : provider.trim());
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model;
        this.maxTokens = maxTokens;
        this.mapper = mapper;
        var factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(15_000);
        factory.setReadTimeout(timeoutSeconds * 1000);
        this.client = builder.clone().baseUrl(baseUrl).requestFactory(factory).build();
        this.systemPrompt = loadPrompt();
    }

    public boolean isEnabled() { return enabled; }

    public SupplierPdfInvoice extract(MultipartFile upload) {
        if (upload == null || upload.isEmpty()) throw ApiException.bad("Choose a supplier invoice PDF.");
        if (upload.getSize() > MAX_FILE_BYTES) throw ApiException.bad("PDF must be 15 MB or smaller.");
        String name = upload.getOriginalFilename();
        if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".pdf"))
            throw ApiException.bad("Only PDF invoices are supported in this import.");
        if (!ollama && apiKey.isBlank())
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "AI invoice extraction is on, but the API key (pharmacy.ai.invoice.api-key) is not set.");

        List<byte[]> pages = renderPages(upload);
        JsonNode result = ollama ? callOllama(pages) : gemini ? callGemini(pages) : callClaude(pages);
        return toInvoice(result, pages.size());
    }

    // ---------- PDF -> images ----------
    private List<byte[]> renderPages(MultipartFile upload) {
        try (PDDocument document = Loader.loadPDF(upload.getBytes())) {
            int total = document.getNumberOfPages();
            if (total == 0) throw ApiException.bad("The PDF has no pages.");
            if (total > MAX_PAGES)
                throw ApiException.bad("Invoice PDF has " + total + " pages; the AI import reads up to " + MAX_PAGES + ".");
            PDFRenderer renderer = new PDFRenderer(document);
            List<byte[]> out = new ArrayList<>();
            for (int i = 0; i < total; i++) {
                PDRectangle box = document.getPage(i).getCropBox();
                float longEdgePts = Math.max(box.getWidth(), box.getHeight());
                float scale = Math.min(4f, MAX_EDGE_PX / Math.max(1f, longEdgePts));
                BufferedImage image = renderer.renderImage(i, scale, ImageType.RGB);
                out.add(toJpeg(downscale(image)));
            }
            return out;
        } catch (ApiException e) {
            throw e;
        } catch (IOException e) {
            throw ApiException.bad("Could not read the PDF. Check that it is a valid, unencrypted invoice.");
        }
    }

    private static BufferedImage downscale(BufferedImage src) {
        int longEdge = Math.max(src.getWidth(), src.getHeight());
        if (longEdge <= MAX_EDGE_PX) return src;
        double f = (double) MAX_EDGE_PX / longEdge;
        int w = Math.max(1, (int) Math.round(src.getWidth() * f)), h = Math.max(1, (int) Math.round(src.getHeight() * f));
        BufferedImage dst = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return dst;
    }

    private static byte[] toJpeg(BufferedImage image) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ImageWriteParam param = writer.getDefaultWriteParam();
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionQuality(0.88f);
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(out);
            writer.write(null, new IIOImage(image, null, null), param);
            out.flush();
            return bytes.toByteArray();
        } finally {
            writer.dispose();
        }
    }

    // ---------- Claude call ----------
    private JsonNode callClaude(List<byte[]> pages) {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", model);
        body.put("max_tokens", maxTokens);
        body.put("temperature", 0);
        body.put("system", systemPrompt);
        ArrayNode content = mapper.createArrayNode();
        for (int i = 0; i < pages.size(); i++) {
            content.addObject().put("type", "text").put("text", "Invoice page " + (i + 1) + " of " + pages.size() + ":");
            ObjectNode image = content.addObject().put("type", "image");
            ObjectNode src = image.putObject("source");
            src.put("type", "base64").put("media_type", "image/jpeg")
                    .put("data", Base64.getEncoder().encodeToString(pages.get(i)));
        }
        content.addObject().put("type", "text").put("text", "Extract this invoice by calling " + TOOL_NAME + ".");
        body.putArray("messages").addObject().put("role", "user").set("content", content);
        body.set("tools", mapper.createArrayNode().add(toolSchema()));
        body.putObject("tool_choice").put("type", "tool").put("name", TOOL_NAME);

        JsonNode response;
        try {
            response = client.post().uri("/v1/messages")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("x-api-key", apiKey)
                    .header("anthropic-version", "2023-06-01")
                    .body(body).retrieve().body(JsonNode.class);
        } catch (RestClientResponseException e) {
            log.warn("Claude invoice extraction failed: HTTP {}", e.getStatusCode().value());
            int code = e.getStatusCode().value();
            String msg = code == 401 ? "The Anthropic API key was rejected. Check ANTHROPIC_API_KEY."
                    : code == 429 ? "The Anthropic API is rate limited right now. Try again in a minute."
                    : code == 400 && e.getResponseBodyAsString().contains("credit")
                            ? "The Anthropic account has no credit left. Add credit and try again."
                    : "AI invoice extraction failed (HTTP " + code + "). Try again or enter the invoice manually.";
            throw new ApiException(HttpStatus.BAD_GATEWAY, msg);
        } catch (RuntimeException e) {
            log.warn("Claude invoice extraction call error: {}", e.toString());
            throw new ApiException(HttpStatus.BAD_GATEWAY,
                    "Could not reach the AI service. Check the internet connection and try again.");
        }
        if (response != null && response.path("content").isArray()) {
            for (JsonNode block : response.path("content")) {
                if ("tool_use".equals(block.path("type").asText()) && TOOL_NAME.equals(block.path("name").asText()))
                    return block.path("input");
            }
        }
        throw new ApiException(HttpStatus.BAD_GATEWAY, "The AI service returned no invoice data. Try again.");
    }

    // ---------- Ollama (local) call ----------
    private static final String OLLAMA_SHAPE = """

            OUTPUT FORMAT: reply with ONLY one JSON object, no other text, in exactly this shape
            (use null for anything not readable; numbers are plain JSON numbers):
            {"invoiceNo":"","invoiceDate":"","totalItems":null,"grandTotal":null,"notes":"",
             "lines":[{"itemName":"","qty":null,"freeQty":null,"batchNo":"","expiry":"","mrp":null,
                       "rate":null,"hsnCode":"","totalAmount":null,"struckThrough":false}]}
            """;

    private JsonNode callOllama(List<byte[]> pages) {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", model);
        body.put("stream", false);
        body.put("format", "json");
        body.putObject("options").put("temperature", 0).put("num_ctx", 16384);
        ArrayNode messages = body.putArray("messages");
        messages.addObject().put("role", "system").put("content", systemPrompt + OLLAMA_SHAPE);
        ObjectNode user = messages.addObject();
        user.put("role", "user").put("content", "Read this invoice (" + pages.size() + " page image(s), in order) and return the JSON.");
        ArrayNode images = user.putArray("images");
        for (byte[] page : pages) images.add(Base64.getEncoder().encodeToString(page));
        JsonNode response;
        try {
            response = client.post().uri("/api/chat").contentType(MediaType.APPLICATION_JSON)
                    .body(body).retrieve().body(JsonNode.class);
        } catch (RestClientResponseException e) {
            log.warn("Ollama invoice extraction failed: HTTP {} {}", e.getStatusCode().value(), e.getResponseBodyAsString());
            if (e.getStatusCode().value() == 404) {
                startModelPull();
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Downloading the AI model '" + model
                        + "' into Ollama (first time only, several GB). Try this upload again in a few minutes.");
            }
            String msg = e.getStatusCode().value() == 404
                    ? "Ollama model '" + model + "' is not installed. Run: ollama pull " + model
                    : "Local Ollama failed to read the invoice (HTTP " + e.getStatusCode().value() + "). Is the model an image (vision) model?";
            throw new ApiException(HttpStatus.BAD_GATEWAY, msg);
        } catch (RuntimeException e) {
            log.warn("Ollama call error: {}", e.toString());
            throw new ApiException(HttpStatus.BAD_GATEWAY,
                    "Could not reach Ollama at the configured address. Start it with: ollama serve");
        }
        String text = response == null ? "" : response.path("message").path("content").asText("");
        int a = text.indexOf('{'), b = text.lastIndexOf('}');
        if (a < 0 || b <= a) throw new ApiException(HttpStatus.BAD_GATEWAY, "Ollama returned no invoice data. Try again.");
        try {
            return mapper.readTree(text.substring(a, b + 1));
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Ollama returned unreadable data. Try again.");
        }
    }

    private static final java.util.concurrent.atomic.AtomicBoolean PULLING = new java.util.concurrent.atomic.AtomicBoolean(false);

    /** Asks the local Ollama server to download the configured model in the background (once at a time). */
    private void startModelPull() {
        if (!PULLING.compareAndSet(false, true)) return;
        Thread t = new Thread(() -> {
            try {
                var factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
                factory.setConnectTimeout(15_000);
                factory.setReadTimeout(3 * 60 * 60 * 1000);
                ObjectNode req = mapper.createObjectNode();
                req.put("model", model);
                req.put("stream", false);
                log.info("Ollama: downloading model {} (this can take several minutes)", model);
                client.mutate().requestFactory(factory).build().post().uri("/api/pull")
                        .contentType(MediaType.APPLICATION_JSON).body(req).retrieve().toBodilessEntity();
                log.info("Ollama: model {} is ready", model);
            } catch (RuntimeException ex) {
                log.warn("Ollama: model download failed: {}", ex.toString());
            } finally {
                PULLING.set(false);
            }
        }, "ollama-model-pull");
        t.setDaemon(true);
        t.start();
    }

    // ---------- Google Gemini call ----------
    private JsonNode callGemini(List<byte[]> pages) {
        ApiException last = null;
        for (int attempt = 1; attempt <= 6; attempt++) {
            try {
                // after 2 busy responses, alternate with a second model so one overloaded model does not block the import
                String useModel = (attempt >= 3 && attempt % 2 == 1) ? "gemini-flash-latest" : model;
                return callGeminiOnce(pages, useModel);
            } catch (ApiException e) {
                String m = e.getMessage() == null ? "" : e.getMessage();
                boolean transientError = m.contains("HTTP 503") || m.contains("HTTP 500") || m.contains("HTTP 429");
                if (!transientError || attempt == 6) throw e;
                last = e;
                log.info("Gemini busy (attempt {}), retrying", attempt);
                try { Thread.sleep(3000L * attempt); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); throw e; }
            }
        }
        throw last;
    }

    private JsonNode callGeminiOnce(List<byte[]> pages, String model) {
        ObjectNode body = mapper.createObjectNode();
        body.putObject("systemInstruction").putArray("parts").addObject().put("text", systemPrompt + OLLAMA_SHAPE);
        ArrayNode parts = body.putArray("contents").addObject().put("role", "user").putArray("parts");
        parts.addObject().put("text", "Read this invoice (" + pages.size() + " page image(s), in order) and return the JSON.");
        for (byte[] page : pages) {
            ObjectNode inline = parts.addObject().putObject("inlineData");
            inline.put("mimeType", "image/jpeg").put("data", Base64.getEncoder().encodeToString(page));
        }
        ObjectNode cfg = body.putObject("generationConfig");
        cfg.put("temperature", 0).put("responseMimeType", "application/json");
        JsonNode response;
        try {
            response = client.post().uri("/v1beta/models/" + model + ":generateContent")
                    .contentType(MediaType.APPLICATION_JSON).header("x-goog-api-key", apiKey)
                    .body(body).retrieve().body(JsonNode.class);
        } catch (RestClientResponseException e) {
            int code = e.getStatusCode().value();
            log.warn("Gemini invoice extraction failed: HTTP {} {}", code, e.getResponseBodyAsString());
            String msg = code == 400 || code == 401 || code == 403
                    ? "Gemini rejected the request (HTTP " + code + "). Check the API key and that the Gemini API is enabled."
                    : code == 429 ? "Gemini rate limit or free quota reached. Try again in a minute."
                    : (code == 503 ? "Gemini is overloaded right now (tried 6 times). Please wait a minute and upload again." : "Gemini failed to read the invoice (HTTP " + code + "). Try again.");
            if (code == 404) {
                try {
                    JsonNode list = client.get().uri("/v1beta/models?pageSize=100").header("x-goog-api-key", apiKey)
                            .retrieve().body(JsonNode.class);
                    StringBuilder names = new StringBuilder();
                    for (JsonNode m : list.path("models")) {
                        String n = m.path("name").asText("").replace("models/", "");
                        if (n.startsWith("gemini") && m.toString().contains("generateContent")) names.append(n).append(", ");
                    }
                    msg += " Models available to this key: " + names;
                } catch (RuntimeException ignored) { }
            }
            String detail = e.getResponseBodyAsString();
            if (detail != null && !detail.isBlank())
                msg += " Google said: " + detail.replaceAll("\\s+", " ").substring(0, Math.min(300, detail.replaceAll("\\s+", " ").length()));
            throw new ApiException(HttpStatus.BAD_GATEWAY, msg);
        } catch (RuntimeException e) {
            log.warn("Gemini call error: {}", e.toString());
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Could not reach Gemini. Check the internet connection and try again.");
        }
        String text = response == null ? "" : response.path("candidates").path(0).path("content").path("parts").path(0).path("text").asText("");
        int a = text.indexOf('{'), b = text.lastIndexOf('}');
        if (a < 0 || b <= a) throw new ApiException(HttpStatus.BAD_GATEWAY, "Gemini returned no invoice data. Try again.");
        try {
            return mapper.readTree(text.substring(a, b + 1));
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Gemini returned unreadable data. Try again.");
        }
    }

    private ObjectNode toolSchema() {
        ObjectNode tool = mapper.createObjectNode();
        tool.put("name", TOOL_NAME);
        tool.put("description", "Record the header and every line item read from the supplier invoice.");
        ObjectNode schema = tool.putObject("input_schema");
        schema.put("type", "object");
        ObjectNode props = schema.putObject("properties");
        props.set("invoiceNo", nullable("string"));
        props.set("invoiceDate", nullable("string"));
        props.set("totalItems", nullable("integer"));
        props.set("grandTotal", nullable("number"));
        props.set("notes", nullable("string"));
        ObjectNode item = mapper.createObjectNode().put("type", "object");
        ObjectNode ip = item.putObject("properties");
        ip.set("itemName", nullable("string"));
        ip.set("qty", nullable("integer"));
        ip.set("freeQty", nullable("integer"));
        ip.set("batchNo", nullable("string"));
        ip.set("expiry", nullable("string"));
        ip.set("mrp", nullable("number"));
        ip.set("rate", nullable("number"));
        ip.set("hsnCode", nullable("string"));
        ip.set("totalAmount", nullable("number"));
        ip.set("struckThrough", mapper.createObjectNode().put("type", "boolean"));
        ArrayNode req = item.putArray("required");
        for (String f : new String[]{"itemName", "qty", "batchNo", "expiry", "mrp", "rate", "hsnCode", "totalAmount"}) req.add(f);
        ObjectNode lines = props.putObject("lines");
        lines.put("type", "array");
        lines.set("items", item);
        schema.putArray("required").add("lines");
        return tool;
    }

    private ObjectNode nullable(String type) {
        ObjectNode n = mapper.createObjectNode();
        n.putArray("type").add(type).add("null");
        return n;
    }

    // ---------- JSON -> DTO ----------
    private SupplierPdfInvoice toInvoice(JsonNode r, int pageCount) {
        List<String> warnings = new ArrayList<>();
        List<SupplierPdfLine> lines = new ArrayList<>();
        int rowNo = 0, skipped = 0;
        BigDecimal lineSum = BigDecimal.ZERO;
        for (JsonNode n : r.path("lines")) {
            rowNo++;
            if (n.path("struckThrough").asBoolean(false)) {
                skipped++;
                warnings.add("Row " + rowNo + " (" + text(n, "itemName") + ") looks struck out on the invoice and was left out.");
                continue;
            }
            String expiryRaw = text(n, "expiry");
            LocalDate expiry = parseExpiry(expiryRaw);
            if (expiryRaw != null && expiry == null)
                warnings.add("Row " + rowNo + ": expiry \"" + expiryRaw + "\" could not be understood. Enter it manually.");
            BigDecimal total = decimal(n, "totalAmount");
            if (total != null) lineSum = lineSum.add(total);
            lines.add(new SupplierPdfLine(text(n, "itemName"), integer(n, "qty"), text(n, "batchNo"), expiry,
                    decimal(n, "mrp"), decimal(n, "rate"), digits(text(n, "hsnCode")), total));
            Integer free = integer(n, "freeQty");
            if (free != null && free > 0)
                warnings.add("Row " + rowNo + " (" + text(n, "itemName") + ") has " + free
                        + " free unit(s) on the invoice; free quantity is not imported yet.");
        }
        if (lines.isEmpty()) warnings.add("No item rows could be read from this invoice. Try a clearer scan.");
        JsonNode count = r.path("totalItems");
        if (count.isInt() && count.asInt() != rowNo)
            warnings.add("Invoice says " + count.asInt() + " items but " + rowNo + " rows were read. Check for missing rows.");
        BigDecimal grand = decimal(r, "grandTotal");
        if (grand != null && lineSum.signum() > 0 && lineSum.compareTo(grand.add(BigDecimal.ONE)) > 0)
            warnings.add("Line totals add up to " + lineSum.toPlainString() + ", more than the invoice total "
                    + grand.toPlainString() + ". Some amounts may be misread.");
        String notes = text(r, "notes");
        if (notes != null) warnings.add("AI note: " + notes);
        warnings.add((ollama ? "Read by local AI (Ollama) from " : gemini ? "Read by AI (Gemini) from " : "Read by AI from ") + pageCount
                + " page(s). Verify every value against the original invoice.");
        return new SupplierPdfInvoice(text(r, "invoiceNo"), parseDate(text(r, "invoiceDate")), List.copyOf(lines),
                List.copyOf(warnings), false, true);
    }

    static LocalDate parseExpiry(String raw) {
        if (raw == null) return null;
        Matcher m = MONTH_YEAR.matcher(raw.trim());
        if (!m.matches()) return parseDate(raw);
        int month = Integer.parseInt(m.group(1));
        int year = Integer.parseInt(m.group(2));
        if (year < 100) year += 2000;
        if (month < 1 || month > 12) return null;
        return YearMonth.of(year, month).atEndOfMonth();
    }

    static LocalDate parseDate(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        for (DateTimeFormatter f : DATE_FORMATS) {
            try { return LocalDate.parse(s, f); } catch (DateTimeParseException ignored) { }
        }
        return null;
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.path(field);
        if (v.isMissingNode() || v.isNull()) return null;
        String s = v.asText().trim();
        return s.isEmpty() ? null : s;
    }

    private static Integer integer(JsonNode n, String field) {
        BigDecimal d = decimal(n, field);
        return d == null ? null : d.intValue();
    }

    private static BigDecimal decimal(JsonNode n, String field) {
        JsonNode v = n.path(field);
        if (v.isMissingNode() || v.isNull()) return null;
        try {
            return new BigDecimal(v.asText().replace(",", "").trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String digits(String s) {
        if (s == null) return null;
        String d = s.replaceAll("[^0-9]", "");
        return d.isEmpty() ? null : d;
    }

    private String loadPrompt() {
        try (InputStream in = getClass().getResourceAsStream("/prompts/supplier-invoice-extraction.txt")) {
            if (in == null) throw new IllegalStateException("prompts/supplier-invoice-extraction.txt is missing");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Could not load the invoice extraction prompt", e);
        }
    }
}
