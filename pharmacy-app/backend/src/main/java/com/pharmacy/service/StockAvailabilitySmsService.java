package com.pharmacy.service;

import com.pharmacy.model.StockRequest;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Service
public class StockAvailabilitySmsService {
    private static final Logger log = Logger.getLogger(StockAvailabilitySmsService.class.getName());
    private static final String TWILIO_API = "https://api.twilio.com";

    private final RestClient restClient;
    private final String accountSid;
    private final String authToken;
    private final String fromNumber;

    public StockAvailabilitySmsService(RestClient.Builder builder,
                                       @Value("${app.sms.twilio.account-sid:}") String accountSid,
                                       @Value("${app.sms.twilio.auth-token:}") String authToken,
                                       @Value("${app.sms.twilio.from-number:}") String fromNumber) {
        this.restClient = builder.baseUrl(TWILIO_API).build();
        this.accountSid = accountSid;
        this.authToken = authToken;
        this.fromNumber = fromNumber;
    }

    public enum DeliveryStatus {
        SUBMITTED, NOT_CONFIGURED, FAILED, MISSING_PHONE
    }

    public DeliveryStatus sendAvailabilityNotification(StockRequest request) {
        if (request.getMobileNo() == null || request.getMobileNo().isBlank()) {
            return DeliveryStatus.MISSING_PHONE;
        }
        if (accountSid.isBlank() || authToken.isBlank() || fromNumber.isBlank()) {
            return DeliveryStatus.NOT_CONFIGURED;
        }

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("To", request.getMobileNo());
        form.add("From", fromNumber);
        form.add("Body", "Your requested medicine, " + request.getMedicineName()
                + ", is now available. Please collect it from the pharmacy.");

        try {
            restClient.post()
                    .uri("/2010-04-01/Accounts/{accountSid}/Messages.json", accountSid)
                    .headers(headers -> headers.setBasicAuth(accountSid, authToken))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .toBodilessEntity();
            return DeliveryStatus.SUBMITTED;
        } catch (RestClientException e) {
            log.log(Level.SEVERE, "Could not submit availability SMS for stock request " + request.getId(), e);
            return DeliveryStatus.FAILED;
        }
    }
}
