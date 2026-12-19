package com.nhom6.motofix.service;

import com.nhom6.motofix.dto.request.ProviderActiveRequest;
import com.nhom6.motofix.config.AppConfig;
import com.nhom6.motofix.dto.request.ProviderProfileRequest;
import com.nhom6.motofix.dto.request.UpdateProviderLocationRequest;
import com.nhom6.motofix.dto.respond.BookingProviderLocationResponse;
import com.nhom6.motofix.dto.respond.BookingResponse;
import com.nhom6.motofix.dto.respond.IncomingOfferResponse;
import com.nhom6.motofix.dto.respond.ProviderLocationResponse;
import com.nhom6.motofix.dto.respond.ProviderProfileResponse;
import com.nhom6.motofix.dto.respond.PublicProviderProfileResponse;
import com.nhom6.motofix.dto.respond.ProviderRevenueResponse;
import com.nhom6.motofix.dto.respond.SignedDocumentUrlResponse;
import com.nhom6.motofix.dto.respond.UploadProviderDocumentResponse;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.BookingOffer;
import com.nhom6.motofix.entity.ProviderLocation;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.RepairQuote;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.ApprovalStatus;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.OfferStatus;
import com.nhom6.motofix.enums.QuoteStatus;
import com.nhom6.motofix.exception.BadRequestException;
import com.nhom6.motofix.exception.ResourceNotFoundException;
import com.nhom6.motofix.exception.UnauthorizedException;
import com.nhom6.motofix.mapper.BookingMapper;
import com.nhom6.motofix.mapper.ProviderProfileMapper;
import com.nhom6.motofix.repository.BookingOfferRepository;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ProviderLocationRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.repository.RoleRepository;
import com.nhom6.motofix.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ProviderService {
    public static final List<BookingStatus> ACTIVE_BOOKING_STATUSES = List.of(
            BookingStatus.SELECTED_PROVIDER,
            BookingStatus.PROVIDER_SELECTED,
            BookingStatus.PROVIDER_EN_ROUTE,
            BookingStatus.INSPECTING,
            BookingStatus.AWAITING_QUOTE_APPROVAL,
            BookingStatus.IN_PROGRESS,
            BookingStatus.WAITING_PAYMENT
    );

    private final ProviderProfileRepository providerProfileRepository;
    private final ProviderLocationRepository providerLocationRepository;
    private final ProviderProfileMapper providerProfileMapper;
    private final BookingOfferRepository bookingOfferRepository;
    private final BookingRepository bookingRepository;
    private final RoleRepository roleRepository;
    private final UserRepository userRepository;
    private final BookingMapper bookingMapper;
    private final WebSocketSyncService webSocketSyncService;
    private final SupabaseStorageService supabaseStorageService;

    @Value("${provider.location.max-age:300s}")
    private Duration locationMaxAge;

    @Value("${provider.location.max-accuracy-m:200.0}")
    private double locationMaxAccuracyM;

    @Value("${spring.supabase.signed-url-ttl-seconds:120}")
    private int signedUrlTtlSeconds;

    private Clock clock = Clock.systemDefaultZone();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setClock(Clock clock) {
        if (clock != null) {
            this.clock = clock;
        }
    }

    @Transactional
    public ProviderProfileResponse uploadProfile(
            User user,
            ProviderProfileRequest request
    ) {
        if (user == null || user.getId() == null) {
            throw new UnauthorizedException("Vui lòng đăng nhập để thực hiện thao tác này");
        }
        UUID userId = user.getId();

        // Kiểm tra profile tồn tại chưa
        if (providerProfileRepository.existsByUserId(userId)) {
            throw new BadRequestException("Profile already existed");
        }

        String sanitizedIdDoc = sanitizeAndAuthorizeDocRef(userId, request.idDocumentUrl(), true);
        String sanitizedLicense = sanitizeAndAuthorizeDocRef(userId, request.businessLicenseUrl(), false);

        // Tạo entity từ request và lưu vào repository
        var providerProfile = providerProfileMapper.toEntity(request);
        providerProfile.setIdDocumentUrl(sanitizedIdDoc);
        providerProfile.setBusinessLicenseUrl(sanitizedLicense);
        providerProfile.setUser(user);
        providerProfile.setAddress(request.address());
        providerProfile.setApprovalStatus(ApprovalStatus.PENDING);
        providerProfile.setActive(false);
        providerProfile.setRejectionReason(null);
        providerProfileRepository.save(providerProfile);

        return providerProfileMapper.toResponse(providerProfile);
    }

    public UploadProviderDocumentResponse uploadProviderDocument(User user, MultipartFile file)
            throws IOException {
        if (user == null || user.getId() == null) {
            throw new UnauthorizedException("Vui lòng đăng nhập để thực hiện thao tác này");
        }
        return supabaseStorageService.uploadProviderDocument(user.getId(), file);
    }

    @Transactional(readOnly = true)
    public SignedDocumentUrlResponse getMyDocumentSignedUrl(User user, String docType) {
        if (user == null || user.getId() == null) {
            throw new UnauthorizedException("Vui lòng đăng nhập để thực hiện thao tác này");
        }
        ProviderProfile provider = providerProfileRepository.findByUserId(user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Hồ sơ thợ không tồn tại"));
        return buildSignedUrlForProfile(provider, docType);
    }

    @Transactional(readOnly = true)
    public SignedDocumentUrlResponse getAdminDocumentSignedUrl(UUID providerId, String docType) {
        ProviderProfile provider = providerProfileRepository.findById(providerId)
                .orElseThrow(() -> new ResourceNotFoundException("Provider not found"));
        return buildSignedUrlForProfile(provider, docType);
    }

    private SignedDocumentUrlResponse buildSignedUrlForProfile(ProviderProfile provider, String docType) {
        String storedPath;
        if ("id-document".equalsIgnoreCase(docType)) {
            storedPath = provider.getIdDocumentUrl();
        } else if ("business-license".equalsIgnoreCase(docType)) {
            storedPath = provider.getBusinessLicenseUrl();
        } else {
            throw new BadRequestException("Loại giấy tờ không hợp lệ");
        }

        if (storedPath == null || storedPath.isBlank()) {
            throw new ResourceNotFoundException("Hồ sơ chưa cung cấp giấy tờ này");
        }
        if (!supabaseStorageService.isPrivateProviderDocumentPath(storedPath)) {
            throw new BadRequestException("Giấy tờ này không sử dụng đường dẫn kho riêng tư");
        }

        String signedUrl = supabaseStorageService.createProviderDocumentSignedUrl(storedPath, signedUrlTtlSeconds);
        return new SignedDocumentUrlResponse(signedUrl, signedUrlTtlSeconds);
    }

    private String sanitizeAndAuthorizeDocRef(UUID userId, String rawValue, boolean required) {
        if (rawValue == null || rawValue.isBlank()) {
            if (required) {
                throw new BadRequestException("idDocumentUrl không được để trống");
            }
            return null;
        }
        String trimmed = rawValue.trim();
        if (trimmed.contains("/object/sign/") || trimmed.contains("token=")) {
            throw new BadRequestException("Không được lưu Signed URL có thời hạn vào hồ sơ.");
        }
        if (supabaseStorageService.isPrivateProviderDocumentPath(trimmed)) {
            if (trimmed.contains("..") || trimmed.contains("\\")) {
                throw new BadRequestException("Đường dẫn giấy tờ không hợp lệ");
            }
            String expectedOwnerPrefix = "provider-documents/" + userId + "/";
            if (!trimmed.startsWith(expectedOwnerPrefix)) {
                throw new org.springframework.security.access.AccessDeniedException(
                        "Bạn không có quyền sử dụng đường dẫn giấy tờ của tài khoản khác");
            }
        }
        return trimmed;
    }

    @Transactional(readOnly = true)
    public ProviderProfileResponse getMyProfile(User user) {
        if (user == null || user.getId() == null) {
            throw new UnauthorizedException("Vui lòng đăng nhập để thực hiện thao tác này");
        }
        ProviderProfile provider = providerProfileRepository.findByUserId(user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Hồ sơ thợ không tồn tại"));

        return providerProfileMapper.toResponse(provider);
    }

    @Transactional(readOnly = true)
    public PublicProviderProfileResponse getPublicProfile(UUID providerId) {
        ProviderProfile provider = providerProfileRepository.findById(providerId)
                .orElseThrow(() -> new ResourceNotFoundException("Hồ sơ thợ không tồn tại"));

        if (provider.getApprovalStatus() != ApprovalStatus.APPROVED) {
            throw new ResourceNotFoundException("Hồ sơ thợ không tồn tại hoặc chưa được phê duyệt");
        }

        return providerProfileMapper.toPublicResponse(provider);
    }

    @Transactional
    public ProviderProfileResponse updateMyProfile(User user, ProviderProfileRequest request) {
        if (user == null || user.getId() == null) {
            throw new UnauthorizedException("Vui lòng đăng nhập để thực hiện thao tác này");
        }

        // Khóa bi quan (pessimistic lock) trên hồ sơ provider để tránh race condition
        ProviderProfile provider = providerProfileRepository.findByUserIdWithLock(user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Hồ sơ thợ không tồn tại"));

        // 1. Kiểm tra trạng thái online: nếu đang online thì từ chối cập nhật
        if (provider.isActive()) {
            throw new BadRequestException("Không thể cập nhật hồ sơ khi đang bật nhận đơn (online). Vui lòng tắt nhận đơn trước.");
        }

        // 2. Kiểm tra booking đang xử lý: nếu có booking chưa kết thúc thì từ chối cập nhật
        if (bookingRepository.hasActiveBookings(provider.getId(), ACTIVE_BOOKING_STATUSES)) {
            throw new BadRequestException("Không thể cập nhật hồ sơ khi đang có đơn hàng đang trong quá trình xử lý.");
        }

        String sanitizedIdDoc = sanitizeAndAuthorizeDocRef(user.getId(), request.idDocumentUrl(), true);
        String sanitizedLicense = sanitizeAndAuthorizeDocRef(user.getId(), request.businessLicenseUrl(), false);

        // Cập nhật các thông tin được phép sửa
        provider.setBusinessName(request.businessName());
        provider.setIdDocumentUrl(sanitizedIdDoc);
        provider.setBusinessLicenseUrl(sanitizedLicense);
        provider.setAddress(request.address());
        provider.setBaseLat(request.baseLat());
        provider.setBaseLng(request.baseLng());
        if (request.serviceRadiusKm() != null) {
            provider.setServiceRadiusKm(request.serviceRadiusKm());
        }

        // Chuyển trạng thái duyệt về PENDING, đảm bảo is_active = false và xóa lý do từ chối
        provider.setApprovalStatus(ApprovalStatus.PENDING);
        provider.setActive(false);
        provider.setRejectionReason(null);

        ProviderProfile saved = providerProfileRepository.save(provider);
        return providerProfileMapper.toResponse(saved);
    }

    @Transactional
    public ProviderProfileResponse updateActiveStatus(User user, ProviderActiveRequest request) {
        if (user == null || user.getId() == null) {
            throw new UnauthorizedException("Vui lòng đăng nhập để thực hiện thao tác này");
        }

        ProviderProfile provider = providerProfileRepository.findByUserIdWithLock(user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Hồ sơ thợ không tồn tại"));

        if (user.getCurrentRole() != null && "CUSTOMER".equalsIgnoreCase(user.getCurrentRole())) {
            throw new org.springframework.security.access.AccessDeniedException("Tài khoản hiện đang ở vai trò khách hàng, không thể thực hiện thao tác của thợ");
        }

        boolean requestedActive = Boolean.TRUE.equals(request.isActive());
        boolean availabilityChanged = requestedActive != provider.isActive();

        if (requestedActive) {
            // Chỉ provider APPROVED mới được bật nhận đơn (online)
            if (provider.getApprovalStatus() != ApprovalStatus.APPROVED) {
                throw new BadRequestException("Chỉ thợ đã được phê duyệt (APPROVED) mới được phép bật nhận đơn.");
            }
            // Bắt buộc có GPS hợp lệ và còn mới trước khi bật nhận đơn
            java.time.Instant nowInstant = java.time.Instant.now(clock);
            java.time.Instant minRecordedAt = nowInstant.minus(locationMaxAge);
            ProviderLocation loc = providerLocationRepository.findByProviderId(provider.getId()).orElse(null);
            if (loc == null
                    || loc.getRecordedAt() == null
                    || loc.getRecordedAt().isBefore(minRecordedAt)
                    || loc.getAccuracyM() == null
                    || loc.getAccuracyM() > locationMaxAccuracyM) {
                throw new BadRequestException("Cần cập nhật vị trí GPS hợp lệ và còn mới trước khi bật nhận đơn.");
            }
            provider.setActive(true);
        } else {
            // Tắt online: cho phép cả khi đang làm việc.
            // Hết hạn mọi offer chưa được khách chọn (PENDING / ACCEPTED trên booking SEARCHING)
            List<BookingOffer> waitingOffers = bookingOfferRepository.findWaitingOffersForProvider(
                    provider.getId(),
                    List.of(OfferStatus.PENDING, OfferStatus.ACCEPTED),
                    BookingStatus.SEARCHING
            );
            provider.setActive(false);
            bookingOfferRepository.expireOffersForProvider(
                    provider.getId(),
                    OfferStatus.EXPIRED,
                    List.of(OfferStatus.PENDING, OfferStatus.ACCEPTED),
                    BookingStatus.SEARCHING
            );
            for (BookingOffer o : waitingOffers) {
                webSocketSyncService.notifyOfferExpired(provider.getId(), o.getId(), o.getBooking().getId());
                webSocketSyncService.notifyOfferExpiredForBooking(o.getBooking().getId(), o.getId(), provider.getId());
            }
        }

        ProviderProfile saved = providerProfileRepository.save(provider);
        if (availabilityChanged) {
            webSocketSyncService.notifyProviderAvailabilityChanged(saved.getId());
        }
        return providerProfileMapper.toResponse(saved);
    }

    /**
     * Cập nhật vị trí GPS hiện tại của thợ (UPSERT, chống GPS cũ/trùng ghi đè GPS mới hơn).
     * Nếu thợ đang trong trạng thái PROVIDER_EN_ROUTE trên một booking, phát WebSocket PROVIDER_LOCATION_UPDATED sau commit.
     */
    @Transactional
    public ProviderLocationResponse updateLocation(User user, UpdateProviderLocationRequest request) {
        if (user == null || user.getId() == null) {
            throw new UnauthorizedException("Vui lòng đăng nhập để thực hiện thao tác này");
        }
        if (user.getCurrentRole() != null && "CUSTOMER".equalsIgnoreCase(user.getCurrentRole())) {
            throw new org.springframework.security.access.AccessDeniedException("Tài khoản hiện đang ở vai trò khách hàng, không thể cập nhật GPS của thợ");
        }

        ProviderProfile provider = providerProfileRepository.findByUserId(user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Hồ sơ thợ không tồn tại"));

        if (provider.getApprovalStatus() != ApprovalStatus.APPROVED) {
            throw new BadRequestException("Hồ sơ thợ chưa được phê duyệt");
        }

        if (request.accuracyM() == null || request.accuracyM() <= 0 || request.accuracyM() > locationMaxAccuracyM) {
            throw new BadRequestException("Độ chính xác GPS không hợp lệ hoặc vượt quá ngưỡng cho phép (" + (int) locationMaxAccuracyM + "m)");
        }

        java.time.Instant nowInstant = java.time.Instant.now(clock);
        java.time.Instant recordedAt = request.recordedAt();

        if (recordedAt.isAfter(nowInstant.plusSeconds(60))) {
            throw new BadRequestException("Thời điểm lấy GPS (recordedAt) không được vượt quá thời gian hiện tại");
        }
        if (recordedAt.isBefore(nowInstant.minus(locationMaxAge))) {
            throw new BadRequestException("Dữ liệu GPS đã quá hạn (" + locationMaxAge.toSeconds() + " giây)");
        }

        int affected = providerLocationRepository.upsertIfNewer(
                provider.getId(),
                request.latitude(),
                request.longitude(),
                request.accuracyM(),
                request.heading(),
                request.speedMps(),
                recordedAt,
                nowInstant
        );

        boolean updated = affected > 0;
        ProviderLocation current = providerLocationRepository.findByProviderId(provider.getId()).orElse(null);

        if (updated && current != null) {
            List<Booking> enRouteBookings = bookingRepository.findActiveBookingsByProviderId(
                    provider.getId(),
                    List.of(BookingStatus.PROVIDER_EN_ROUTE)
            );
            if (!enRouteBookings.isEmpty()) {
                Booking activeBooking = enRouteBookings.get(0);
                BookingProviderLocationResponse payloadData = new BookingProviderLocationResponse(
                        activeBooking.getId(),
                        provider.getId(),
                        current.getLatitude(),
                        current.getLongitude(),
                        current.getAccuracyM(),
                        current.getHeading(),
                        current.getSpeedMps(),
                        current.getRecordedAt(),
                        current.getUpdatedAt(),
                        false,
                        null
                );
                webSocketSyncService.notifyProviderLocationUpdated(activeBooking, payloadData, user.getId());
            }
        }

        if (current != null) {
            return new ProviderLocationResponse(
                    current.getProviderId(),
                    current.getLatitude(),
                    current.getLongitude(),
                    current.getAccuracyM(),
                    current.getHeading(),
                    current.getSpeedMps(),
                    current.getRecordedAt(),
                    current.getUpdatedAt(),
                    current.getRecordedAt().isBefore(nowInstant.minus(locationMaxAge)),
                    updated
            );
        }

        return new ProviderLocationResponse(
                provider.getId(),
                request.latitude(),
                request.longitude(),
                request.accuracyM(),
                request.heading(),
                request.speedMps(),
                recordedAt,
                nowInstant,
                false,
                updated
        );
    }

    // Lấy danh sách pending sắp xếp ổn định updatedAt DESC, id DESC và tránh N+1 query
    @Transactional(readOnly = true)
    public Page<ProviderProfileResponse> getPendingProviders(Pageable pageable) {
        int page = pageable == null ? 0 : Math.max(0, pageable.getPageNumber());
        int size = pageable == null ? 10 : Math.max(1, Math.min(pageable.getPageSize(), 100));
        Sort sort = Sort.by(Sort.Order.desc("updatedAt"), Sort.Order.desc("id"));
        return providerProfileRepository.findByApprovalStatusAsResponse(
                ApprovalStatus.PENDING,
                PageRequest.of(page, size, sort)
        );
    }

    // Approve provider
    @Transactional
    public ProviderProfileResponse approveProvider(UUID providerId) {
        ProviderProfile provider = providerProfileRepository
                .findByIdWithLock(providerId)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Provider not found")
                );

        if (provider.getApprovalStatus() != ApprovalStatus.PENDING) {
            throw new BadRequestException(
                    "Only pending providers can be approved"
            );
        }

        provider.setApprovalStatus(ApprovalStatus.APPROVED);
        provider.setRejectionReason(null);
        // Sau khi admin duyệt: cấp quyền thợ và giữ offline đến khi thợ tự bật
        provider.setActive(false);

        User u = provider.getUser();
        if (u != null && roleRepository != null && userRepository != null) {
            roleRepository.findByName("PROVIDER").ifPresent(role -> {
                if (!u.getRoles().contains(role)) {
                    u.getRoles().add(role);
                    userRepository.save(u);
                }
            });
        }

        ProviderProfile savedProvider = providerProfileRepository.save(provider);
        return providerProfileMapper.toResponse(savedProvider);
    }

    // Reject provider
    @Transactional
    public ProviderProfileResponse rejectProvider(
            UUID providerId,
            String reason
    ) {
        if (reason == null || reason.trim().isBlank()) {
            throw new BadRequestException("Rejection reason is required");
        }
        String trimmedReason = reason.trim();
        if (trimmedReason.length() > 500) {
            throw new BadRequestException("Rejection reason must not exceed 500 characters");
        }

        ProviderProfile provider = providerProfileRepository
                .findByIdWithLock(providerId)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Provider not found")
                );

        if (provider.getApprovalStatus() != ApprovalStatus.PENDING) {
            throw new BadRequestException(
                    "Only pending providers can be rejected"
            );
        }

        provider.setApprovalStatus(ApprovalStatus.REJECTED);
        provider.setRejectionReason(reason.trim());
        provider.setActive(false);

        ProviderProfile savedProvider = providerProfileRepository.save(provider);
        return providerProfileMapper.toResponse(savedProvider);
    }

    @Transactional(readOnly = true)
    public List<IncomingOfferResponse> getIncomingOffers(User user) {
        UUID providerId = providerProfileRepository.findIdByUserId(user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Provider profile not found"));

        Instant now = Instant.now(clock);

        // Chỉ trả về offer PENDING còn hiệu lực trên booking đang SEARCHING
        return bookingOfferRepository.findPendingIncomingOffersForProvider(providerId, now, BookingStatus.SEARCHING)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<IncomingOfferResponse> getAcceptedOffers(User user) {
        UUID providerId = providerProfileRepository.findIdByUserId(user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Provider profile not found"));

        // Chỉ trả về offer ACCEPTED trên booking vẫn đang SEARCHING (không áp dụng expiresAt của PENDING)
        return bookingOfferRepository.findAcceptedOffersForProvider(providerId, BookingStatus.SEARCHING)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public IncomingOfferResponse getOfferDetails(UUID offerId, User user) {
        UUID providerId = providerProfileRepository.findIdByUserId(user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Provider profile not found"));

        BookingOffer offer = bookingOfferRepository.findPendingDetailsForProvider(offerId, providerId, Instant.now(clock))
                .orElseThrow(() -> new ResourceNotFoundException("Offer not exists: " + offerId));

        return toResponse(offer);
    }

    @Transactional(readOnly = true)
    public IncomingOfferResponse getAcceptedOfferDetails(UUID offerId, User user) {
        UUID providerId = providerProfileRepository.findIdByUserId(user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Provider profile not found"));
        BookingOffer offer = bookingOfferRepository.findAcceptedDetailsForProvider(offerId, providerId)
                .orElseThrow(() -> new ResourceNotFoundException("Offer not exists: " + offerId));
        return toResponse(offer);
    }

    private IncomingOfferResponse toResponse(BookingOffer o) {
        return IncomingOfferResponse.from(o);
    }

    /**
     * Provider xem lịch sử các đơn đã kết thúc (COMPLETED và CANCELLED) của mình.
     */
    @Transactional(readOnly = true)
    public Page<BookingResponse> getProviderBookings(User user, BookingStatus status, Pageable pageable) {
        if (user == null || user.getId() == null) {
            throw new UnauthorizedException("Vui lòng đăng nhập để thực hiện thao tác này");
        }

        ProviderProfile provider = providerProfileRepository.findByUserId(user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Hồ sơ thợ không tồn tại"));

        Set<BookingStatus> allowedStatuses = Set.of(BookingStatus.COMPLETED, BookingStatus.CANCELLED);
        if (status != null) {
            if (!allowedStatuses.contains(status)) {
                throw new BadRequestException("Lịch sử đơn chỉ bao gồm các đơn đã kết thúc (COMPLETED hoặc CANCELLED)");
            }
            return bookingRepository.findByProviderIdAndStatus(provider.getId(), status, pageable)
                    .map(bookingMapper::toBookingResponse);
        }

        return bookingRepository.findByProviderIdAndStatusIn(provider.getId(), allowedStatuses, pageable)
                .map(bookingMapper::toBookingResponse);
    }

    /**
     * Provider xem doanh thu theo ngày cụ thể (mặc định hôm nay).
     * Chỉ tính từ các đơn COMPLETED được xác nhận thanh toán trong ngày đó.
     */
    @Transactional(readOnly = true)
    public ProviderRevenueResponse getProviderRevenue(User user, LocalDate date) {
        if (user == null || user.getId() == null) {
            throw new UnauthorizedException("Vui lòng đăng nhập để thực hiện thao tác này");
        }

        ProviderProfile provider = providerProfileRepository.findByUserId(user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Hồ sơ thợ không tồn tại"));

        LocalDate targetDate = (date != null) ? date : LocalDate.now(clock.withZone(AppConfig.BUSINESS_ZONE));
        Instant startInclusive = targetDate.atStartOfDay(AppConfig.BUSINESS_ZONE).toInstant();
        Instant endExclusive = targetDate.plusDays(1).atStartOfDay(AppConfig.BUSINESS_ZONE).toInstant();

        List<Booking> completedBookings = bookingRepository.findCompletedBookingsWithQuotesByProviderAndDateRange(
                provider.getId(),
                BookingStatus.COMPLETED,
                startInclusive,
                endExclusive
        );

        BigDecimal totalRevenue = completedBookings.stream()
                .map(b -> b.getQuotes().stream()
                        .filter(q -> q.getStatus() == QuoteStatus.ACCEPTED)
                        .map(RepairQuote::getTotalAmount)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElse(BigDecimal.ZERO))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        List<BookingResponse> bookingResponses = completedBookings.stream()
                .map(bookingMapper::toBookingResponse)
                .toList();

        return new ProviderRevenueResponse(
                targetDate,
                totalRevenue,
                completedBookings.size(),
                bookingResponses
        );
    }
}
