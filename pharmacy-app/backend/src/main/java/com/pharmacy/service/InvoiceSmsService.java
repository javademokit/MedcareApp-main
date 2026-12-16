package com.pharmacy.service;

import com.pharmacy.model.Sale;
import java.math.RoundingMode;
import java.util.logging.Logger;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class InvoiceSmsService {
    private static final Logger log = Logger.getLogger(InvoiceSmsService.class.getName());

    private final TwilioSmsSender smsSender;

    public void sendInvoiceTotal(Sale sale) {
        if (sale.getCustomerPhone() == null || sale.getCustomerPhone().isBlank()) {
            log.warning("Invoice SMS not sent for " + sale.getInvoiceNo() + ": customer phone is missing.");
            return;
        }

        String pharmacyName = sale.getPharmacyName();
        String greeting = pharmacyName == null || pharmacyName.isBlank()
                ? "Thank you for shopping with us."
                : "Thank you for shopping at " + pharmacyName + ".";
        String total = sale.getGrandTotal().setScale(2, RoundingMode.HALF_UP).toPlainString();
        String message = greeting + " Invoice " + sale.getInvoiceNo()
                + " total amount: ₹" + total + ".";
        TwilioSmsSender.DeliveryStatus status = smsSender.send(sale.getCustomerPhone(), message,
                "invoice SMS for " + sale.getInvoiceNo());
        if (status != TwilioSmsSender.DeliveryStatus.SUBMITTED)
            log.warning("Invoice SMS not submitted for " + sale.getInvoiceNo() + ": " + status + ".");
    }
}
