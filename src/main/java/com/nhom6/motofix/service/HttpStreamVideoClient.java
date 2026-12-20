package com.nhom6.motofix.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nhom6.motofix.config.StreamVideoProperties;
import com.nhom6.motofix.entity.User;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

@Slf4j
@Service
public class HttpStreamVideoClient implements StreamVideoGateway {

    private final StreamVideoProperties properties;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient;

    public HttpStreamVideoClient(StreamVideoProperties properties) {
        this.properties = properties;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.getConnectTimeout())
                .build();
    }

    @Override
    public boolean isConfigured() {
        return properties.isConfigured();
    }

    @Override
    public String getApiKey() {
        return properties.getApiKey() != null ? properties.getApiKey().trim() : "";
    }

    @Override
    public String getCallType() {
        String ct = properties.getCallType();
        return (ct != null && !ct.isBlank()) ? ct.trim() : "audio_call";
    }

    @Override
    public int getRingTimeoutSeconds() {
        long seconds = properties.getRingTimeout() != null ? properties.getRingTimeout().getSeconds() : 45L;
        return (int) Math.max(15L, Math.min(180L, seconds));
    }

    @Override
    public StreamUserToken generateUserToken(User user) {
        if (!isConfigured()) {
            throw new IllegalStateException("Stream Voice Calling is not configured");
        }
        Instant now = Instant.now();
        Instant expiresAt = now.plus(properties.getTokenTtl());
        String token = Jwts.builder()
                .claim("user_id", user.getId().toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(signingKey(), Jwts.SIG.HS256)
                .compact();
        return new StreamUserToken(token, expiresAt);
    }

    @Override
    public void upsertUsers(List<User> users) {
        if (!isConfigured() || users == null || users.isEmpty()) {
            return;
        }
        Map<String, Object> usersMap = new LinkedHashMap<>();
        for (User user : users) {
            if (user == null || user.getId() == null) continue;
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("id", user.getId().toString());
            entry.put("name", safeName(user));
            entry.put("role", "user");
            if (user.getAvatarUrl() != null && !user.getAvatarUrl().isBlank()) {
                entry.put("image", user.getAvatarUrl().trim());
            }
            usersMap.put(user.getId().toString(), entry);
        }
        Map<String, Object> payload = Map.of("users", usersMap);
        postJson("/api/v2/users", payload, true);
    }

    @Override
    public void createAudioCall(String callType, String callId, User caller, User callee, UUID bookingId) {
        if (!isConfigured()) {
            throw new IllegalStateException("Stream Voice Calling is not configured");
        }
        Map<String, Object> settingsOverride = Map.of(
                "video", Map.of(
                        "enabled", false,
                        "camera_default_on", false,
                        "target_resolution", Map.of("width", 240, "height", 240)
                ),
                "audio", Map.of("mic_default_on", true, "default_device", "speaker"),
                "screensharing", Map.of("enabled", false),
                "recording", Map.of("mode", "disabled"),
                "limits", Map.of("max_participants", 2),
                "ring", Map.of(
                        "auto_cancel_timeout_ms", getRingTimeoutSeconds() * 1000L,
                        "incoming_call_timeout_ms", getRingTimeoutSeconds() * 1000L
                )
        );
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("created_by_id", caller.getId().toString());
        data.put("members", List.of(
                Map.of("user_id", caller.getId().toString()),
                Map.of("user_id", callee.getId().toString())
        ));
        data.put("settings_override", settingsOverride);
        data.put("custom", Map.of(
                "bookingId", bookingId.toString(),
                "mode", "AUDIO_ONLY"
        ));

        Map<String, Object> body = Map.of(
                "data", data,
                "ring", true,
                "video", false
        );

        String path = "/api/v2/video/call/" + encode(callType) + "/" + encode(callId);
        postJson(path, body, true);
    }

    @Override
    public void endCall(String callType, String callId) {
        if (!isConfigured()) {
            return;
        }
        String path = "/api/v2/video/call/" + encode(callType) + "/" + encode(callId) + "/mark_ended";
        postJson(path, Map.of(), false);
    }

    private void postJson(String path, Object body, boolean throwOnError) {
        try {
            String base = properties.getBaseUrl().replaceAll("/+$", "");
            String url = base + path + "?api_key=" + encode(getApiKey());
            String json = objectMapper.writeValueAsString(body);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(properties.getReadTimeout())
                    .header("Content-Type", "application/json")
                    .header("stream-auth-type", "jwt")
                    .header("Authorization", generateServerToken())
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("Stream API {} returned HTTP {}", path, response.statusCode());
                if (throwOnError) {
                    throw new IllegalStateException("Stream API request failed with status " + response.statusCode());
                }
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            log.warn("Stream API {} interrupted", path);
            if (throwOnError) {
                throw new IllegalStateException("Stream API call interrupted", ie);
            }
        } catch (Exception ex) {
            log.warn("Stream API {} error: {}", path, ex.getClass().getSimpleName());
            if (throwOnError) {
                throw new IllegalStateException("Không thể kết nối dịch vụ gọi thoại Stream", ex);
            }
        }
    }

    private String generateServerToken() {
        Instant now = Instant.now();
        return Jwts.builder()
                .claim("server", true)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(300)))
                .signWith(signingKey(), Jwts.SIG.HS256)
                .compact();
    }

    private SecretKey signingKey() {
        byte[] secretBytes = properties.getApiSecret().trim().getBytes(StandardCharsets.UTF_8);
        return Keys.hmacShaKeyFor(secretBytes);
    }

    private static String safeName(User user) {
        if (user.getFullName() != null && !user.getFullName().isBlank()) {
            return user.getFullName().trim();
        }
        return "Người dùng MotoFix";
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
