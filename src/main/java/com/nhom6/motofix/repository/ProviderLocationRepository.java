package com.nhom6.motofix.repository;

import com.nhom6.motofix.entity.ProviderLocation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProviderLocationRepository extends JpaRepository<ProviderLocation, UUID> {

    Optional<ProviderLocation> findByProviderId(UUID providerId);

    @Query("""
            SELECT pl.providerId FROM ProviderLocation pl
            WHERE pl.providerId IN :providerIds
              AND pl.recordedAt >= :minRecordedAt
              AND pl.accuracyM <= :maxAccuracyM
            """)
    List<UUID> findFreshProviderIds(
            @Param("providerIds") List<UUID> providerIds,
            @Param("minRecordedAt") LocalDateTime minRecordedAt,
            @Param("maxAccuracyM") double maxAccuracyM
    );

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO public.provider_locations (
                provider_id, latitude, longitude, location, accuracy_m, heading, speed_mps, recorded_at, updated_at
            ) VALUES (
                :providerId, :latitude, :longitude,
                extensions.ST_SetSRID(extensions.ST_MakePoint(:longitude, :latitude), 4326)::extensions.geography,
                :accuracyM, :heading, :speedMps, :recordedAt, :updatedAt
            )
            ON CONFLICT (provider_id) DO UPDATE SET
                latitude = EXCLUDED.latitude,
                longitude = EXCLUDED.longitude,
                location = EXCLUDED.location,
                accuracy_m = EXCLUDED.accuracy_m,
                heading = EXCLUDED.heading,
                speed_mps = EXCLUDED.speed_mps,
                recorded_at = EXCLUDED.recorded_at,
                updated_at = EXCLUDED.updated_at
            WHERE EXCLUDED.recorded_at > public.provider_locations.recorded_at
            """, nativeQuery = true)
    int upsertIfNewer(
            @Param("providerId") UUID providerId,
            @Param("latitude") double latitude,
            @Param("longitude") double longitude,
            @Param("accuracyM") double accuracyM,
            @Param("heading") Double heading,
            @Param("speedMps") Double speedMps,
            @Param("recordedAt") LocalDateTime recordedAt,
            @Param("updatedAt") LocalDateTime updatedAt
    );
}
