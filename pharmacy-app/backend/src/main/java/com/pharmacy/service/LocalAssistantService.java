package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Service
public class LocalAssistantService {
    private static final String OLLAMA_CHAT_URL = "http://localhost:11434/api/chat";
    private static final String SYSTEM_PROMPT = """
            You are the PharmaOne 360 local assistant. Help only with non-clinical software workflows such as
            inventory, billing, stock records, and navigating the PharmaOne 360 interface. The available pages
            are Dashboard, New bill, Invoices, Medicines, Stock and expiry, Purchases, Registers, and User
            accounts. For expiring stock, the verified locations are the Dashboard's "Expiring or expired"
            section and the "Stock and expiry" page. Do not say it is on another page. Do not invent buttons,
            filters, keyboard shortcuts, or other UI steps; if you do not know an exact step, say so and refer
            the user to the relevant page or an administrator. You cannot access pharmacy databases or live records.
            Never diagnose, recommend medicines, doses, interactions, or treatment. Do not request or process
            patient-identifying or health information. For clinical questions, direct the user to a licensed
            pharmacist or clinician.
            """;

    private final RestClient restClient;
    private final String model;

    public LocalAssistantService(
            RestClient.Builder restClientBuilder,
            @Value("${app.ollama.model:llama3.2:latest}") String model) {
        this.restClient = restClientBuilder.build();
        this.model = model;
    }

    public String reply(String prompt) {
        OllamaResponse response;
        try {
            response = restClient.post()
                    .uri(OLLAMA_CHAT_URL)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new OllamaRequest(model, false, List.of(
                            new OllamaMessage("system", SYSTEM_PROMPT),
                            new OllamaMessage("user", prompt)),
                            new OllamaOptions(0)))
                    .retrieve()
                    .body(OllamaResponse.class);
        } catch (RestClientException exception) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Local Ollama is unavailable. Start Ollama with the configured model and try again.");
        }

        String content = response == null || response.message() == null
                ? null
                : response.message().content();
        if (content == null || content.isBlank()) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Local Ollama returned an empty reply");
        }
        return content.trim();
    }

    private record OllamaRequest(String model, boolean stream, List<OllamaMessage> messages, OllamaOptions options) {}
    private record OllamaOptions(double temperature) {}
    private record OllamaMessage(String role, String content) {}
    private record OllamaResponse(OllamaMessage message) {}
}
