package com.nhom6.motofix.controller;

import com.nhom6.motofix.dto.request.EndVoiceCallRequest;
import com.nhom6.motofix.dto.respond.VoiceCallResponse;
import com.nhom6.motofix.dto.respond.VoiceConfigResponse;
import com.nhom6.motofix.dto.respond.VoiceTokenResponse;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.service.VoiceCallService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class VoiceCallController {

    private final VoiceCallService voiceCallService;

    @GetMapping("/api/voice/config")
    public ResponseEntity<VoiceConfigResponse> getConfig() {
        return ResponseEntity.ok(voiceCallService.getConfig());
    }

    @PostMapping("/api/voice/token")
    public ResponseEntity<VoiceTokenResponse> issueToken(@AuthenticationPrincipal User user) {
        return ResponseEntity.ok(voiceCallService.issueUserToken(user));
    }

    @PostMapping("/api/bookings/{bookingId}/voice-calls")
    public ResponseEntity<VoiceCallResponse> startCall(
            @PathVariable UUID bookingId,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(voiceCallService.startCall(bookingId, user));
    }

    @GetMapping("/api/bookings/{bookingId}/voice-calls/active")
    public ResponseEntity<VoiceCallResponse> getActiveCall(
            @PathVariable UUID bookingId,
            @AuthenticationPrincipal User user
    ) {
        return voiceCallService.getActiveCall(bookingId, user)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/api/bookings/{bookingId}/voice-calls/{callId}/accept")
    public ResponseEntity<VoiceCallResponse> acceptCall(
            @PathVariable UUID bookingId,
            @PathVariable UUID callId,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(voiceCallService.acceptCall(bookingId, callId, user));
    }

    @PostMapping("/api/bookings/{bookingId}/voice-calls/{callId}/reject")
    public ResponseEntity<VoiceCallResponse> rejectCall(
            @PathVariable UUID bookingId,
            @PathVariable UUID callId,
            @AuthenticationPrincipal User user
    ) {
        return ResponseEntity.ok(voiceCallService.rejectCall(bookingId, callId, user));
    }

    @PostMapping("/api/bookings/{bookingId}/voice-calls/{callId}/end")
    public ResponseEntity<VoiceCallResponse> endCall(
            @PathVariable UUID bookingId,
            @PathVariable UUID callId,
            @RequestBody(required = false) EndVoiceCallRequest request,
            @AuthenticationPrincipal User user
    ) {
        String reason = request != null ? request.reason() : null;
        return ResponseEntity.ok(voiceCallService.endCall(bookingId, callId, user, reason));
    }
}
