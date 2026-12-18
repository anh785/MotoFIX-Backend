package com.nhom6.motofix.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Component
public class HttpExpoPushClient implements ExpoPushClient {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient;
    private final URI apiUri;
    private final Duration readTimeout;
    private final String accessToken;

    public HttpExpoPushClient(
            @Value("${push.expo.api-url:https://exp.host/--/api/v2/push/send}") String apiUrl,
            @Value("${push.expo.access-token:}") String accessToken,
            @Value("${push.expo.connect-timeout:3s}") Duration connectTimeout,
            @Value("${push.expo.read-timeout:5s}") Duration readTimeout) {
        this.apiUri = URI.create(apiUrl);
        this.accessToken = accessToken != null ? accessToken.trim() : "";
        this.readTimeout = readTimeout;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .build();
    }

    @Override
    public List<ExpoPushTicket> sendBatch(List<ExpoPushMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return List.of();
        }
        try {
            String jsonBody = objectMapper.writeValueAsString(messages);
            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder(apiUri)
                    .timeout(readTimeout)
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody));

            if (!accessToken.isEmpty()) {
                reqBuilder.header("Authorization", "Bearer " + accessToken);
            }

            HttpResponse<String> response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status >= 500) {
                throw new IllegalStateException("Expo Push API transient server error: HTTP " + status);
            }
            if (status < 200 || status >= 300) {
                String bodySnippet = response.body() != null
                        ? response.body().replaceAll("ExponentPushToken\\[[^\\]]+\\]", "ExponentPushToken[***]")
                        : "";
                if (bodySnippet.length() > 300) {
                    bodySnippet = bodySnippet.substring(0, 300);
                }
                log.warn("Expo Push API returned HTTP {}: {}", status, bodySnippet);
                return List.of();
            }

            JsonNode root = objectMapper.readTree(response.body());
            JsonNode data = root.path("data");
            if (!data.isArray()) {
                return List.of();
            }

            List<ExpoPushTicket> tickets = new ArrayList<>();
            for (int i = 0; i < data.size() && i < messages.size(); i++) {
                JsonNode item = data.get(i);
                String ticketId = item.path("id").asText(null);
                String ticketStatus = item.path("status").asText("ok");
                String errorCode = item.path("details").path("error").asText(null);
                String message = item.path("message").asText(null);
                tickets.add(new ExpoPushTicket(ticketId, messages.get(i).to(), ticketStatus, errorCode, message));
            }
            return tickets;
        } catch (IOException ex) {
            throw new IllegalStateException("Expo Push API I/O failure: " + ex.getMessage(), ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Expo Push API call interrupted", ex);
        }
    }
}
