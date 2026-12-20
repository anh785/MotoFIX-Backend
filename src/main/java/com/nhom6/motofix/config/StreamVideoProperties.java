package com.nhom6.motofix.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
@ConfigurationProperties(prefix = "voice.stream")
@Getter
@Setter
public class StreamVideoProperties {
    private boolean enabled = false;
    private String apiKey = "";
    private String apiSecret = "";
    private String baseUrl = "https://video.stream-io-api.com";
    private String callType = "audio_call";
    private Duration tokenTtl = Duration.ofHours(1);
    private Duration ringTimeout = Duration.ofSeconds(45);
    private Duration connectTimeout = Duration.ofSeconds(3);
    private Duration readTimeout = Duration.ofSeconds(5);

    public boolean isConfigured() {
        return enabled
                && apiKey != null && !apiKey.isBlank()
                && apiSecret != null && !apiSecret.isBlank();
    }
}
