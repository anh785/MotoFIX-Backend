package com.nhom6.motofix.entity;

import com.nhom6.motofix.config.UtcInstantAttributeConverter;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.PaymentMethod;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "bookings")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class Booking {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "problem_description", nullable = false, columnDefinition = "TEXT")
    private String problemDescription;

    @Column(name = "address", columnDefinition = "TEXT")
    private String address;

    @Column(name = "vehicle_brand", length = 100)
    private String vehicleBrand;

    @Column(name = "vehicle_model", length = 100)
    private String vehicleModel;

    @Column(name = "vehicle_license_plate", length = 30)
    private String vehicleLicensePlate;

    @Column(name = "search_round")
    private Integer searchRound = 1;

    @Convert(converter = UtcInstantAttributeConverter.class)
    @Column(name = "last_search_at")
    private Instant lastSearchAt;

    @Column(name = "last_search_candidates_count")
    private Integer lastSearchCandidatesCount;

    @Column(nullable = false)
    private Double latitude;

    @Column(nullable = false)
    private Double longitude;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private BookingStatus status = BookingStatus.SEARCHING;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", length = 20)
    private PaymentMethod paymentMethod;

    @Convert(converter = UtcInstantAttributeConverter.class)
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Convert(converter = UtcInstantAttributeConverter.class)
    @Column(name = "updated_at")
    private Instant updatedAt;

    @Convert(converter = UtcInstantAttributeConverter.class)
    @Column(name = "completed_at")
    private Instant completedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false)
    private User customer;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "provider_id")
    private ProviderProfile provider;

    @OneToMany(mappedBy = "booking", fetch = FetchType.LAZY)
    private List<BookingOffer> offers = new ArrayList<>();

    @OneToMany(mappedBy = "booking", fetch = FetchType.LAZY)
    private List<RepairQuote> quotes = new ArrayList<>();

    @OneToMany(mappedBy = "booking", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<BookingMedia> media = new ArrayList<>();

    @OneToOne(mappedBy = "booking", fetch = FetchType.LAZY)
    private Review review;

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (lastSearchAt == null) {
            lastSearchAt = createdAt;
        }
        if (updatedAt == null) {
            updatedAt = now;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }

    public void addMedia(BookingMedia m) {
        media.add(m);
        m.setBooking(this);
    }
}
