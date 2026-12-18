package com.nhom6.motofix.entity;

import com.nhom6.motofix.config.UtcInstantAttributeConverter;
import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "user_push_tokens")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class UserPushToken {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "expo_push_token", nullable = false, unique = true, length = 255)
    private String expoPushToken;

    @Column(name = "platform", nullable = false, length = 16)
    private String platform;

    @Column(name = "device_id", length = 128)
    private String deviceId;

    @Column(name = "active_role", nullable = false, length = 20)
    private String activeRole;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Convert(converter = UtcInstantAttributeConverter.class)
    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    @Convert(converter = UtcInstantAttributeConverter.class)
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Convert(converter = UtcInstantAttributeConverter.class)
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
        if (lastSeenAt == null) lastSeenAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }
}
