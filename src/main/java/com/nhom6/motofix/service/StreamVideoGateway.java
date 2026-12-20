package com.nhom6.motofix.service;

import com.nhom6.motofix.entity.User;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface StreamVideoGateway {

    record StreamUserToken(String token, Instant expiresAt) {}

    boolean isConfigured();

    String getApiKey();

    String getCallType();

    int getRingTimeoutSeconds();

    StreamUserToken generateUserToken(User user);

    void upsertUsers(List<User> users);

    void createAudioCall(String callType, String callId, User caller, User callee, UUID bookingId);

    void endCall(String callType, String callId);
}
