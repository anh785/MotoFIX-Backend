package com.nhom6.motofix.service;

import com.nhom6.motofix.dto.request.CancelBookingRequest;
import com.nhom6.motofix.dto.request.ConfirmPaymentRequest;
import com.nhom6.motofix.dto.request.CreateBookingRequest;
import com.nhom6.motofix.dto.request.SearchRoundRequest;
import com.nhom6.motofix.dto.respond.BookingOfferSummaryResponse;
import com.nhom6.motofix.dto.respond.BookingProviderLocationResponse;
import com.nhom6.motofix.dto.respond.BookingResponse;
import com.nhom6.motofix.dto.respond.BookingRouteResponse;
import com.nhom6.motofix.dto.respond.IncomingOfferResponse;
import com.nhom6.motofix.dto.respond.SearchRoundResponse;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.BookingMedia;
import com.nhom6.motofix.entity.BookingOffer;
import com.nhom6.motofix.entity.NearbyProviderView;
import com.nhom6.motofix.entity.ProviderLocation;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.RepairQuote;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.OfferStatus;
import com.nhom6.motofix.enums.QuoteStatus;
import com.nhom6.motofix.enums.SyncEventType;
import com.nhom6.motofix.exception.BadRequestException;
import com.nhom6.motofix.exception.ConflictException;
import com.nhom6.motofix.exception.ResourceNotFoundException;
import com.nhom6.motofix.exception.UnauthorizedException;
import com.nhom6.motofix.mapper.BookingMapper;
import com.nhom6.motofix.repository.BookingOfferRepository;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ProviderLocationRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.repository.RepairQuoteRepository;
import com.nhom6.motofix.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import jakarta.persistence.EntityManager;
import org.hibernate.Session;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class BookingService {
    private final BookingMapper bookingMapper;
    private final BookingRepository bookingRepository;
    private final UserRepository userRepository;
    private final ProviderProfileRepository providerProfileRepository;
    private final ProviderLocationRepository providerLocationRepository;
    private final BookingOfferRepository bookingOfferRepository;
    private final RepairQuoteRepository quoteRepository;
    private final WebSocketSyncService webSocketSyncService;
    private final BookingSearchPolicy searchPolicy;
    private final MapboxService mapboxService;
    private final BookingRouteService bookingRouteService;
    private final PlatformTransactionManager transactionManager;
    private final EntityManager entityManager;

    private static final int OFFER_WRITE_BATCH_SIZE = 50;

    @Value("${booking.offer-ttl}")
    private Duration offerTtl;

    @Value("${provider.location.max-age:300s}")
    private Duration locationMaxAge;

    @Value("${provider.location.max-accuracy-m:200.0}")
    private double locationMaxAccuracyM;

    private java.time.Clock clock = java.time.Clock.systemDefaultZone();
    private VoiceCallService voiceCallService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setVoiceCallService(VoiceCallService voiceCallService) {
        this.voiceCallService = voiceCallService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setClock(java.time.Clock clock) {
        if (clock != null) {
            this.clock = clock;
        }
    }

    public BookingResponse createBooking(CreateBookingRequest request, UUID userId) {
        // 1. Kiểm tra tính hợp lệ của địa chỉ và tọa độ (không giữ transaction/lock khi gọi Mapbox)
        if (request.address() == null || request.address().isBlank()) {
            throw new BadRequestException("Địa chỉ cứu hộ không được để trống");
        }
        if (request.vehicleBrand() == null || request.vehicleBrand().isBlank()) {
            throw new BadRequestException("Hãng xe không được để trống");
        }
        if (request.vehicleModel() == null || request.vehicleModel().isBlank()) {
            throw new BadRequestException("Dòng xe không được để trống");
        }
        if (request.latitude() == null || request.latitude() < -90.0 || request.latitude() > 90.0) {
            throw new BadRequestException("Vĩ độ không hợp lệ (phải từ -90.0 đến 90.0)");
        }
        if (request.longitude() == null || request.longitude() < -180.0 || request.longitude() > 180.0) {
            throw new BadRequestException("Kinh độ không hợp lệ (phải từ -180.0 đến 180.0)");
        }
        if (request.media() != null && request.media().size() > 10) {
            throw new BadRequestException("Tối đa 10 tệp media cho một đơn cứu hộ");
        }

        // 2. Kiểm tra sơ bộ đơn mở trước khi gọi Mapbox
        checkNoActiveBookingsForCreate(userId);

        // 3. Quét sơ bộ bằng PostGIS dựa trên GPS hiện tại (chỉ đọc, không giữ lock)
        java.time.Instant preScanInstant = java.time.Instant.now(clock);
        LocalDateTime preScanUtc = LocalDateTime.ofInstant(preScanInstant, ZoneOffset.UTC);
        double round1RadiusM = searchPolicy.radiusKm(1) * 1000.0;
        List<NearbyProviderView> candidates = providerProfileRepository.findNearbyEligibleProviders(
                request.latitude(),
                request.longitude(),
                round1RadiusM,
                UUID.randomUUID(),
                userId,
                preScanUtc,
                preScanInstant.minus(locationMaxAge),
                locationMaxAccuracyM
        );

        // 4. Gọi Mapbox Matrix API ngoài transaction/lock để xác minh khoảng cách đường bộ và ETA
        java.util.Map<UUID, VerifiedCandidate> verifiedCandidates = verifyCandidatesWithMapboxOnce(
                candidates, request.latitude(), request.longitude(), preScanInstant);

        // 5. Ghi dữ liệu trong transaction ngắn: khóa User, re-check điều kiện, lưu Booking và BookingOffer
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        return tx.execute(status -> {
            var user = userRepository.findByIdWithLock(userId)
                    .orElseThrow(() -> new ResourceNotFoundException("User not found"));

            checkNoActiveBookingsForCreate(userId);

            var booking = bookingMapper.toBooking(request);
            booking.setCustomer(user);
            booking.setStatus(BookingStatus.SEARCHING);
            booking.setAddress(request.address());
            booking.setVehicleBrand(request.vehicleBrand());
            booking.setVehicleModel(request.vehicleModel());
            booking.setVehicleLicensePlate(request.vehicleLicensePlate());

            if (request.media() != null) {
                request.media().forEach(item -> {
                    var media = new BookingMedia();
                    media.setUrl(item.url());
                    media.setType(item.type());
                    booking.addMedia(media);
                });
            }

            Instant now = Instant.now(clock);
            booking.setSearchRound(1);
            booking.setLastSearchAt(now);
            var saved = bookingRepository.save(booking);

            List<BookingOffer> savedOffers = dispatchVerifiedOffers(saved, candidates, verifiedCandidates, round1RadiusM);
            saved.setLastSearchCandidatesCount(savedOffers.size());
            saved = bookingRepository.save(saved);
            webSocketSyncService.notifyBookingStatusChanged(saved, SyncEventType.BOOKING_STATUS_CHANGED, user, "Đang tìm kiếm thợ cứu hộ gần bạn", null);

            Booking responseBooking = bookingRepository.findByIdWithDetails(saved.getId()).orElse(saved);
            return bookingMapper.toBookingResponse(responseBooking, savedOffers.size());
        });
    }

    private void checkNoActiveBookingsForCreate(UUID userId) {
        List<Booking> activeCustomerBookings = bookingRepository.findActiveBookingsByCustomerId(
                userId, UserService.ACTIVE_CUSTOMER_STATUSES);
        if (!activeCustomerBookings.isEmpty()) {
            Booking existing = activeCustomerBookings.get(0);
            throw new ConflictException(
                    "Người dùng đang có đơn cứu hộ chưa hoàn tất với vai trò khách hàng",
                    existing.getId(),
                    existing.getStatus().name()
            );
        }

        providerProfileRepository.findByUserId(userId).ifPresent(providerProfile -> {
            List<Booking> activeProviderBookings = bookingRepository.findActiveBookingsByProviderId(
                    providerProfile.getId(), UserService.ACTIVE_PROVIDER_STATUSES);
            if (!activeProviderBookings.isEmpty()) {
                Booking existing = activeProviderBookings.get(0);
                throw new ConflictException(
                        "Người dùng đang có đơn cứu hộ chưa hoàn tất với vai trò thợ sửa xe",
                        existing.getId(),
                        existing.getStatus().name()
                );
            }
        });
    }

    /**
     * Đọc thông tin đơn cứu hộ đang mở (active booking) của người dùng ở một trong hai vai (Khách hoặc Thợ).
     * Phục vụ khôi phục trạng thái màn hình sau F5 / tải lại trang.
     */
    @Transactional(readOnly = true)
    public BookingResponse getActiveBooking(UUID userId) {
        // 1. Kiểm tra đơn mở ở vai khách hàng
        List<Booking> customerBookings = bookingRepository.findActiveBookingsByCustomerId(
                userId, UserService.ACTIVE_CUSTOMER_STATUSES);
        if (!customerBookings.isEmpty()) {
            Booking active = customerBookings.get(0);
            int totalProviders = (int) bookingOfferRepository.countDistinctProvidersByBookingId(active.getId());
            return bookingMapper.toBookingResponse(active, totalProviders);
        }

        // 2. Kiểm tra đơn mở ở vai thợ
        var profileOpt = providerProfileRepository.findByUserId(userId);
        if (profileOpt.isPresent()) {
            List<Booking> providerBookings = bookingRepository.findActiveBookingsByProviderId(
                    profileOpt.get().getId(), UserService.ACTIVE_PROVIDER_STATUSES);
            if (!providerBookings.isEmpty()) {
                Booking active = providerBookings.get(0);
                int totalProviders = (int) bookingOfferRepository.countDistinctProvidersByBookingId(active.getId());
                return bookingMapper.toBookingResponse(active, totalProviders);
            }
        }

        return null;
    }

    /**
     * Xem chi tiết một đơn cứu hộ theo ID.
     * Quyền xem: Khách hàng tạo đơn, Thợ được phân công cho đơn, hoặc ADMIN.
     */
    @Transactional(readOnly = true)
    public BookingResponse getBookingById(UUID bookingId, User user) {
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + bookingId));

        boolean isCustomer = booking.getCustomer() != null && booking.getCustomer().getId().equals(user.getId());
        boolean isAssignedProvider = booking.getProvider() != null &&
                booking.getProvider().getUser() != null &&
                booking.getProvider().getUser().getId().equals(user.getId());
        boolean isAdmin = user.getRoles() != null &&
                user.getRoles().stream().anyMatch(r -> "ADMIN".equalsIgnoreCase(r.getName()));

        if (!isCustomer && !isAssignedProvider && !isAdmin) {
            throw new AccessDeniedException("You do not have permission to view this booking");
        }

        int totalProviders = (int) bookingOfferRepository.countDistinctProvidersByBookingId(bookingId);
        return bookingMapper.toBookingResponse(booking, totalProviders);
    }

    // Lấy danh sách offer Accepted
    @Transactional(readOnly = true)
    public List<BookingOfferSummaryResponse> getAcceptedOffers(UUID bookingId, UUID customerId) {
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));

        if (!booking.getCustomer().getId().equals(customerId)) {
            throw new UnauthorizedException("You do not have permission to view offers for this booking");
        }

        List<BookingOffer> offers = bookingOfferRepository.findByBookingIdAndStatusWithProvider(
                bookingId, OfferStatus.ACCEPTED);

        return offers.stream()
                .map(offer -> BookingOfferSummaryResponse.from(
                        offer,
                        offer.getProvider(),
                        offer.getProvider() != null ? offer.getProvider().getUser() : null
                ))
                .toList();
    }

    // Chọn thợ cho booking
    @Transactional
    public BookingResponse selectOffer(UUID bookingId, UUID offerId, UUID customerId) {
        // 1. Khóa bi quan booking để tránh 2 tab của cùng một khách bấm chọn đồng thời
        Booking booking = bookingRepository.findByIdWithLock(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + bookingId));

        if (!booking.getCustomer().getId().equals(customerId)) {
            throw new UnauthorizedException("You do not have permission to select an offer for this booking");
        }

        if (booking.getStatus() != BookingStatus.SEARCHING) {
            throw new BadRequestException("Booking is no longer in SEARCHING status or a provider has already been selected");
        }

        UUID providerId = bookingOfferRepository.findProviderIdForOffer(offerId)
                .orElseThrow(() -> new ResourceNotFoundException("Offer not found: " + offerId));
        // Read the offer only after the provider lock: another selection may have expired it.
        ProviderProfile provider = providerProfileRepository.findByIdWithLock(providerId)
                .orElseThrow(() -> new ResourceNotFoundException("Provider not found: " + providerId));
        BookingOffer offer = bookingOfferRepository.findByIdAndProvider_IdWithLock(offerId, providerId)
                .orElseThrow(() -> new ResourceNotFoundException("Offer not found: " + offerId));

        if (!offer.getBooking().getId().equals(bookingId)) {
            throw new BadRequestException("Offer does not belong to this booking");
        }

        if (offer.getStatus() != OfferStatus.ACCEPTED) {
            UUID provId = offer.getProvider() != null ? offer.getProvider().getId() : null;
            if (provId != null && bookingRepository.hasActiveBookings(provId, UserService.ACTIVE_PROVIDER_STATUSES)) {
                throw new ConflictException("Thợ vừa nhận đơn khác, vui lòng chọn thợ khác");
            }
            throw new BadRequestException("Only ACCEPTED offers can be selected");
        }

        // 3. Kiểm tra tính khả dụng của thợ tại thời điểm chọn
        if (!provider.isActive()) {
            offer.setStatus(OfferStatus.EXPIRED);
            bookingOfferRepository.save(offer);
            throw new ConflictException("Thợ đã tắt nhận việc hoặc đã đăng xuất, vui lòng chọn thợ khác");
        }

        if (provider.getApprovalStatus() != com.nhom6.motofix.enums.ApprovalStatus.APPROVED
                || provider.getUser() == null || !"active".equals(provider.getUser().getStatus())
                || (provider.getUser().getCurrentRole() != null
                && !"PROVIDER".equals(provider.getUser().getCurrentRole()))) {
            throw new ConflictException("Thợ không còn đủ điều kiện nhận yêu cầu, vui lòng chọn thợ khác");
        }

        boolean isBusy = bookingRepository.hasActiveBookings(providerId, UserService.ACTIVE_PROVIDER_STATUSES);
        if (isBusy) {
            offer.setStatus(OfferStatus.EXPIRED);
            bookingOfferRepository.save(offer);
            throw new ConflictException("Thợ vừa nhận đơn khác, vui lòng chọn thợ khác");
        }

        // 4. Gán thợ cho booking này và cập nhật trạng thái
        booking.setProvider(provider);
        booking.setStatus(BookingStatus.SELECTED_PROVIDER);
        Booking saved = bookingRepository.save(booking);

        // 5. Expire toàn bộ các offer còn lại của booking này (PENDING và ACCEPTED)
        bookingOfferRepository.expireRemainingOffers(
                bookingId,
                offerId,
                OfferStatus.EXPIRED,
                List.of(OfferStatus.PENDING, OfferStatus.ACCEPTED)
        );

        // 6. Lấy các offer đang chờ (PENDING/ACCEPTED) của thợ này trên các booking SEARCHING khác để thông báo WS sau commit
        List<BookingOffer> otherWaitingOffers = bookingOfferRepository.findWaitingOffersForProvider(
                        providerId,
                        List.of(OfferStatus.PENDING, OfferStatus.ACCEPTED),
                        BookingStatus.SEARCHING
                ).stream()
                .filter(o -> !o.getBooking().getId().equals(bookingId))
                .toList();

        // Expire toàn bộ các offer còn mở (PENDING và ACCEPTED) của thợ này trên các booking SEARCHING khác
        bookingOfferRepository.expireOffersForProvider(
                providerId,
                OfferStatus.EXPIRED,
                List.of(OfferStatus.PENDING, OfferStatus.ACCEPTED),
                BookingStatus.SEARCHING
        );

        log.info("Customer {} selected offer {} (provider {}) for booking {}", customerId, offerId, providerId, bookingId);

        webSocketSyncService.notifyProviderSelected(saved, providerId, offerId, booking.getCustomer());
        List<BookingOffer> remainingOffers = bookingOfferRepository.findByBookingId(bookingId);
        for (BookingOffer o : remainingOffers) {
            if (o.getProvider() != null && !o.getProvider().getId().equals(providerId)) {
                webSocketSyncService.notifyOfferExpired(o.getProvider().getId(), o.getId(), bookingId);
                webSocketSyncService.notifyOfferExpiredForBooking(bookingId, o.getId(), o.getProvider().getId());
            }
        }
        for (BookingOffer other : otherWaitingOffers) {
            webSocketSyncService.notifyOfferExpired(providerId, other.getId(), other.getBooking().getId());
            webSocketSyncService.notifyOfferExpiredForBooking(other.getBooking().getId(), other.getId(), providerId);
        }

        Booking responseBooking = bookingRepository.findByIdWithDetails(saved.getId()).orElse(saved);
        return bookingMapper.toBookingResponse(responseBooking);
    }

    /**
     * Customer-triggered search: 3 km -> 6 km -> 10 km.
     * POST /api/bookings/{id}/search-rounds
     */
    public SearchRoundResponse triggerSearchRound(UUID bookingId, SearchRoundRequest request, User user) {
        // 1. Kiểm tra sơ bộ ngoài transaction/lock trước khi gọi Mapbox
        Booking preCheck = bookingRepository.findByIdWithCustomerAndProvider(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + bookingId));

        validateSearchRoundPreconditions(preCheck, request, user);

        int expectedCurrentRound = preCheck.getSearchRound() != null ? preCheck.getSearchRound() : 1;
        int nextRound = expectedCurrentRound + 1;
        double radiusKm = searchPolicy.radiusKm(nextRound);
        double radiusM = radiusKm * 1000.0;

        // 2. PostGIS lọc sơ bộ bằng GPS hiện tại (không giữ lock)
        java.time.Instant preScanInstant = java.time.Instant.now(clock);
        LocalDateTime preScanUtc = LocalDateTime.ofInstant(preScanInstant, ZoneOffset.UTC);
        List<NearbyProviderView> candidates = providerProfileRepository.findNearbyEligibleProviders(
                preCheck.getLatitude(),
                preCheck.getLongitude(),
                radiusM,
                bookingId,
                user.getId(),
                preScanUtc,
                preScanInstant.minus(locationMaxAge),
                locationMaxAccuracyM
        );

        // 3. Gọi Mapbox Matrix API ngoài transaction/lock (có xác minh lại tối đa 1 lần nếu GPS thay đổi)
        java.util.Map<UUID, VerifiedCandidate> verifiedCandidates = verifyCandidatesWithMapboxOnce(
                candidates, preCheck.getLatitude(), preCheck.getLongitude(), preScanInstant);

        // 4. Ghi dữ liệu trong transaction ngắn: khóa Booking, re-check trạng thái/lượt/GPS, lưu offer
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        return tx.execute(status -> {
            Booking booking = bookingRepository.findByIdWithLock(bookingId)
                    .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + bookingId));

            validateSearchRoundPreconditions(booking, new SearchRoundRequest(expectedCurrentRound), user);

            Instant now = Instant.now(clock);
            booking.setSearchRound(nextRound);
            booking.setLastSearchAt(now);
            bookingRepository.save(booking);

            List<BookingOffer> newOffers = dispatchVerifiedOffers(booking, candidates, verifiedCandidates, radiusM);
            booking.setLastSearchCandidatesCount(newOffers.size());
            bookingRepository.save(booking);

            int totalProviders = (int) bookingOfferRepository.countDistinctProvidersByBookingId(bookingId);

            String message = newOffers.isEmpty()
                    ? "Không tìm thấy thợ khả dụng trong bán kính " + (int) radiusKm + " km"
                    : "Đang tìm thợ trong bán kính " + (int) radiusKm + " km";

            log.info("Triggered search round {} (radius {}m) for booking {}: dispatched {} offers, totalProviders={}",
                    nextRound, radiusM, bookingId, newOffers.size(), totalProviders);

            SearchRoundResponse response = new SearchRoundResponse(nextRound, radiusKm, newOffers.size(), totalProviders,
                    message, nextRound, radiusKm, booking.getLastSearchAt(), searchPolicy.nextSearchAvailableAt(booking),
                    searchPolicy.canSearchAgain(booking), newOffers.size());
            webSocketSyncService.notifySearchRoundUpdated(booking, response, user);

            return response;
        });
    }

    private void validateSearchRoundPreconditions(Booking booking, SearchRoundRequest request, User user) {
        if (!booking.getCustomer().getId().equals(user.getId())) {
            throw new AccessDeniedException("You do not have permission to trigger search rounds for this booking");
        }
        if (booking.getStatus() != BookingStatus.SEARCHING) {
            throw new ConflictException("Đơn không còn ở trạng thái tìm kiếm (SEARCHING)");
        }
        int currentRound = booking.getSearchRound() != null ? booking.getSearchRound() : 1;
        if (request != null && request.expectedRound() != null && !request.expectedRound().equals(currentRound)) {
            throw new BadRequestException("Lượt tìm kiếm yêu cầu (" + request.expectedRound() + ") không khớp với lượt hiện tại (" + currentRound + ")");
        }
        if (currentRound >= 3) {
            throw new BadRequestException("Đã đạt giới hạn quét tối đa 10 km, không thể mở rộng thêm");
        }
        Instant now = Instant.now(clock);
        Instant nextSearchAt = searchPolicy.nextSearchAvailableAt(booking);
        if (nextSearchAt == null || now.isBefore(nextSearchAt)) {
            throw new ConflictException("Chưa đủ thời gian chờ mở rộng bán kính");
        }
        if (searchPolicy.hasSelectableAccepted(booking)) {
            throw new ConflictException("Đang có thợ đồng ý nhận yêu cầu, bạn có thể chọn thợ này");
        }
    }

    @Transactional
    public BookingResponse confirmEnRoute(UUID bookingId, User user) {
        Booking booking = bookingRepository.findByIdWithLock(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));

        if (booking.getProvider() == null ||
                booking.getProvider().getUser() == null ||
                !booking.getProvider().getUser().getId().equals(user.getId())) {
            throw new AccessDeniedException("You are not the assigned provider for this booking");
        }

        if (booking.getStatus() != BookingStatus.SELECTED_PROVIDER && booking.getStatus() != BookingStatus.PROVIDER_SELECTED) {
            throw new ConflictException("Booking is in " + booking.getStatus() + " status, cannot move to PROVIDER_EN_ROUTE");
        }

        booking.setStatus(BookingStatus.PROVIDER_EN_ROUTE);
        Booking saved = bookingRepository.save(booking);
        log.info("Provider {} is en-route for booking {}", user.getId(), bookingId);

        webSocketSyncService.notifyBookingStatusChanged(
                saved,
                SyncEventType.BOOKING_STATUS_CHANGED,
                user,
                "Thợ đang di chuyển đến vị trí của bạn",
                null
        );

        Booking responseBooking = bookingRepository.findByIdWithDetails(saved.getId()).orElse(saved);
        return bookingMapper.toBookingResponse(responseBooking);
    }

    @Transactional
    public BookingResponse confirmArrived(UUID bookingId, User user) {
        Booking booking = bookingRepository.findByIdWithLock(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));

        if (booking.getProvider() == null ||
                booking.getProvider().getUser() == null ||
                !booking.getProvider().getUser().getId().equals(user.getId())) {
            throw new AccessDeniedException("You are not the assigned provider for this booking");
        }

        if (booking.getStatus() != BookingStatus.PROVIDER_EN_ROUTE) {
            throw new ConflictException("Booking is in " + booking.getStatus() + " status, cannot move to INSPECTING");
        }

        booking.setStatus(BookingStatus.INSPECTING);
        Booking saved = bookingRepository.save(booking);
        bookingRouteService.evict(bookingId);
        log.info("Provider {} arrived at location for booking {}", user.getId(), bookingId);

        webSocketSyncService.notifyBookingStatusChanged(
                saved,
                SyncEventType.BOOKING_STATUS_CHANGED,
                user,
                "Thợ đã đến nơi và đang kiểm tra xe",
                null
        );

        Booking responseBooking = bookingRepository.findByIdWithDetails(saved.getId()).orElse(saved);
        return bookingMapper.toBookingResponse(responseBooking);
    }

    /**
     * API 1: PROVIDER xác nhận đã hoàn thành sửa chữa.
     * PATCH /api/bookings/{id}/complete
     * Điều kiện nghiệp vụ bắt buộc:
     * - Booking phải tồn tại.
     * - Người gọi phải là thợ được phân công cho booking.
     * - Booking phải đang ở trạng thái IN_PROGRESS.
     * - Phải có đúng 1 quote ACCEPTED hiện hành.
     * - Không được còn bất kỳ quote nào ở trạng thái PENDING.
     * Kết quả:
     * - Chuyển trạng thái booking sang WAITING_PAYMENT.
     * - Không thay đổi quote hay quote items.
     */
    @Transactional
    public BookingResponse completeBooking(UUID bookingId, User user) {
        // Khóa bi quan (pessimistic lock) trên Booking để tránh tranh chấp cập nhật đồng thời
        Booking booking = bookingRepository.findByIdWithLock(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));

        if (booking.getProvider() == null ||
                booking.getProvider().getUser() == null ||
                !booking.getProvider().getUser().getId().equals(user.getId())) {
            throw new AccessDeniedException("You are not the assigned provider for this booking");
        }

        if (booking.getStatus() != BookingStatus.IN_PROGRESS) {
            throw new ConflictException("Booking must be IN_PROGRESS to complete repair, currently: " + booking.getStatus());
        }

        // Bắt buộc phải có đúng một quote ACCEPTED hiện hành
        List<RepairQuote> acceptedQuotes = quoteRepository.findByBookingIdAndStatus(bookingId, QuoteStatus.ACCEPTED);
        if (acceptedQuotes.size() != 1) {
            throw new ConflictException("Booking must have exactly one active ACCEPTED quote to complete repair");
        }

        // Không được còn quote PENDING nào đang chờ khách duyệt
        boolean hasPendingQuote = quoteRepository.existsByBookingIdAndStatus(bookingId, QuoteStatus.PENDING);
        if (hasPendingQuote) {
            throw new ConflictException("Cannot complete repair while there is a PENDING quote awaiting approval");
        }

        booking.setStatus(BookingStatus.WAITING_PAYMENT);
        Booking saved = bookingRepository.save(booking);
        log.info("Provider {} completed repair for booking {}, status moved to WAITING_PAYMENT", user.getId(), bookingId);

        webSocketSyncService.notifyBookingStatusChanged(
                saved,
                SyncEventType.BOOKING_COMPLETED_REPAIR,
                user,
                "Thợ đã hoàn thành sửa chữa, vui lòng kiểm tra và thanh toán",
                null
        );

        Booking responseBooking = bookingRepository.findByIdWithDetails(saved.getId()).orElse(saved);
        return bookingMapper.toBookingResponse(responseBooking);
    }

    /**
     * API 2: PROVIDER xác nhận đã nhận thanh toán từ khách.
     * PATCH /api/bookings/{id}/payment/confirm
     * Điều kiện nghiệp vụ:
     * - Booking phải tồn tại.
     * - Người gọi phải là thợ được phân công cho booking.
     * - Booking phải đang ở trạng thái WAITING_PAYMENT.
     * Kết quả:
     * - Ghi nhận hình thức thanh toán (CASH / BANK_TRANSFER).
     * - Chuyển trạng thái booking sang COMPLETED.
     */
    @Transactional
    public BookingResponse confirmPayment(UUID bookingId, ConfirmPaymentRequest request, User user) {
        // Khóa bi quan (pessimistic lock) trên Booking để đảm bảo không bị gọi xác nhận trùng lặp
        Booking booking = bookingRepository.findByIdWithLock(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));

        if (booking.getProvider() == null ||
                booking.getProvider().getUser() == null ||
                !booking.getProvider().getUser().getId().equals(user.getId())) {
            throw new AccessDeniedException("You are not the assigned provider for this booking");
        }

        if (booking.getStatus() != BookingStatus.WAITING_PAYMENT) {
            throw new ConflictException("Booking must be in WAITING_PAYMENT status to confirm payment, currently: " + booking.getStatus());
        }

        if (request == null || request.method() == null) {
            throw new ConflictException("Payment method is required");
        }

        Instant now = Instant.now(clock);
        booking.setPaymentMethod(request.method());
        booking.setStatus(BookingStatus.COMPLETED);
        booking.setCompletedAt(now);
        booking.setUpdatedAt(now);
        Booking saved = bookingRepository.save(booking);
        if (voiceCallService != null) {
            voiceCallService.endActiveCallsForBooking(bookingId, "BOOKING_COMPLETED");
        }
        log.info("Provider {} confirmed payment via {} for booking {}, status moved to COMPLETED",
                user.getId(), request.method(), bookingId);

        webSocketSyncService.notifyBookingStatusChanged(
                saved,
                SyncEventType.PAYMENT_CONFIRMED,
                user,
                "Thanh toán đã được xác nhận thành công",
                saved.getPaymentMethod()
        );

        Booking responseBooking = bookingRepository.findByIdWithDetails(saved.getId()).orElse(saved);
        return bookingMapper.toBookingResponse(responseBooking);
    }

    /**
     * Hủy đơn sửa chữa (Booking).
     * Quy tắc:
     * - Người gọi phải là Customer tạo booking hoặc Provider được phân công cho booking.
     * - Không thể hủy nếu đơn đã ở các trạng thái kết thúc: CANCELLED, WAITING_PAYMENT, COMPLETED.
     * - Khách hàng không thể hủy khi đơn đang IN_PROGRESS trừ khi đang có báo giá mới (PENDING quote) cần thương lượng.
     * - Thợ được phân công có thể hủy ở mọi trạng thái trước WAITING_PAYMENT.
     * - Khi hủy: Chuyển Booking sang CANCELLED, chuyển các Offer còn hiệu lực sang EXPIRED, chuyển các Quote PENDING sang CANCELLED.
     */
    @Transactional
    public BookingResponse cancelBooking(UUID bookingId, CancelBookingRequest request, User user) {
        // Khóa pessimistic lock trên Booking để tránh tranh chấp cập nhật đồng thời
        Booking booking = bookingRepository.findByIdWithLock(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));

        // Xác định vai trò của người gọi
        boolean isCustomer = booking.getCustomer() != null && booking.getCustomer().getId().equals(user.getId());
        boolean isProvider = booking.getProvider() != null &&
                booking.getProvider().getUser() != null &&
                booking.getProvider().getUser().getId().equals(user.getId());

        // Kiểm tra quyền sở hữu: Phải là customer hoặc provider của đơn
        if (!isCustomer && !isProvider) {
            throw new AccessDeniedException("You do not have permission to cancel this booking");
        }

        // Không thể hủy nếu đơn đã hủy từ trước
        if (booking.getStatus() == BookingStatus.CANCELLED) {
            throw new ConflictException("Booking is already cancelled");
        }

        // Không thể hủy nếu đơn đã tới hoặc vượt qua giai đoạn thanh toán
        if (booking.getStatus() == BookingStatus.WAITING_PAYMENT || booking.getStatus() == BookingStatus.COMPLETED) {
            throw new ConflictException("Cannot cancel booking in status: " + booking.getStatus());
        }

        // Kiểm tra điều kiện riêng của Customer: Khi IN_PROGRESS, chỉ được hủy nếu đang có báo giá PENDING
        if (isCustomer && booking.getStatus() == BookingStatus.IN_PROGRESS) {
            boolean hasPendingQuote = quoteRepository.existsByBookingIdAndStatus(bookingId, QuoteStatus.PENDING);
            if (!hasPendingQuote) {
                throw new ConflictException("Customer cannot cancel booking during IN_PROGRESS unless there is a pending quote under negotiation");
            }
        }

        // Chuyển trạng thái Booking sang CANCELLED
        booking.setStatus(BookingStatus.CANCELLED);
        Booking saved = bookingRepository.saveAndFlush(booking);
        bookingRouteService.evict(bookingId);
        if (voiceCallService != null) {
            voiceCallService.endActiveCallsForBooking(bookingId, "BOOKING_CANCELLED");
        }

        // Lấy danh sách offer đang mở (PENDING/ACCEPTED) trước khi expire để thông báo cho thợ
        List<BookingOffer> activeOffers = bookingOfferRepository.findActiveOffersByBookingId(
                bookingId,
                List.of(OfferStatus.PENDING, OfferStatus.ACCEPTED)
        );

        // Hết hạn tất cả các offer đang PENDING hoặc ACCEPTED của booking này
        bookingOfferRepository.expireAllOffersForBooking(
                bookingId,
                OfferStatus.EXPIRED,
                List.of(OfferStatus.PENDING, OfferStatus.ACCEPTED)
        );

        // Chuyển các quote đang PENDING của booking này sang CANCELLED
        List<RepairQuote> pendingQuotes = quoteRepository.findByBookingIdAndStatus(bookingId, QuoteStatus.PENDING);
        for (RepairQuote pq : pendingQuotes) {
            pq.setStatus(QuoteStatus.CANCELLED);
            quoteRepository.save(pq);
        }

        log.info("Booking {} cancelled by user {} (role: {}). Reason: {}",
                bookingId, user.getId(), isCustomer ? "CUSTOMER" : "PROVIDER",
                (request != null ? request.reason() : "N/A"));

        for (BookingOffer o : activeOffers) {
            if (o.getProvider() != null) {
                webSocketSyncService.notifyOfferExpired(o.getProvider().getId(), o.getId(), bookingId);
            }
        }
        webSocketSyncService.notifyBookingStatusChanged(
                saved,
                SyncEventType.BOOKING_CANCELLED,
                user,
                "Đơn cứu hộ đã bị hủy: " + (request != null ? request.reason() : "Không có lý do"),
                null
        );

        Booking responseBooking = bookingRepository.findByIdWithDetails(saved.getId()).orElse(saved);
        return bookingMapper.toBookingResponse(responseBooking);
    }

    /**
     * Khách hàng xem lịch sử các đơn đã kết thúc (COMPLETED và CANCELLED).
     */
    @Transactional(readOnly = true)
    public Page<BookingResponse> getCustomerBookings(UUID customerId, BookingStatus status, Pageable pageable) {
        if (customerId == null) {
            throw new UnauthorizedException("Vui lòng đăng nhập để thực hiện thao tác này");
        }

        Set<BookingStatus> allowedStatuses = Set.of(BookingStatus.COMPLETED, BookingStatus.CANCELLED);
        if (status != null) {
            if (!allowedStatuses.contains(status)) {
                throw new BadRequestException("Lịch sử đơn chỉ bao gồm các đơn đã kết thúc (COMPLETED hoặc CANCELLED)");
            }
            return bookingRepository.findByCustomerIdAndStatus(customerId, status, pageable)
                    .map(bookingMapper::toBookingResponse);
        }

        return bookingRepository.findByCustomerIdAndStatusIn(customerId, allowedStatuses, pageable)
                .map(bookingMapper::toBookingResponse);
    }

    /**
     * Khách hàng (hoặc thợ được phân công) lấy GPS mới nhất của thợ khi đơn đang ở PROVIDER_EN_ROUTE.
     */
    @Transactional(readOnly = true)
    public BookingProviderLocationResponse getProviderLocation(UUID bookingId, User user) {
        Booking booking = bookingRepository.findByIdWithCustomerAndProvider(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + bookingId));

        boolean isCustomer = booking.getCustomer() != null && booking.getCustomer().getId().equals(user.getId());
        boolean isAssignedProvider = booking.getProvider() != null
                && booking.getProvider().getUser() != null
                && booking.getProvider().getUser().getId().equals(user.getId());

        if (!isCustomer && !isAssignedProvider) {
            throw new AccessDeniedException("You do not have permission to view provider location for this booking");
        }

        if (booking.getStatus() != BookingStatus.PROVIDER_EN_ROUTE) {
            throw new ConflictException("Chỉ có thể theo dõi vị trí thợ khi đơn đang ở trạng thái PROVIDER_EN_ROUTE");
        }

        if (booking.getProvider() == null) {
            throw new ResourceNotFoundException("Booking does not have an assigned provider");
        }

        UUID providerId = booking.getProvider().getId();
        ProviderLocation loc = providerLocationRepository.findByProviderId(providerId)
                .orElseThrow(() -> new ResourceNotFoundException("Chưa có dữ liệu GPS của thợ cho đơn này"));

        java.time.Instant nowInstant = java.time.Instant.now(clock);
        boolean stale = loc.getRecordedAt() == null
                || loc.getRecordedAt().isBefore(nowInstant.minus(locationMaxAge))
                || loc.getAccuracyM() == null
                || loc.getAccuracyM() > locationMaxAccuracyM;

        return new BookingProviderLocationResponse(
                booking.getId(),
                providerId,
                loc.getLatitude(),
                loc.getLongitude(),
                loc.getAccuracyM(),
                loc.getHeading(),
                loc.getSpeedMps(),
                loc.getRecordedAt(),
                loc.getUpdatedAt(),
                stale,
                stale ? "Vị trí GPS của thợ hiện không còn cập nhật" : null
        );
    }

    /**
     * Lấy tuyến đường Mapbox Directions từ vị trí GPS mới nhất của thợ tới điểm cứu hộ cố định trong booking.
     * Thợ được chọn có thể gọi từ SELECTED_PROVIDER/PROVIDER_EN_ROUTE; khách chỉ xem được khi PROVIDER_EN_ROUTE.
     */
    public BookingRouteResponse getBookingRoute(UUID bookingId, User user) {
        Booking booking = bookingRepository.findByIdWithCustomerAndProvider(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + bookingId));

        boolean isCustomer = booking.getCustomer() != null && booking.getCustomer().getId().equals(user.getId());
        boolean isAssignedProvider = booking.getProvider() != null
                && booking.getProvider().getUser() != null
                && booking.getProvider().getUser().getId().equals(user.getId());

        if (!isCustomer && !isAssignedProvider) {
            throw new AccessDeniedException("You do not have permission to view route for this booking");
        }

        BookingStatus st = booking.getStatus();
        if (isAssignedProvider) {
            if (st != BookingStatus.SELECTED_PROVIDER
                    && st != BookingStatus.PROVIDER_SELECTED
                    && st != BookingStatus.PROVIDER_EN_ROUTE) {
                throw new ConflictException("Chỉ có thể lấy tuyến đường khi đã được chọn hoặc đang di chuyển đến khách");
            }
        } else {
            if (st != BookingStatus.PROVIDER_EN_ROUTE) {
                throw new ConflictException("Khách hàng chỉ có thể xem tuyến đường khi thợ đang di chuyển (PROVIDER_EN_ROUTE)");
            }
        }

        if (booking.getProvider() == null) {
            throw new ResourceNotFoundException("Booking does not have an assigned provider");
        }

        ProviderLocation loc = providerLocationRepository.findByProviderId(booking.getProvider().getId())
                .orElseThrow(() -> new BadRequestException("Thợ chưa cập nhật vị trí GPS để tính tuyến đường"));

        java.time.Instant nowInstant = java.time.Instant.now(clock);
        if (loc.getRecordedAt() == null
                || loc.getRecordedAt().isBefore(nowInstant.minus(locationMaxAge))
                || loc.getAccuracyM() == null
                || loc.getAccuracyM() > locationMaxAccuracyM) {
            throw new BadRequestException("Vị trí GPS của thợ đã hết hạn hoặc không đủ chính xác để tính tuyến đường");
        }

        return bookingRouteService.getRoute(booking, loc, user.getId());
    }

    private record VerifiedCandidate(MapboxService.RouteMetrics metrics, java.time.Instant verifiedRecordedAt) {}

    /**
     * Gọi Mapbox Matrix ngoài transaction; nếu có thợ đổi GPS trong lúc Mapbox đang phản hồi,
     * xác minh lại tối đa 1 lần cho riêng nhóm thợ đó (không chấp nhận khoảng cách cũ chưa xác minh).
     */
    private java.util.Map<UUID, VerifiedCandidate> verifyCandidatesWithMapboxOnce(
            List<NearbyProviderView> candidates,
            double destLat,
            double destLng,
            java.time.Instant scanInstant
    ) {
        if (candidates == null || candidates.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.Map<UUID, MapboxService.RouteMetrics> firstMetrics = mapboxService.calculateMatrix(
                candidates.stream()
                        .map(c -> new MapboxService.CoordinateOrigin(c.getId(), c.getLatitude(), c.getLongitude()))
                        .toList(),
                destLat,
                destLng
        );

        java.util.Map<UUID, VerifiedCandidate> verified = new java.util.HashMap<>();
        List<UUID> candidateIds = new java.util.ArrayList<>();
        java.util.Map<UUID, NearbyProviderView> candidateMap = new java.util.HashMap<>();
        for (NearbyProviderView c : candidates) {
            candidateIds.add(c.getId());
            candidateMap.put(c.getId(), c);
            MapboxService.RouteMetrics m = firstMetrics.get(c.getId());
            if (m != null) {
                verified.put(c.getId(), new VerifiedCandidate(m, c.getRecordedAt()));
            }
        }

        // Kiểm tra xem có thợ nào vừa cập nhật GPS mới trong lúc Mapbox đang chạy không
        List<ProviderLocation> latestFresh = providerLocationRepository.findFreshLocations(
                candidateIds, scanInstant.minus(locationMaxAge), locationMaxAccuracyM);
        List<MapboxService.CoordinateOrigin> changedOrigins = new java.util.ArrayList<>();
        java.util.Map<UUID, java.time.Instant> changedRecordedAt = new java.util.HashMap<>();
        for (ProviderLocation latest : latestFresh) {
            NearbyProviderView old = candidateMap.get(latest.getProviderId());
            if (old != null && old.getRecordedAt() != null && !latest.getRecordedAt().equals(old.getRecordedAt())) {
                verified.remove(latest.getProviderId()); // Không dùng khoảng cách cũ chưa xác minh
                changedOrigins.add(new MapboxService.CoordinateOrigin(
                        latest.getProviderId(), latest.getLatitude(), latest.getLongitude()));
                changedRecordedAt.put(latest.getProviderId(), latest.getRecordedAt());
            }
        }

        if (!changedOrigins.isEmpty()) {
            java.util.Map<UUID, MapboxService.RouteMetrics> reverified = mapboxService.calculateMatrix(
                    changedOrigins, destLat, destLng);
            for (var entry : reverified.entrySet()) {
                verified.put(entry.getKey(), new VerifiedCandidate(entry.getValue(), changedRecordedAt.get(entry.getKey())));
            }
        }
        return verified;
    }

    /**
     * Khóa bi quan hàng loạt theo thứ tự ID tăng dần (tránh deadlock), kiểm tra lại điều kiện thợ + GPS còn mới +
     * khớp thời điểm GPS đã xác minh Mapbox + khoảng cách đường bộ nằm trong cả bán kính lượt tìm kiếm và bán kính riêng,
     * kiểm tra giới hạn 10 PENDING, sau đó lưu BookingOffer theo lô.
     */
    private List<BookingOffer> dispatchVerifiedOffers(
            Booking booking,
            List<NearbyProviderView> candidates,
            java.util.Map<UUID, VerifiedCandidate> verifiedCandidates,
            double roundRadiusM
    ) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }

        List<UUID> sortedProviderIds = candidates.stream()
                .map(NearbyProviderView::getId)
                .distinct()
                .sorted()
                .toList();

        // Khóa bi quan hàng loạt provider_profile theo thứ tự UUID tăng dần (native FOR UPDATE tránh N+1 load User)
        providerProfileRepository.lockProviderProfilesByIds(sortedProviderIds);

        Instant nowInstant = Instant.now(clock);
        Instant expiresAt = nowInstant.plus(offerTtl);
        Set<UUID> eligibleIds = new java.util.HashSet<>(providerProfileRepository.findStillEligibleProviderIds(
                sortedProviderIds, booking.getCustomer().getId()));
        java.util.Map<UUID, ProviderLocation> freshLocations = providerLocationRepository.findFreshLocations(
                        sortedProviderIds, nowInstant.minus(locationMaxAge), locationMaxAccuracyM).stream()
                .collect(java.util.stream.Collectors.toMap(ProviderLocation::getProviderId, pl -> pl));
        java.util.Map<UUID, List<BookingOffer>> history = bookingOfferRepository
                .findHistoryWithLock(booking.getId(), sortedProviderIds).stream()
                .collect(java.util.stream.Collectors.groupingBy(o -> o.getProvider().getId()));

        java.util.Map<UUID, Long> pendingCountMap = new java.util.HashMap<>();
        for (Object[] row : bookingOfferRepository.countActivePendingOffersByProviderIds(sortedProviderIds, nowInstant)) {
            pendingCountMap.put((UUID) row[0], (Long) row[1]);
        }

        List<BookingOffer> offersToSave = new java.util.ArrayList<>();
        List<BookingOffer> refreshedOffers = new java.util.ArrayList<>();
        List<BookingOffer> expiredOffers = new java.util.ArrayList<>();
        Set<UUID> dispatched = new java.util.HashSet<>();
        for (NearbyProviderView candidate : candidates) {
            UUID providerId = candidate.getId();
            ProviderLocation currentLoc = freshLocations.get(providerId);
            VerifiedCandidate verified = verifiedCandidates.get(providerId);
            if (!eligibleIds.contains(providerId) || currentLoc == null || verified == null || !dispatched.add(providerId)) {
                continue;
            }
            // Nếu GPS thay đổi lần nữa sau lượt xác minh lại -> bỏ qua, không chấp nhận khoảng cách chưa xác minh
            if (verified.verifiedRecordedAt() != null && !verified.verifiedRecordedAt().equals(currentLoc.getRecordedAt())) {
                continue;
            }
            MapboxService.RouteMetrics metrics = verified.metrics();
            double maxAllowedM = candidate.getServiceRadiusKm() != null
                    ? Math.min(roundRadiusM, candidate.getServiceRadiusKm() * 1000.0)
                    : roundRadiusM;
            if (metrics.distanceM() > maxAllowedM) {
                continue;
            }

            List<BookingOffer> previous = history.getOrDefault(providerId, List.of());
            if (previous.stream().anyMatch(o -> o.getStatus() == OfferStatus.DECLINED
                    || o.getStatus() == OfferStatus.ACCEPTED)) {
                continue;
            }
            BookingOffer livePending = null;
            for (BookingOffer old : previous) {
                if (old.getStatus() != OfferStatus.PENDING) continue;
                if (old.getExpiresAt().isAfter(nowInstant)) {
                    livePending = old;
                } else {
                    old.setStatus(OfferStatus.EXPIRED);
                    expiredOffers.add(old);
                }
            }
            if (livePending != null) {
                livePending.setExpiresAt(expiresAt);
                livePending.setDistanceM(metrics.distanceM());
                livePending.setRouteDurationSeconds(metrics.durationSeconds());
                refreshedOffers.add(livePending);
                continue; // Reset does not consume another slot, including at 10 PENDING.
            }
            long currentPending = pendingCountMap.getOrDefault(providerId, 0L);
            if (currentPending >= 10) {
                continue;
            }
            BookingOffer offer = new BookingOffer();
            offer.setBooking(booking);
            offer.setProvider(entityManager.getReference(ProviderProfile.class, providerId));
            offer.setStatus(OfferStatus.PENDING);
            offer.setDistanceM(metrics.distanceM());
            offer.setRouteDurationSeconds(metrics.durationSeconds());
            offer.setCreatedAt(nowInstant);
            offer.setExpiresAt(expiresAt);
            offersToSave.add(offer);
        }

        Session session = entityManager.unwrap(Session.class);
        Integer previousBatchSize = session.getJdbcBatchSize();
        List<BookingOffer> savedOffers;
        session.setJdbcBatchSize(OFFER_WRITE_BATCH_SIZE);
        try {
            savedOffers = offersToSave.isEmpty() ? List.of() : bookingOfferRepository.saveAll(offersToSave);
            entityManager.flush();
        } finally {
            session.setJdbcBatchSize(previousBatchSize);
        }
        for (BookingOffer o : expiredOffers) {
            webSocketSyncService.notifyOfferExpired(o.getProvider().getId(), o.getId(), booking.getId());
            webSocketSyncService.notifyPendingOfferExpiredForBooking(booking.getId(), o.getId(), o.getProvider().getId());
        }
        for (BookingOffer o : savedOffers) {
            webSocketSyncService.notifyOfferNew(o.getProvider().getId(), IncomingOfferResponse.from(o));
        }
        for (BookingOffer o : refreshedOffers) {
            webSocketSyncService.notifyOfferRefreshed(o.getProvider().getId(), IncomingOfferResponse.from(o));
        }
        List<BookingOffer> result = new java.util.ArrayList<>(savedOffers);
        result.addAll(refreshedOffers);
        return result;
    }
}
