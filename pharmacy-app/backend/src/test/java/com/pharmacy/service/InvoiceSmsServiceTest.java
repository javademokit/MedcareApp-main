package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pharmacy.model.Sale;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class InvoiceSmsServiceTest {
    @Mock private TwilioSmsSender smsSender;
    @InjectMocks private InvoiceSmsService invoiceSmsService;

    @Test
    void sendsInvoiceNumberAndBillTotalToCustomer() {
        Sale sale = Sale.builder().customerPhone("9876543210").invoiceNo("INV/2026-27/000001")
                .pharmacyName("Example Pharmacy").grandTotal(new BigDecimal("103.95")).build();
        when(smsSender.send(eq("9876543210"), anyString(),
                eq("invoice SMS for INV/2026-27/000001")))
                .thenReturn(TwilioSmsSender.DeliveryStatus.SUBMITTED);

        invoiceSmsService.sendInvoiceTotal(sale);

        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(smsSender).send(eq("9876543210"), message.capture(), eq("invoice SMS for INV/2026-27/000001"));
        assertTrue(message.getValue().contains("INV/2026-27/000001"));
        assertTrue(message.getValue().contains("₹103.95"));
    }

    @Test
    void doesNotAttemptDeliveryWithoutCustomerPhone() {
        Sale sale = Sale.builder().invoiceNo("INV/2026-27/000001").grandTotal(BigDecimal.ONE).build();

        invoiceSmsService.sendInvoiceTotal(sale);

        verify(smsSender, never()).send(anyString(), anyString(), anyString());
    }
}
