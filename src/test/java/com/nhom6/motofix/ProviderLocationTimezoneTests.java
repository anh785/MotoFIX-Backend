package com.nhom6.motofix;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.nhom6.motofix.dto.request.UpdateProviderLocationRequest;
import com.nhom6.motofix.dto.respond.BookingProviderLocationResponse;
import com.nhom6.motofix.dto.respond.ProviderLocationResponse;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.ProviderLocation;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.ApprovalStatus;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.exception.BadRequestException;
import com.nhom6.motofix.mapper.BookingMapper;
import com.nhom6.motofix.mapper.ProviderProfileMapper;
import com.nhom6.motofix.repository.BookingOfferRepository;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ProviderLocationRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.repository.RoleRepository;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.service.BookingRouteService;
import com.nhom6.motofix.service.BookingSearchPolicy;
import com.nhom6.motofix.service.BookingService;
import com.nhom6.motofix.service.MapboxService;
import com.nhom6.motofix.service.ProviderService;
import com.nhom6.motofix.service.SupabaseStorageService;
import com.nhom6.motofix.service.WebSocketSyncService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ProviderLocationTimezoneTests {

    private static final Instant NOW = Instant.parse("2026-12-06T05:19:32.861942Z");
    private static final Instant RECORDED_AT = Instant.parse("2026-12-06T05:19:20.656Z");

    private ObjectMapper createMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        return mapper;
    }

    private ProviderService buildProviderService(
            ProviderProfileRepository profileRepo,
            ProviderLocationRepository locationRepo,
            BookingRepository bookingRepo,
            WebSocketSyncService wsSync,
            ZoneId zoneId
    ) {
        ProviderService service = new ProviderService(
                profileRepo,
                locationRepo,
                mock(ProviderProfileMapper.class),
                mock(BookingOfferRepository.class),
                bookingRepo,
                mock(RoleRepository.class),
                mock(UserRepository.class),
                mock(BookingMapper.class),
                wsSync,
                mock(SupabaseStorageService.class)
        );
        ReflectionTestUtils.setField(service, "locationMaxAge", Duration.ofSeconds(300));
        ReflectionTestUtils.setField(service, "locationMaxAccuracyM", 200.0);
        service.setClock(Clock.fixed(NOW, zoneId));
        return service;
    }

    private BookingService buildBookingService(
            BookingRepository bookingRepo,
            ProviderLocationRepository locationRepo,
            ZoneId zoneId
    ) {
        BookingService service = new BookingService(
                mock(BookingMapper.class),
                bookingRepo,
                mock(UserRepository.class),
                mock(ProviderProfileRepository.class),
                locationRepo,
                mock(BookingOfferRepository.class),
                mock(com.nhom6.motofix.repository.RepairQuoteRepository.class),
                mock(WebSocketSyncService.class),
                mock(BookingSearchPolicy.class),
                mock(MapboxService.class),
                mock(BookingRouteService.class),
                mock(PlatformTransactionManager.class),
                mock(EntityManager.class)
        );
        ReflectionTestUtils.setField(service, "locationMaxAge", Duration.ofSeconds(300));
        ReflectionTestUtils.setField(service, "locationMaxAccuracyM", 200.0);
        service.setClock(Clock.fixed(NOW, zoneId));
        return service;
    }

    @Test
    void providerAndBookingLocationResponsesSerializeUtcWithZSuffixInBothTimezones() throws Exception {
        ObjectMapper mapper = createMapper();
        UUID userId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        User user = new User();
        user.setId(userId);
        user.setCurrentRole("PROVIDER");

        ProviderProfile profile = new ProviderProfile();
        profile.setId(providerId);
        profile.setUser(user);
        profile.setApprovalStatus(ApprovalStatus.APPROVED);

        Booking booking = new Booking();
        booking.setId(bookingId);
        booking.setCustomer(user);
        booking.setProvider(profile);
        booking.setStatus(BookingStatus.PROVIDER_EN_ROUTE);

        ProviderLocation stored = new ProviderLocation(
                providerId, 10.768, 106.685, 108.0, 90.0, 5.0, RECORDED_AT, NOW
        );

        UpdateProviderLocationRequest req = new UpdateProviderLocationRequest(
                10.768, 106.685, 108.0, 90.0, 5.0, RECORDED_AT
        );

        for (ZoneId zone : List.of(ZoneId.of("UTC"), ZoneId.of("Asia/Ho_Chi_Minh"))) {
            ProviderProfileRepository profileRepo = mock(ProviderProfileRepository.class);
            ProviderLocationRepository locationRepo = mock(ProviderLocationRepository.class);
            BookingRepository bookingRepo = mock(BookingRepository.class);
            WebSocketSyncService wsSync = mock(WebSocketSyncService.class);

            when(profileRepo.findByUserId(userId)).thenReturn(Optional.of(profile));
            when(locationRepo.upsertIfNewer(eq(providerId), anyDouble(), anyDouble(), anyDouble(), any(), any(), eq(RECORDED_AT), eq(NOW)))
                    .thenReturn(1);
            when(locationRepo.findByProviderId(providerId)).thenReturn(Optional.of(stored));
            when(bookingRepo.findActiveBookingsByProviderId(providerId, List.of(BookingStatus.PROVIDER_EN_ROUTE)))
                    .thenReturn(List.of(booking));
            when(bookingRepo.findByIdWithCustomerAndProvider(bookingId)).thenReturn(Optional.of(booking));

            ProviderService providerService = buildProviderService(profileRepo, locationRepo, bookingRepo, wsSync, zone);
            BookingService bookingService = buildBookingService(bookingRepo, locationRepo, zone);

            ProviderLocationResponse restLoc = providerService.updateLocation(user, req);
            assertEquals(RECORDED_AT, restLoc.recordedAt());
            assertEquals(NOW, restLoc.updatedAt());
            assertFalse(restLoc.stale());
            assertTrue(restLoc.updated());

            ArgumentCaptor<BookingProviderLocationResponse> wsCaptor =
                    ArgumentCaptor.forClass(BookingProviderLocationResponse.class);
            verify(wsSync).notifyProviderLocationUpdated(eq(booking), wsCaptor.capture(), eq(userId));
            assertEquals(RECORDED_AT, wsCaptor.getValue().recordedAt());
            assertEquals(NOW, wsCaptor.getValue().updatedAt());

            BookingProviderLocationResponse bookingLoc = bookingService.getProviderLocation(bookingId, user);
            assertEquals(RECORDED_AT, bookingLoc.recordedAt());
            assertEquals(NOW, bookingLoc.updatedAt());
            assertFalse(bookingLoc.stale());

            JsonNode restJson = mapper.readTree(mapper.writeValueAsString(restLoc));
            JsonNode wsJson = mapper.readTree(mapper.writeValueAsString(wsCaptor.getValue()));
            JsonNode bookingJson = mapper.readTree(mapper.writeValueAsString(bookingLoc));

            for (JsonNode node : List.of(restJson, wsJson, bookingJson)) {
                assertEquals("2026-12-06T05:19:20.656Z", node.get("recordedAt").asText());
                assertEquals("2026-12-06T05:19:32.861942Z", node.get("updatedAt").asText());
            }
        }
    }

    @Test
    void enforces300sMaxAgeAnd200mAccuracyThresholds() {
        UUID userId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();

        User user = new User();
        user.setId(userId);
        user.setCurrentRole("PROVIDER");

        ProviderProfile profile = new ProviderProfile();
        profile.setId(providerId);
        profile.setUser(user);
        profile.setApprovalStatus(ApprovalStatus.APPROVED);

        ProviderProfileRepository profileRepo = mock(ProviderProfileRepository.class);
        ProviderLocationRepository locationRepo = mock(ProviderLocationRepository.class);
        BookingRepository bookingRepo = mock(BookingRepository.class);
        when(profileRepo.findByUserId(userId)).thenReturn(Optional.of(profile));
        when(locationRepo.upsertIfNewer(any(), anyDouble(), anyDouble(), anyDouble(), any(), any(), any(), any())).thenReturn(1);
        when(bookingRepo.findActiveBookingsByProviderId(any(), any())).thenReturn(List.of());

        ProviderService service = buildProviderService(
                profileRepo, locationRepo, bookingRepo, mock(WebSocketSyncService.class), ZoneId.of("UTC")
        );

        // 200s old & 108m accuracy -> accepted
        Instant validRecordedAt = NOW.minusSeconds(200);
        when(locationRepo.findByProviderId(providerId)).thenReturn(Optional.of(
                new ProviderLocation(providerId, 10.768, 106.685, 108.0, null, null, validRecordedAt, NOW)
        ));
        ProviderLocationResponse ok = service.updateLocation(
                user, new UpdateProviderLocationRequest(10.768, 106.685, 108.0, null, null, validRecordedAt)
        );
        assertFalse(ok.stale());
        assertTrue(ok.updated());

        // The age and accuracy thresholds are inclusive.
        for (double accuracy : List.of(199.0, 200.0)) {
            Instant boundary = NOW.minusSeconds(300);
            when(locationRepo.findByProviderId(providerId)).thenReturn(Optional.of(
                    new ProviderLocation(providerId, 10.768, 106.685, accuracy, null, null, boundary, NOW)
            ));
            ProviderLocationResponse atLimit = service.updateLocation(user,
                    new UpdateProviderLocationRequest(10.768, 106.685, accuracy, null, null, boundary));
            assertFalse(atLimit.stale());
            assertEquals(boundary, atLimit.recordedAt());
        }

        // 201m accuracy -> rejected
        assertThrows(BadRequestException.class, () -> service.updateLocation(
                user, new UpdateProviderLocationRequest(10.768, 106.685, 201.0, null, null, NOW)
        ));

        // 301s old -> rejected
        assertThrows(BadRequestException.class, () -> service.updateLocation(
                user, new UpdateProviderLocationRequest(10.768, 106.685, 50.0, null, null, NOW.minusSeconds(301))
        ));
    }
}
