package com.nhom6.motofix.entity;

import com.nhom6.motofix.enums.VoiceCallStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "voice_calls", indexes = {
        @Index(name = "idx_voice_calls_booking_created", columnList = "booking_id, created_at"),
        @Index(name = "idx_voice_calls_status_started", columnList = "status, started_at")
})
@Getter
@Setter
@NoArgsConstructor
public class VoiceCall {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "booking_id", nullable = false)
    private Booking booking;

    @Column(name = "stream_call_type", nullable = false, length = 32)
    private String streamCallType = "audio_call";

    @Column(name = "stream_call_id", nullable = false, unique = true, length = 128)
    private String streamCallId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "caller_id", nullable = false)
    private User caller;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "callee_id", nullable = false)
    private User callee;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private VoiceCallStatus status;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "answered_at")
    private Instant answeredAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "duration_seconds")
    private Integer durationSeconds;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "ended_by_id")
    private User endedBy;

    @Column(name = "end_reason", length = 64)
    private String endReason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    public void prePersist() {
        Instant now = Instant.now();
        if (id == null) id = UUID.randomUUID();
        if (startedAt == null) startedAt = now;
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
        if (streamCallType == null || streamCallType.isBlank()) streamCallType = "audio_call";
    }

    @PreUpdate
    public void preUpdate() {
        updatedAt = Instant.now();
    }
}
