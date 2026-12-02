package com.nhom6.motofix.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "provider_locations")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class ProviderLocation {
    @Id
    @Column(name = "provider_id")
    private UUID providerId;

    @Column(nullable = false)
    private Double latitude;

    @Column(nullable = false)
    private Double longitude;

    @Column(name = "accuracy_m", nullable = false)
    private Double accuracyM;

    @Column(name = "heading")
    private Double heading;

    @Column(name = "speed_mps")
    private Double speedMps;

    @Column(name = "recorded_at", nullable = false)
    private LocalDateTime recordedAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
