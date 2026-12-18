package com.nhom6.motofix.controller;

import com.nhom6.motofix.dto.request.RegisterPushTokenRequest;
import com.nhom6.motofix.dto.request.UnregisterPushTokenRequest;
import com.nhom6.motofix.dto.respond.MessageResponse;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.service.PushNotificationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/push-tokens")
@RequiredArgsConstructor
public class PushTokenController {

    private final PushNotificationService pushNotificationService;

    @PostMapping
    public ResponseEntity<MessageResponse> register(
            @AuthenticationPrincipal User currentUser,
            @Valid @RequestBody RegisterPushTokenRequest request
    ) {
        pushNotificationService.registerToken(currentUser, request);
        return ResponseEntity.ok(new MessageResponse("Push token registered"));
    }

    @DeleteMapping
    public ResponseEntity<MessageResponse> unregister(
            @AuthenticationPrincipal User currentUser,
            @RequestParam(name = "expoPushToken", required = false) String queryToken,
            @RequestBody(required = false) UnregisterPushTokenRequest body
    ) {
        String token = (body != null && body.expoPushToken() != null && !body.expoPushToken().isBlank())
                ? body.expoPushToken()
                : queryToken;
        pushNotificationService.unregisterToken(currentUser, token);
        return ResponseEntity.ok(new MessageResponse("Push token unregistered"));
    }
}
