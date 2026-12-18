package com.pharmacy.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pharmacy.common.ApiException;
import com.pharmacy.web.Dto.SupplierPdfInvoice;
import com.pharmacy.web.Dto.SupplierPdfLine;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Service
public class SupplierInvoiceAiFallback {
    private static final String SYSTEM_PROMPT = """
            Extract only these printed supplier invoice line-item fields: itemName, qty, batchNo, expiryDate,
            mrp, rate, hsnCode, and totalAmount. Use the printed column positions and keep rows in printed order.
            Never infer, calculate, repair, or guess a value. Return JSON null for blank, unreadable, or ambiguous
            cells. Do not return invoice headers, footer totals, free quantity, discount, tax, pack, or any other
            field. Keep repeated item rows separate. Use ISO dates; for an unambiguous MM/YY expiry use the
            final calendar day of that month.
            """;

    private final boolean enabled;
    private final String apiKey;
    private final String model;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public SupplierInvoiceAiFallback(
            RestClient.Builder builder,
            ObjectMapper objectMapper,
            @Value("${pharmacy.ocr.ai-enabled:false}") boolean enabled,
            @Value("${pharmacy.ocr.ai-base-url:https://api.openai.com/v1}") String baseUrl,
            @Value("${pharmacy.ocr.ai-model:gpt-4o-mini}") String model,
            @Value("${OPENAI_API_KEY:}") String apiKey) {
        this.enabled = enabled;
        this.apiKey = apiKey;
        this.model = model;
        this.restClient = builder.clone().baseUrl(baseUrl).build();
        this.objectMapper = objectMapper;
    }

    boolean shouldRun(SupplierPdfInvoice invoice) {
        if (!enabled || invoice == null) return false;
        return invoice.lines() == null || invoice.lines().isEmpty()
                || invoice.lines().stream().anyMatch(SupplierInvoiceAiFallback::hasMissingValue);
    }

    SupplierPdfInvoice enrich(SupplierPdfInvoice invoice, byte[] pngImage) {
        if (!enabled || !shouldRun(invoice)) return invoice;
        if (pngImage == null || pngImage.length == 0)
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "AI invoice extraction needs the rendered invoice image, but it was unavailable.");
        if (apiKey == null || apiKey.isBlank())
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "AI invoice extraction is enabled, but OPENAI_API_KEY is not configured in the backend environment.");

        SupplierPdfInvoice extracted = requestExtraction(invoice, pngImage);
        List<SupplierPdfLine> lines = mergeLines(invoice.lines(), extracted.lines());
        List<String> warnings = new ArrayList<>(
                invoice.ocrWarnings() == null ? List.of() : invoice.ocrWarnings());
        warnings.add("AI-assisted OCR was used. Verify every displayed value against the original invoice.");
        if (invoice.lines() != null && !invoice.lines().isEmpty()
                && invoice.lines().size() != extracted.lines().size())
            warnings.add("AI and local OCR detected different item-row counts. Check all rows against the PDF.");
        return new SupplierPdfInvoice(invoice.invoiceNo(), invoice.invoiceDate(), lines,
                List.copyOf(warnings), false, true);
    }

    private SupplierPdfInvoice requestExtraction(SupplierPdfInvoice invoice, byte[] pngImage) {
        String hints;
        try {
            hints = objectMapper.writeValueAsString(Map.of("lines",
                    invoice.lines() == null ? List.of() : invoice.lines()));
        } catch (JsonProcessingException exception) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "Could not prepare the eight-field OCR hints for AI extraction.");
        }
        Map<String, Object> textContent = Map.of("type", "text", "text",
                "Extract only the eight requested line fields. Local OCR hints may be wrong; verify them against "
                        + "the image and return null for uncertain values. Hints: " + hints);
        Map<String, Object> imageContent = Map.of("type", "image_url", "image_url", Map.of(
                "url", "data:image/png;base64," + Base64.getEncoder().encodeToString(pngImage),
                "detail", "high"));
        Map<String, Object> request = Map.of(
                "model", model,
                "temperature", 0,
                "max_tokens", 4000,
                "response_format", Map.of("type", "json_object"),
                "messages", List.of(
                        Map.of("role", "system", "content", SYSTEM_PROMPT),
                        Map.of("role", "user", "content", List.of(textContent, imageContent))));
        JsonNode response;
        try {
            response = restClient.post().uri("/chat/completions")
                    .header("Authorization", "Bearer " + apiKey)
                    .body(request).retrieve().body(JsonNode.class);
        } catch (RestClientException exception) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "OpenAI invoice extraction failed. Check the backend API-key secret, model access, and network.");
        }
        String content = response == null ? null
                : response.path("choices").path(0).path("message").path("content").asText(null);
        if (content == null || content.isBlank())
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "OpenAI returned no invoice rows. No AI values were applied.");
        try {
            SupplierPdfInvoice extracted = objectMapper.readValue(content, SupplierPdfInvoice.class);
            if (extracted.lines() == null || extracted.lines().isEmpty())
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "OpenAI did not return medicine rows. No AI values were applied.");
            return extracted;
        } catch (JsonProcessingException exception) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "The OpenAI response did not match the eight-field invoice schema. No AI values were applied.");
        }
    }

    private static List<SupplierPdfLine> mergeLines(
            List<SupplierPdfLine> ocrLines, List<SupplierPdfLine> aiLines) {
        if (ocrLines == null || ocrLines.isEmpty() || ocrLines.size() != aiLines.size())
            return List.copyOf(aiLines);
        List<SupplierPdfLine> result = new ArrayList<>();
        for (int index = 0; index < aiLines.size(); index++) {
            SupplierPdfLine original = ocrLines.get(index);
            SupplierPdfLine ai = aiLines.get(index);
            result.add(new SupplierPdfLine(
                    choose(original.itemName(), ai.itemName()),
                    choose(original.qty(), ai.qty()),
                    choose(original.batchNo(), ai.batchNo()),
                    choose(original.expiryDate(), ai.expiryDate()),
                    choose(original.mrp(), ai.mrp()),
                    choose(original.rate(), ai.rate()),
                    choose(original.hsnCode(), ai.hsnCode()),
                    choose(original.totalAmount(), ai.totalAmount())));
        }
        return List.copyOf(result);
    }

    private static <T> T choose(T original, T ai) {
        return original == null ? ai : original;
    }

    private static boolean hasMissingValue(SupplierPdfLine line) {
        return line.itemName() == null || line.itemName().isBlank() || line.qty() == null
                || line.batchNo() == null || line.batchNo().isBlank() || line.expiryDate() == null
                || line.mrp() == null || line.rate() == null
                || line.hsnCode() == null || line.hsnCode().isBlank() || line.totalAmount() == null;
    }
}
