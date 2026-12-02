package com.nhom6.motofix.entity;

import java.time.Instant;
import java.util.UUID;

public interface NearbyProviderView {
    UUID getId();
    Double getDistanceM();
    Double getLatitude();
    Double getLongitude();
    Float getServiceRadiusKm();
    Instant getRecordedAt();
}
