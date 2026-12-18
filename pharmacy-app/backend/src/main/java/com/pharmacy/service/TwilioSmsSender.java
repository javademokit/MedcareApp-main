package com.pharmacy.service;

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
public class TwilioSmsSender {
    private static final Logger log = Logger.getLogger(TwilioSmsSender.class.getName());
    private static final String TWILIO_API = "https://api.twilio.com";

    private final RestClient restClient;
    private final String accountSid;
    private final String authToken;
    private final String fromNumber;

    public TwilioSmsSender(RestClient.Builder builder,
                           @Value("${app.sms.twilio.account-sid:}") String accountSid,
                           @Value("${app.sms.twilio.auth-token:}") String authToken,
                           @Value("${app.sms.twilio.from-number:}") String fromNumber) {
        this.restClient = builder.baseUrl(TWILIO_API).build();
        this.accountSid = accountSid;
        this.authToken = authToken;
        this.fromNumber = fromNumber;
    }

    public DeliveryStatus send(String phoneNumber, String message, String description) {
        if (accountSid.isBlank() || authToken.isBlank() || fromNumber.isBlank())
            return DeliveryStatus.NOT_CONFIGURED;

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("To", toE164(phoneNumber));
        form.add("From", fromNumber);
        form.add("Body", message);

        try {
            restClient.post()
                    .uri("/2010-04-01/Accounts/{accountSid}/Messages.json", accountSid)
                    .headers(headers -> headers.setBasicAuth(accountSid, authToken))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .toBodilessEntity();
            return DeliveryStatus.SUBMITTED;
        } catch (org.springframework.web.client.RestClientResponseException e) {
            log.severe("Twilio rejected " + description + ": HTTP " + e.getStatusCode().value() + " " + e.getResponseBodyAsString());
            return DeliveryStatus.FAILED;
        } catch (RestClientException e) {
            log.log(Level.SEVERE, "Could not submit " + description, e);
            return DeliveryStatus.FAILED;
        }
    }

    /** Twilio needs E.164. Stored Indian mobiles are 10 digits, so add +91; numbers already starting with + are kept. */
    static String toE164(String phone) {
        String raw = phone == null ? "" : phone.trim();
        if (raw.startsWith("+")) return "+" + raw.replaceAll("\\D", "");
        String digits = raw.replaceAll("\\D", "");
        if (digits.length() == 12 && digits.startsWith("91")) return "+" + digits;
        if (digits.length() == 11 && digits.startsWith("0")) digits = digits.substring(1);
        return "+91" + digits;
    }

    public enum DeliveryStatus {
        SUBMITTED, NOT_CONFIGURED, FAILED
    }
}
