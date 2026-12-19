package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.pharmacy.model.StockRequest;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

class StockAvailabilitySmsServiceTest {
    @Test
    void submitsAvailabilityMessageToTwilioWithConfiguredSender() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        StockAvailabilitySmsService service = new StockAvailabilitySmsService(
                new TwilioSmsSender(builder, "AC123", "secret", "+15551234567", "", "q"),
                org.mockito.Mockito.mock(SmsLogService.class));
        MultiValueMap<String, String> expectedForm = new LinkedMultiValueMap<>();
        expectedForm.add("To", "+919876543210");
        expectedForm.add("From", "+15551234567");
        expectedForm.add("Body", "Your requested medicine, Crocin, is now available. "
                + "Please collect it from the pharmacy.");

        server.expect(requestTo("https://api.twilio.com/2010-04-01/Accounts/AC123/Messages.json"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Basic " + Base64.getEncoder()
                        .encodeToString("AC123:secret".getBytes(StandardCharsets.UTF_8))))
                .andExpect(content().formData(expectedForm))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        StockRequest request = StockRequest.builder().id("request-1").mobileNo("+919876543210")
                .medicineName("Crocin").build();
        assertEquals(StockAvailabilitySmsService.DeliveryStatus.SUBMITTED,
                service.sendAvailabilityNotification(request));
        server.verify();
    }

    @Test
    void reportsMissingConfigurationWithoutSendingARequest() {
        StockAvailabilitySmsService service = new StockAvailabilitySmsService(
                new TwilioSmsSender(RestClient.builder(), "", "", "", "", "q"),
                org.mockito.Mockito.mock(SmsLogService.class));
        StockRequest request = StockRequest.builder().id("request-1").mobileNo("+919876543210")
                .medicineName("Crocin").build();

        assertEquals(StockAvailabilitySmsService.DeliveryStatus.NOT_CONFIGURED,
                service.sendAvailabilityNotification(request));
    }
}
