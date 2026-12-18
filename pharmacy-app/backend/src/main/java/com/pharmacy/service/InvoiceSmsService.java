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
    private final SmsLogService smsLog;

    @org.springframework.beans.factory.annotation.Value("${app.sms.invoice.pharmacy-name:}")
    private String configuredPharmacyName;
    @org.springframework.beans.factory.annotation.Value("${app.sms.invoice.template:Thank you for shopping at {pharmacy}. Bill {invoiceNo}, Rs.{amount}.}")
    private String template;

    public void sendInvoiceTotal(Sale sale) {
        if (sale.getCustomerPhone() == null || sale.getCustomerPhone().isBlank()) {
            log.warning("Invoice SMS not sent for " + sale.getInvoiceNo() + ": customer phone is missing.");
            return;
        }

        String pharmacyName = configuredPharmacyName != null && !configuredPharmacyName.isBlank()
                ? configuredPharmacyName : (sale.getPharmacyName() == null ? "" : sale.getPharmacyName());
        String total = sale.getGrandTotal().setScale(2, RoundingMode.HALF_UP).toPlainString();
        String date = sale.getInvoiceDate() == null ? ""
                : sale.getInvoiceDate().format(java.time.format.DateTimeFormatter.ofPattern("dd-MMM-yyyy", java.util.Locale.ENGLISH));
        String message = template
                .replace("{pharmacy}", pharmacyName)
                .replace("{invoiceNo}", String.valueOf(sale.getInvoiceNo()))
                .replace("{date}", date)
                .replace("{total}", total)
                .replace("{amount}", String.format(java.util.Locale.ENGLISH, "%,.2f", sale.getGrandTotal().setScale(2, RoundingMode.HALF_UP)))
                .replace("{paymentMode}", sale.getPaymentMode() == null ? "" : sale.getPaymentMode().toString())
                .replace("{customer}", sale.getCustomerName() == null ? "" : sale.getCustomerName());
        String phone = sale.getCustomerPhone();
        String branchId = sale.getBranchId();
        String invoiceNo = sale.getInvoiceNo();
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            TwilioSmsSender.DeliveryStatus status = smsSender.send(phone, message,
                    "invoice SMS for " + sale.getInvoiceNo());
            smsLog.record(branchId, "INVOICE", invoiceNo, status.name());
            if (status != TwilioSmsSender.DeliveryStatus.SUBMITTED)
                log.warning("Invoice SMS not submitted for " + sale.getInvoiceNo() + ": " + status + ".");
        });
    }
}
