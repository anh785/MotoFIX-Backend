package com.nhom6.motofix.service;

import com.nhom6.motofix.dto.request.CancelBookingRequest;
import com.nhom6.motofix.dto.request.ConfirmPaymentRequest;
import com.nhom6.motofix.dto.request.CreateBookingRequest;
import com.nhom6.motofix.dto.request.SearchRoundRequest;
import com.nhom6.motofix.dto.respond.BookingOfferSummaryResponse;
import com.nhom6.motofix.dto.respond.BookingResponse;
import com.nhom6.motofix.dto.respond.IncomingOfferResponse;
import com.nhom6.motofix.dto.respond.SearchRoundResponse;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.BookingMedia;
import com.nhom6.motofix.entity.BookingOffer;
import com.nhom6.motofix.entity.NearbyProviderView;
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
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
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
    private final BookingOfferRepository bookingOfferRepository;
    private final RepairQuoteRepository quoteRepository;
    private final WebSocketSyncService webSocketSyncService;
    private final BookingSearchPolicy searchPolicy;
    private final EntityManager entityManager;

    private static final int OFFER_WRITE_BATCH_SIZE = 50;

    @Value("${booking.offer-ttl}")
    private Duration offerTtl;

    private java.time.Clock clock = java.time.Clock.systemDefaultZone();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setClock(java.time.Clock clock) {
        if (clock != null) {
            this.clock = clock;
        }
    }

    @Transactional
    public BookingResponse createBooking(CreateBookingRequest request, UUID userId) {
        // 1. Khóa bi quan hàng User để tuần tự hóa các yêu cầu tạo booking đồng thời từ cùng tài khoản
        var user = userRepository.findByIdWithLock(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        // 2. Kiểm tra tính hợp lệ của địa chỉ và tọa độ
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

        // 3. Giới hạn tối đa một đơn mở qua cả hai vai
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

        // 4. Lưu bản chụp thông tin xe và địa chỉ cứu hộ cùng đơn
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

        LocalDateTime now = LocalDateTime.now(clock);
        booking.setSearchRound(1);
        booking.setLastSearchAt(now);
        var saved = bookingRepository.save(booking);

        // 5. Send to every eligible provider in the radius, within this transaction.
        List<BookingOffer> savedOffers = dispatchOffersToEligibleProviders(saved);
        webSocketSyncService.notifyBookingStatusChanged(saved, SyncEventType.BOOKING_STATUS_CHANGED, user, "Đang tìm kiếm thợ cứu hộ gần bạn", null);

        Booking responseBooking = bookingRepository.findByIdWithDetails(saved.getId()).orElse(saved);
        return bookingMapper.toBookingResponse(responseBooking, savedOffers.size());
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
    @Transactional
    public SearchRoundResponse triggerSearchRound(UUID bookingId, SearchRoundRequest request, User user) {
        // 1. Khóa bi quan booking để tuần tự hóa các yêu cầu tìm lại đồng thời (ví dụ 2 tab bấm cùng lúc)
        Booking booking = bookingRepository.findByIdWithLock(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + bookingId));

        if (!booking.getCustomer().getId().equals(user.getId())) {
            throw new AccessDeniedException("You do not have permission to trigger search rounds for this booking");
        }

        if (booking.getStatus() != BookingStatus.SEARCHING) {
            throw new ConflictException("Đơn không còn ở trạng thái tìm kiếm (SEARCHING)");
        }

        int currentRound = booking.getSearchRound() != null ? booking.getSearchRound() : 1;

        // Chống gửi lặp cho cùng lượt
        if (request != null && request.expectedRound() != null && !request.expectedRound().equals(currentRound)) {
            throw new BadRequestException("Lượt tìm kiếm yêu cầu (" + request.expectedRound() + ") không khớp với lượt hiện tại (" + currentRound + ")");
        }

        if (currentRound >= 3) {
            throw new BadRequestException("Đã đạt giới hạn quét tối đa 10 km, không thể mở rộng thêm");
        }

        // The wait starts with the round, even if no offers were dispatched.
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime nextSearchAt = searchPolicy.nextSearchAvailableAt(booking);
        if (nextSearchAt == null || now.isBefore(nextSearchAt)) {
            throw new ConflictException("Chưa đủ thời gian chờ mở rộng bán kính");
        }

        // 3. Kiểm tra nếu còn offer ACCEPTED có thợ vẫn còn khả dụng
        if (searchPolicy.hasSelectableAccepted(booking)) {
            throw new ConflictException("Đang có thợ đồng ý nhận yêu cầu, bạn có thể chọn thợ này");
        }

        // 4. Never search beyond round 3 / 10 km.
        int nextRound = currentRound + 1;
        double radiusKm = searchPolicy.radiusKm(nextRound);
        double radiusM = radiusKm * 1000.0;

        // Ghi nhận lượt mới vào database kể cả khi tìm thấy 0 thợ
        booking.setSearchRound(nextRound);
        booking.setLastSearchAt(now);
        bookingRepository.save(booking);

        // 5. Search the entire new radius, including providers invited before.
        List<BookingOffer> newOffers = dispatchOffersToEligibleProviders(booking);

        int totalProviders = (int) bookingOfferRepository.countDistinctProvidersByBookingId(bookingId);

        String message = newOffers.isEmpty()
                ? "Không tìm thấy thợ khả dụng trong bán kính " + (int) radiusKm + " km"
                : "Đang tìm thợ trong bán kính " + (int) radiusKm + " km";

        log.info("Triggered search round {} (radius {}m) for booking {}: dispatched {} offers, totalProviders={}",
                nextRound, radiusM, bookingId, newOffers.size(), totalProviders);

        SearchRoundResponse response = new SearchRoundResponse(nextRound, radiusKm, newOffers.size(), totalProviders,
                message, nextRound, radiusKm, booking.getLastSearchAt(), searchPolicy.nextSearchAvailableAt(booking),
                searchPolicy.canSearchAgain(booking));
        webSocketSyncService.notifySearchRoundUpdated(booking, response, user);

        return response;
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

        LocalDateTime now = LocalDateTime.now(clock);
        booking.setPaymentMethod(request.method());
        booking.setStatus(BookingStatus.COMPLETED);
        booking.setCompletedAt(now);
        booking.setUpdatedAt(now);
        Booking saved = bookingRepository.save(booking);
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
     * Khóa bi quan hàng loạt theo thứ tự ID tăng dần (tránh deadlock) và kiểm tra lại số offer PENDING còn hiệu lực (< 10)
     * bằng 1 truy vấn GROUP BY duy nhất trước khi lưu BookingOffer theo lô.
     */
    private List<BookingOffer> dispatchOffersToEligibleProviders(
            Booking booking
    ) {
        // Exactly one spatial query per round. Lock rows in database UUID order,
        // matching the order used by other distribution transactions.
        List<NearbyProviderView> candidates = providerProfileRepository.findNearbyEligibleProviders(
                booking.getLatitude(), booking.getLongitude(), searchPolicy.radiusKm(booking) * 1000.0,
                booking.getId(), booking.getCustomer().getId(), LocalDateTime.now(clock));
        if (candidates.isEmpty()) {
            return List.of();
        }

        List<UUID> sortedProviderIds = candidates.stream()
                .map(NearbyProviderView::getId)
                .distinct()
                .toList();

        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime expiresAt = now.plus(offerTtl);
        // Eligibility may have changed while waiting for the provider locks.
        Set<UUID> eligibleIds = new java.util.HashSet<>(providerProfileRepository.findStillEligibleProviderIds(
                sortedProviderIds, booking.getCustomer().getId()));
        java.util.Map<UUID, List<BookingOffer>> history = bookingOfferRepository
                .findHistoryWithLock(booking.getId(), sortedProviderIds).stream()
                .collect(java.util.stream.Collectors.groupingBy(o -> o.getProvider().getId()));

        java.util.Map<UUID, Long> pendingCountMap = new java.util.HashMap<>();
        for (Object[] row : bookingOfferRepository.countActivePendingOffersByProviderIds(sortedProviderIds, now)) {
            pendingCountMap.put((UUID) row[0], (Long) row[1]);
        }

        List<BookingOffer> offersToSave = new java.util.ArrayList<>();
        List<BookingOffer> refreshedOffers = new java.util.ArrayList<>();
        List<BookingOffer> expiredOffers = new java.util.ArrayList<>();
        Set<UUID> dispatched = new java.util.HashSet<>();
        for (NearbyProviderView candidate : candidates) {
            if (!eligibleIds.contains(candidate.getId()) || !dispatched.add(candidate.getId())) {
                continue;
            }
            List<BookingOffer> previous = history.getOrDefault(candidate.getId(), List.of());
            if (previous.stream().anyMatch(o -> o.getStatus() == OfferStatus.DECLINED
                    || o.getStatus() == OfferStatus.ACCEPTED)) {
                continue;
            }
            BookingOffer livePending = null;
            for (BookingOffer old : previous) {
                if (old.getStatus() != OfferStatus.PENDING) continue;
                if (old.getExpiresAt().isAfter(now)) {
                    livePending = old;
                } else {
                    old.setStatus(OfferStatus.EXPIRED);
                    expiredOffers.add(old);
                }
            }
            if (livePending != null) {
                livePending.setExpiresAt(expiresAt);
                refreshedOffers.add(livePending);
                continue; // Reset does not consume another slot, including at 10 PENDING.
            }
            long currentPending = pendingCountMap.getOrDefault(candidate.getId(), 0L);
            if (currentPending >= 10) {
                continue;
            }
            BookingOffer offer = new BookingOffer();
            offer.setBooking(booking);
            offer.setProvider(entityManager.getReference(ProviderProfile.class, candidate.getId()));
            offer.setStatus(OfferStatus.PENDING);
            offer.setDistanceM(candidate.getDistanceM());
            offer.setExpiresAt(expiresAt);
            offersToSave.add(offer);
        }

        // Batch inserts and dirty-checked TTL/status updates only for this session's
        // distribution work. Batch size is not a limit on the number of recipients.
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
            // Expiring PENDING does not change accepted availability. The round's
            // final SEARCH_ROUND_UPDATED below supplies the actual dispatch totals.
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
