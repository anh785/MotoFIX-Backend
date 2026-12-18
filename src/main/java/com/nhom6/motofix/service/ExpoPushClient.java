package com.nhom6.motofix.service;

import java.util.List;
import java.util.Map;

public interface ExpoPushClient {

    record ExpoPushMessage(
            String to,
            String title,
            String body,
            String channelId,
            String sound,
            String priority,
            Map<String, Object> data) {
    }

    record ExpoPushTicket(
            String id,
            String token,
            String status,
            String errorCode,
            String message) {
        public boolean isDeviceNotRegistered() {
            return "error".equalsIgnoreCase(status) && "DeviceNotRegistered".equalsIgnoreCase(errorCode);
        }
    }

    List<ExpoPushTicket> sendBatch(List<ExpoPushMessage> messages);
}
