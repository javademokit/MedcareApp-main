package com.pharmacy.service;

import com.pharmacy.model.StockRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class StockAvailabilitySmsService {
    private final TwilioSmsSender smsSender;
    private final SmsLogService smsLog;

    public enum DeliveryStatus {
        SUBMITTED, NOT_CONFIGURED, FAILED, MISSING_PHONE
    }

    public DeliveryStatus sendAvailabilityNotification(StockRequest request) {
        if (request.getMobileNo() == null || request.getMobileNo().isBlank()) {
            return DeliveryStatus.MISSING_PHONE;
        }
        TwilioSmsSender.DeliveryStatus sent = smsSender.send(request.getMobileNo(),
                "Your requested medicine, " + request.getMedicineName()
                        + ", is now available. Please collect it from the pharmacy.",
                "availability SMS for stock request " + request.getId());
        smsLog.record(request.getBranchId(), "STOCK_AVAILABLE", request.getId(), sent.name());
        return switch (sent) {
            case SUBMITTED -> DeliveryStatus.SUBMITTED;
            case NOT_CONFIGURED -> DeliveryStatus.NOT_CONFIGURED;
            case FAILED -> DeliveryStatus.FAILED;
        };
    }
}
