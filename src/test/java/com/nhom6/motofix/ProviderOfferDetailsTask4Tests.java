package com.nhom6.motofix;

import com.nhom6.motofix.entity.*;
import com.nhom6.motofix.enums.*;
import com.nhom6.motofix.repository.*;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.BookingService;
import com.nhom6.motofix.dto.request.CancelBookingRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@Transactional
class ProviderOfferDetailsTask4Tests {
    @Autowired WebApplicationContext context;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired ProviderProfileRepository providers;
    @Autowired BookingRepository bookings;
    @Autowired BookingOfferRepository offers;
    @Autowired BookingService bookingService;
    @Autowired JwtService jwt;
    MockMvc mvc;
    User customer, providerUser;
    ProviderProfile provider;
    Booking booking;
    String token;

    private User user(String roleName) {
        Role role = roles.findByName(roleName).orElseGet(() -> {
            Role r = new Role(); r.setName(roleName); return roles.save(r);
        });
        User u = new User(); UUID suffix = UUID.randomUUID();
        u.setFullName("Task 4"); u.setEmail("t4_" + suffix + "@motofix.vn");
        u.setPhone("04" + String.format("%015d", suffix.getLeastSignificantBits() & 0x3FFFFFFFFFFFFL));
        u.setPasswordHash("test-only"); u.setStatus("active"); u.setCurrentRole(roleName);
        u.getRoles().add(role); return users.save(u);
    }

    private ProviderProfile profile(User user) {
        ProviderProfile p = new ProviderProfile(); p.setUser(user); p.setBusinessName("Task 4");
        p.setApprovalStatus(ApprovalStatus.APPROVED); p.setActive(true); return providers.save(p);
    }

    private BookingOffer offer(OfferStatus status, Instant expiresAt) {
        BookingOffer o = new BookingOffer(); o.setBooking(booking); o.setProvider(provider);
        o.setStatus(status); o.setDistanceM(250d); o.setExpiresAt(expiresAt);
        o.setEstimatedMin(BigDecimal.valueOf(100000)); o.setEstimatedMax(BigDecimal.valueOf(150000));
        o.setEstimatedArrivalMinutes(12); o.setNote("Đến trong 12 phút"); return offers.saveAndFlush(o);
    }

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        customer = user("CUSTOMER"); providerUser = user("PROVIDER"); provider = profile(providerUser);
        token = jwt.generateToken(providerUser);
        booking = new Booking(); booking.setCustomer(customer); booking.setLatitude(16.1); booking.setLongitude(106.2);
        booking.setAddress("Điểm cứu hộ"); booking.setProblemDescription("Thủng lốp");
        booking.setVehicleBrand("Honda"); booking.setVehicleModel("Wave"); booking.setVehicleLicensePlate("59-A1 12345");
        BookingMedia media = new BookingMedia(); media.setType(MediaType.IMAGE); media.setUrl("https://example.com/repair.jpg");
        booking.addMedia(media); booking = bookings.saveAndFlush(booking);
    }

    private String detail(String kind, UUID id) { return "/api/providers/" + kind + "/" + id; }

    @Test
    void acceptedPastPendingTtlReturnsCompleteSnapshotAndMatchesList() throws Exception {
        BookingOffer o = offer(OfferStatus.ACCEPTED, Instant.now().minus(Duration.ofDays(1)));
        mvc.perform(get(detail("accepted-offers", o.getId())).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.offerId").value(o.getId().toString()))
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.problemDescription").value("Thủng lốp"))
                .andExpect(jsonPath("$.address").value("Điểm cứu hộ"))
                .andExpect(jsonPath("$.latitude").value(16.1)).andExpect(jsonPath("$.longitude").value(106.2))
                .andExpect(jsonPath("$.vehicleBrand").value("Honda")).andExpect(jsonPath("$.vehicleModel").value("Wave"))
                .andExpect(jsonPath("$.vehicleLicensePlate").value("59-A1 12345"))
                .andExpect(jsonPath("$.media[0].url").value("https://example.com/repair.jpg"))
                .andExpect(jsonPath("$.distanceM").value(250))
                .andExpect(jsonPath("$.estimatedMin").value(100000)).andExpect(jsonPath("$.estimatedMax").value(150000))
                .andExpect(jsonPath("$.estimatedArrivalMinutes").value(12)).andExpect(jsonPath("$.note").value("Đến trong 12 phút"));
        mvc.perform(get("/api/providers/accepted-offers").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].offerId").value(o.getId().toString()));
    }

    @Test
    void statusesAndDeadlinesAreConsistentBetweenBothListsAndDetails() throws Exception {
        for (OfferStatus state : OfferStatus.values()) {
            for (boolean live : new boolean[]{true, false}) {
                BookingOffer o = offer(state, Instant.now().plus(Duration.ofHours(live ? 1 : -1)));
                for (String kind : new String[]{"incoming-offers", "accepted-offers"}) {
                    boolean valid = kind.equals("accepted-offers") ? state == OfferStatus.ACCEPTED : state == OfferStatus.PENDING && live;
                    mvc.perform(get(detail(kind, o.getId())).header("Authorization", "Bearer " + token))
                            .andExpect(valid ? status().isOk() : status().isNotFound());
                    mvc.perform(get("/api/providers/" + kind).header("Authorization", "Bearer " + token))
                            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(valid ? 1 : 0));
                }
                offers.delete(o); offers.flush();
            }
        }
    }

    @Test
    void inaccessibleIdsAndMissingProviderAre404AndProviderPermissionIsRequired() throws Exception {
        BookingOffer o = offer(OfferStatus.ACCEPTED, Instant.now().plus(Duration.ofHours(1)));
        User other = user("PROVIDER"); profile(other);
        for (String kind : new String[]{"incoming-offers", "accepted-offers"}) {
            mvc.perform(get(detail(kind, o.getId())).header("Authorization", "Bearer " + jwt.generateToken(other)))
                    .andExpect(status().isNotFound());
            mvc.perform(get(detail(kind, UUID.randomUUID())).header("Authorization", "Bearer " + token))
                    .andExpect(status().isNotFound());
            mvc.perform(get(detail(kind, o.getId())).header("Authorization", "Bearer " + jwt.generateToken(user("PROVIDER"))))
                    .andExpect(status().isNotFound());
            mvc.perform(get(detail(kind, o.getId())).header("Authorization", "Bearer " + jwt.generateToken(customer)))
                    .andExpect(status().isForbidden());
            mvc.perform(get(detail(kind, o.getId()))).andExpect(status().is4xxClientError());
        }
    }

    @Test
    void closedOrAssignedBookingsAreExcludedFromListsAndDetails() throws Exception {
        for (OfferStatus state : new OfferStatus[]{OfferStatus.PENDING, OfferStatus.ACCEPTED}) {
            BookingOffer o = offer(state, Instant.now().plus(Duration.ofHours(1)));
            for (BookingStatus bookingStatus : BookingStatus.values()) {
                if (bookingStatus == BookingStatus.SEARCHING) continue;
                booking.setStatus(bookingStatus); bookings.saveAndFlush(booking);
                assertUnavailable(o);
            }
            booking.setStatus(BookingStatus.SEARCHING); booking.setProvider(provider); bookings.saveAndFlush(booking);
            assertUnavailable(o); // Defensive check even if status and assigned provider are inconsistent.
            booking.setProvider(null); bookings.saveAndFlush(booking); offers.delete(o); offers.flush();
        }
    }

    private void assertUnavailable(BookingOffer offer) throws Exception {
        for (String kind : new String[]{"incoming-offers", "accepted-offers"}) {
            mvc.perform(get(detail(kind, offer.getId())).header("Authorization", "Bearer " + token)).andExpect(status().isNotFound());
            mvc.perform(get("/api/providers/" + kind).header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        }
    }

    @Test
    void choosingThisProviderAnotherProviderOrCancellingInvalidatesDetails() throws Exception {
        BookingOffer own = offer(OfferStatus.ACCEPTED, Instant.now().minus(Duration.ofHours(1)));
        ProviderProfile other = profile(user("PROVIDER"));
        BookingOffer alternative = new BookingOffer(); alternative.setBooking(booking); alternative.setProvider(other);
        alternative.setStatus(OfferStatus.ACCEPTED); alternative.setExpiresAt(Instant.now().plus(Duration.ofHours(1)));
        alternative = offers.saveAndFlush(alternative);
        bookingService.selectOffer(booking.getId(), alternative.getId(), customer.getId());
        assertUnavailable(own);
    }

    @Test
    void selectingOwnOfferInvalidatesAcceptedDetails() throws Exception {
        BookingOffer own = offer(OfferStatus.ACCEPTED, Instant.now().minus(Duration.ofHours(1)));
        bookingService.selectOffer(booking.getId(), own.getId(), customer.getId()); assertUnavailable(own);
    }

    @Test
    void cancellingBookingInvalidatesDetails() throws Exception {
        BookingOffer own = offer(OfferStatus.ACCEPTED, Instant.now().plus(Duration.ofHours(1)));
        bookingService.cancelBooking(booking.getId(), new CancelBookingRequest("Hủy yêu cầu"), customer); assertUnavailable(own);
    }
}
