package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.pharmacy.common.ApiException;
import com.pharmacy.web.Dto.SupplierPdfInvoice;
import com.pharmacy.web.Dto.SupplierPdfLine;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class SupplierInvoiceAiFallbackTest {
    @Test
    void fillsMissingEightFieldValuesAndMarksTheInvoiceForReview() throws Exception {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        SupplierInvoiceAiFallback fallback = new SupplierInvoiceAiFallback(
                builder, mapper, true, "https://api.openai.com/v1", "gpt-4o-mini", "test-api-key");
        SupplierPdfInvoice ocrInvoice = invoice(false);
        String aiJson = """
                {
                  "lines":[{
                    "itemName":"AI CORRECTION","qty":10,"batchNo":"BATCH1",
                    "expiryDate":"2028-08-31","mrp":120.00,"rate":100.00,
                    "hsnCode":"30049099","totalAmount":100.00
                  }]
                }
                """;
        String response = mapper.writeValueAsString(Map.of("choices", List.of(
                Map.of("message", Map.of("content", aiJson)))));
        server.expect(requestTo("https://api.openai.com/v1/chat/completions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.header(
                        "Authorization", "Bearer test-api-key"))
                .andExpect(jsonPath("$.model").value("gpt-4o-mini"))
                .andExpect(jsonPath("$.messages[1].content[1].image_url.url").value(
                        org.hamcrest.Matchers.startsWith("data:image/png;base64,")))
                .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));

        SupplierPdfInvoice enriched = fallback.enrich(ocrInvoice, new byte[] {1, 2, 3});

        SupplierPdfLine line = enriched.lines().get(0);
        assertEquals("OCR ITEM", line.itemName());
        assertEquals("30049099", line.hsnCode());
        assertEquals(new BigDecimal("100.00"), line.rate());
        assertTrue(enriched.aiAssisted());
        assertFalse(enriched.reviewConfirmed());
        assertTrue(enriched.ocrWarnings().stream().anyMatch(warning -> warning.contains("AI-assisted OCR")));
        server.verify();
    }

    @Test
    void leavesInvoiceUntouchedWhenAiFlagIsFalse() {
        SupplierInvoiceAiFallback fallback = new SupplierInvoiceAiFallback(
                RestClient.builder(), new ObjectMapper().registerModule(new JavaTimeModule()),
                false, "https://api.openai.com/v1", "gpt-4o-mini", "");
        SupplierPdfInvoice invoice = invoice(true);

        assertFalse(fallback.shouldRun(invoice));
        assertEquals(invoice, fallback.enrich(invoice, null));
    }

    @Test
    void reportsMissingApiKeyWithoutSendingInvoiceData() {
        SupplierInvoiceAiFallback fallback = new SupplierInvoiceAiFallback(
                RestClient.builder(), new ObjectMapper().registerModule(new JavaTimeModule()),
                true, "https://api.openai.com/v1", "gpt-4o-mini", "");

        ApiException error = assertThrows(ApiException.class, () -> fallback.enrich(invoice(false), new byte[] {1}));

        assertTrue(error.getMessage().contains("OPENAI_API_KEY"));
    }

    private static SupplierPdfInvoice invoice(boolean hsnVerified) {
        SupplierPdfLine line = new SupplierPdfLine("OCR ITEM", 10, "BATCH1", LocalDate.of(2028, 8, 31),
                new BigDecimal("120.00"), new BigDecimal("100.00"),
                hsnVerified ? "30049099" : null, new BigDecimal("100.00"));
        return new SupplierPdfInvoice("INV-1", LocalDate.of(2026, 12, 1),
                List.of(line), List.of(), false, false);
    }
}
