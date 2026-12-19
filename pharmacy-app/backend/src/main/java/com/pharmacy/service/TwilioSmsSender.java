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
    private final String fast2smsKey;
    private final String fast2smsRoute;
    private final RestClient fast2sms;

    public TwilioSmsSender(RestClient.Builder builder,
                           @Value("${app.sms.twilio.account-sid:}") String accountSid,
                           @Value("${app.sms.twilio.auth-token:}") String authToken,
                           @Value("${app.sms.twilio.from-number:}") String fromNumber,
                           @Value("${app.sms.fast2sms.api-key:}") String fast2smsKey,
                           @Value("${app.sms.fast2sms.route:q}") String fast2smsRoute) {
        this.fast2smsKey = fast2smsKey == null ? "" : fast2smsKey.trim();
        this.fast2smsRoute = fast2smsRoute;
        this.fast2sms = builder.baseUrl("https://www.fast2sms.com").build();
        this.restClient = builder.baseUrl(TWILIO_API).build();
        this.accountSid = accountSid;
        this.authToken = authToken;
        this.fromNumber = fromNumber;
    }

    /** Fast2SMS is used whenever app.sms.fast2sms.api-key is filled in; otherwise Twilio. Returns null on success, else a reason. */
    private String sendFast2Sms(String phoneNumber, String message) {
        String digits = toE164(phoneNumber).replaceAll("\\D", "");
        if (digits.startsWith("91") && digits.length() == 12) digits = digits.substring(2);
        if (digits.length() != 10) return "Enter a valid 10-digit Indian mobile number.";
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("route", fast2smsRoute);
        form.add("message", message);
        form.add("numbers", digits);
        form.add("flash", "0");
        try {
            String body = fast2sms.post().uri("/dev/bulkV2")
                    .header("authorization", fast2smsKey)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
                    .retrieve().body(String.class);
            if (body != null && body.contains("\"return\":true")) return null;
            log.severe("Fast2SMS did not accept the SMS: " + body);
            return "Fast2SMS said no: " + (body == null ? "empty reply" : body.length() < 200 ? body : "see the backend log");
        } catch (org.springframework.web.client.RestClientResponseException e) {
            String body = e.getResponseBodyAsString();
            log.severe("Fast2SMS rejected SMS: HTTP " + e.getStatusCode().value() + " " + body);
            if (e.getStatusCode().value() == 401 || body.contains("\"status_code\":412"))
                return "Fast2SMS rejected the API key. Copy it again from the Fast2SMS dashboard (Dev API), save application.yml and restart.";
            if (body.contains("\"status_code\":416") || body.toLowerCase().contains("balance"))
                return "Your Fast2SMS wallet has no balance. Recharge it (Fast2SMS needs a first recharge before the API works).";
            return "Fast2SMS said no (error " + e.getStatusCode().value() + "): " + (body.length() < 200 ? body : "see the backend log");
        } catch (RestClientException e) {
            log.log(Level.SEVERE, "Could not reach Fast2SMS", e);
            return "Could not reach Fast2SMS. Check the internet connection.";
        }
    }

    public DeliveryStatus send(String phoneNumber, String message, String description) {
        if (!fast2smsKey.isBlank()) {
            String problem = sendFast2Sms(phoneNumber, message);
            if (problem != null) log.severe("Fast2SMS failed for " + description + ": " + problem);
            return problem == null ? DeliveryStatus.SUBMITTED : DeliveryStatus.FAILED;
        }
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

    /** Sends a short test message and returns null when Twilio accepted it, or a plain-language reason when not. */
    public String test(String phoneNumber) {
        if (!fast2smsKey.isBlank())
            return sendFast2Sms(phoneNumber, "Test SMS from your pharmacy software. SMS is working.");
        if (accountSid.isBlank() || authToken.isBlank() || fromNumber.isBlank())
            return "Twilio is not configured. Fill in account-sid, auth-token and from-number in application.yml, then restart the backend.";
        String to = toE164(phoneNumber);
        if (!to.matches("^\\+\\d{11,15}$")) return "Enter a valid mobile number.";
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("To", to); form.add("From", fromNumber); form.add("Body", "Test SMS from your pharmacy software. SMS is working.");
        try {
            restClient.post().uri("/2010-04-01/Accounts/{accountSid}/Messages.json", accountSid)
                    .headers(headers -> headers.setBasicAuth(accountSid, authToken))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().toBodilessEntity();
            return null;
        } catch (org.springframework.web.client.RestClientResponseException e) {
            int c = e.getStatusCode().value();
            String body = e.getResponseBodyAsString();
            log.severe("Twilio test SMS rejected: HTTP " + c + " " + body);
            if (c == 401) return "Twilio rejected the Account SID or Auth Token (401). Copy both again from the Twilio console, save application.yml and restart the backend.";
            if (body.contains("21608")) return "This is a Twilio trial account, which can only text verified numbers. Verify " + to + " in the Twilio console first.";
            if (body.contains("21212") || body.contains("21606") || body.contains("21659")) return "The From number " + fromNumber + " is not a number on this Twilio account. Use a number you bought or verified there.";
            if (body.contains("21211") || body.contains("21614")) return to + " is not a valid mobile number.";
            if (body.contains("21408")) return "Twilio has not enabled SMS to India for this account. Enable India under Messaging, Geo permissions in the Twilio console.";
            String msg = body.replaceAll(".*\"message\":\\s*\"([^\"]*)\".*", "$1");
            return "Twilio said no (error " + c + "): " + (msg.length() < 200 ? msg : "see the backend log");
        } catch (RestClientException e) {
            log.log(Level.SEVERE, "Could not reach Twilio for the test SMS", e);
            return "Could not reach Twilio. Check the internet connection.";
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
