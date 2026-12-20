package com.nhom6.motofix.service;

import com.nhom6.motofix.dto.respond.*;
import com.nhom6.motofix.entity.*;
import com.nhom6.motofix.enums.ApprovalStatus;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.PaymentMethod;
import com.nhom6.motofix.enums.QuoteStatus;
import com.nhom6.motofix.exception.BadRequestException;
import com.nhom6.motofix.exception.ResourceNotFoundException;
import com.nhom6.motofix.repository.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminManagementService {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String SUCCESS_RATE_FORMULA = "COMPLETED / (COMPLETED + CANCELLED) * 100";

    private static final Set<BookingStatus> ACTIVE_STATUSES = EnumSet.of(
            BookingStatus.SEARCHING,
            BookingStatus.SELECTED_PROVIDER,
            BookingStatus.PROVIDER_SELECTED,
            BookingStatus.PROVIDER_EN_ROUTE,
            BookingStatus.INSPECTING,
            BookingStatus.AWAITING_QUOTE_APPROVAL,
            BookingStatus.IN_PROGRESS,
            BookingStatus.WAITING_PAYMENT
    );

    private final EntityManager entityManager;
    private final UserRepository userRepository;
    private final ProviderProfileRepository providerProfileRepository;
    private final BookingRepository bookingRepository;
    private final RepairQuoteRepository repairQuoteRepository;
    private final ReviewRepository reviewRepository;
    private final UserPushTokenRepository userPushTokenRepository;
    private final AuthSessionService authSessionService;
    private final UserService userService;

    private VoiceCallService voiceCallService;

    @Autowired(required = false)
    public void setVoiceCallService(VoiceCallService voiceCallService) {
        this.voiceCallService = voiceCallService;
    }

    @Value("${provider.location.max-age:300s}")
    private Duration locationMaxAge;

    @Value("${provider.location.max-accuracy-m:200.0}")
    private double locationMaxAccuracyM;

    @Transactional(readOnly = true)
    public AdminDashboardResponse getDashboard(int daysParam) {
        int days = Math.max(7, Math.min(90, daysParam));

        long totalCustomers = querySingleLong("""
                SELECT COUNT(DISTINCT u.id) FROM users u
                JOIN user_roles ur ON ur.user_id = u.id
                JOIN roles r ON r.id = ur.role_id
                WHERE UPPER(r.name) IN ('CUSTOMER', 'USER')
                """);

        Object[] provCounts = (Object[]) entityManager.createNativeQuery("""
                SELECT
                    COUNT(*),
                    COUNT(*) FILTER (WHERE approval_status = 'APPROVED'),
                    COUNT(*) FILTER (WHERE approval_status = 'PENDING'),
                    COUNT(*) FILTER (WHERE approval_status = 'REJECTED'),
                    COUNT(*) FILTER (WHERE approval_status = 'APPROVED' AND is_active = true)
                FROM provider_profile
                """).getSingleResult();
        long totalProviders = toLong(provCounts[0]);
        long approvedProviders = toLong(provCounts[1]);
        long pendingProviders = toLong(provCounts[2]);
        long rejectedProviders = toLong(provCounts[3]);
        long onlineProviders = toLong(provCounts[4]);

        Instant minRecordedAt = Instant.now().minus(locationMaxAge != null ? locationMaxAge : Duration.ofSeconds(300));
        Query availQuery = entityManager.createNativeQuery("""
                SELECT COUNT(DISTINCT p.id)
                FROM provider_profile p
                JOIN users u ON u.id = p.user_id
                JOIN provider_locations pl ON pl.provider_id = p.id
                WHERE p.approval_status = 'APPROVED'
                  AND p.is_active = true
                  AND LOWER(u.status) = 'active'
                  AND pl.recorded_at >= :minRecordedAt
                  AND pl.accuracy_m > 0
                  AND pl.accuracy_m <= :maxAccuracyM
                  AND NOT EXISTS (
                      SELECT 1 FROM bookings b
                      WHERE b.provider_id = p.id
                        AND b.status IN ('SELECTED_PROVIDER','PROVIDER_SELECTED','PROVIDER_EN_ROUTE','INSPECTING','AWAITING_QUOTE_APPROVAL','IN_PROGRESS','WAITING_PAYMENT')
                  )
                """);
        availQuery.setParameter("minRecordedAt", java.sql.Timestamp.from(minRecordedAt));
        availQuery.setParameter("maxAccuracyM", locationMaxAccuracyM);
        long availableProviders = toLong(availQuery.getSingleResult());

        Object[] bkCounts = (Object[]) entityManager.createNativeQuery("""
                SELECT
                    COUNT(*),
                    COUNT(*) FILTER (WHERE status = 'COMPLETED'),
                    COUNT(*) FILTER (WHERE status = 'CANCELLED')
                FROM bookings
                """).getSingleResult();
        long totalBookings = toLong(bkCounts[0]);
        long completedBookings = toLong(bkCounts[1]);
        long cancelledBookings = toLong(bkCounts[2]);
        long activeBookings = Math.max(0L, totalBookings - completedBookings - cancelledBookings);

        long resolved = completedBookings + cancelledBookings;
        double successRate = resolved > 0
                ? BigDecimal.valueOf(completedBookings * 100.0 / resolved)
                        .setScale(1, RoundingMode.HALF_UP)
                        .doubleValue()
                : 0.0;

        LocalDate today = LocalDate.now(VN_ZONE);
        LocalDate startDate = today.minusDays(days - 1L);
        Instant startInstant = startDate.atStartOfDay(VN_ZONE).toInstant();
        Instant endInstant = today.plusDays(1L).atStartOfDay(VN_ZONE).toInstant();

        Map<LocalDate, long[]> buckets = new LinkedHashMap<>();
        for (int i = 0; i < days; i++) {
            buckets.put(startDate.plusDays(i), new long[4]); // total, completed, cancelled, active
        }

        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery("""
                SELECT
                    (b.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS d,
                    COUNT(*),
                    COUNT(*) FILTER (WHERE b.status = 'COMPLETED'),
                    COUNT(*) FILTER (WHERE b.status = 'CANCELLED')
                FROM bookings b
                WHERE b.created_at >= :start AND b.created_at < :end
                GROUP BY d
                """)
                .setParameter("start", java.sql.Timestamp.from(startInstant))
                .setParameter("end", java.sql.Timestamp.from(endInstant))
                .getResultList();

        for (Object[] row : rows) {
            LocalDate d = toLocalDate(row[0]);
            if (d == null) continue;
            long[] bucket = buckets.get(d);
            if (bucket == null) continue;
            long total = toLong(row[1]);
            long completed = toLong(row[2]);
            long cancelled = toLong(row[3]);
            bucket[0] = total;
            bucket[1] = completed;
            bucket[2] = cancelled;
            bucket[3] = Math.max(0L, total - completed - cancelled);
        }

        List<AdminDashboardResponse.AdminDailyBookingPoint> daily = buckets.entrySet().stream()
                .map(e -> new AdminDashboardResponse.AdminDailyBookingPoint(
                        e.getKey().toString(),
                        e.getValue()[0],
                        e.getValue()[1],
                        e.getValue()[2],
                        e.getValue()[3]
                ))
                .toList();

        return new AdminDashboardResponse(
                totalCustomers,
                totalProviders,
                approvedProviders,
                pendingProviders,
                rejectedProviders,
                onlineProviders,
                availableProviders,
                totalBookings,
                activeBookings,
                completedBookings,
                cancelledBookings,
                successRate,
                SUCCESS_RATE_FORMULA,
                days,
                daily
        );
    }

    @Transactional(readOnly = true)
    public Page<AdminBookingSummaryResponse> listBookings(
            String q,
            String statusParam,
            LocalDate from,
            LocalDate to,
            int page,
            int size
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(100, size));
        Pageable pageable = PageRequest.of(safePage, safeSize);

        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        Map<String, Object> params = new HashMap<>();

        if (statusParam != null && !statusParam.isBlank() && !"ALL".equalsIgnoreCase(statusParam.trim())) {
            String normalized = statusParam.trim().toUpperCase();
            if ("ACTIVE".equals(normalized)) {
                List<String> activeNames = ACTIVE_STATUSES.stream().map(Enum::name).toList();
                where.append(" AND b.status IN (:activeStatuses) ");
                params.put("activeStatuses", activeNames);
            } else {
                try {
                    BookingStatus st = BookingStatus.valueOf(normalized);
                    where.append(" AND b.status = :status ");
                    params.put("status", st.name());
                } catch (IllegalArgumentException ex) {
                    throw new BadRequestException("Trạng thái đơn không hợp lệ: " + statusParam);
                }
            }
        }
        if (from != null) {
            where.append(" AND b.created_at >= :fromInstant ");
            params.put("fromInstant", java.sql.Timestamp.from(from.atStartOfDay(VN_ZONE).toInstant()));
        }
        if (to != null) {
            where.append(" AND b.created_at < :toInstant ");
            params.put("toInstant", java.sql.Timestamp.from(to.plusDays(1L).atStartOfDay(VN_ZONE).toInstant()));
        }
        boolean hasKeyword = q != null && !q.isBlank();
        if (hasKeyword) {
            String clean = q.trim().replace("#", "").toLowerCase();
            where.append("""
                     AND (
                        LOWER(CAST(b.id AS text)) LIKE :kw
                        OR LOWER(COALESCE(b.address, '')) LIKE :kw
                        OR LOWER(COALESCE(b.vehicle_brand, '')) LIKE :kw
                        OR LOWER(COALESCE(b.vehicle_model, '')) LIKE :kw
                        OR LOWER(COALESCE(b.vehicle_license_plate, '')) LIKE :kw
                        OR LOWER(COALESCE(c.full_name, '')) LIKE :kw
                        OR LOWER(COALESCE(c.phone, '')) LIKE :kw
                        OR LOWER(COALESCE(p.business_name, '')) LIKE :kw
                     )
                    """);
            params.put("kw", "%" + clean + "%");
        }

        String countFrom = hasKeyword
                ? " FROM bookings b LEFT JOIN users c ON c.id = b.customer_id LEFT JOIN provider_profile p ON p.id = b.provider_id "
                : " FROM bookings b ";
        Query countQ = entityManager.createNativeQuery("SELECT COUNT(*) " + countFrom + where);
        params.forEach(countQ::setParameter);
        long total = toLong(countQ.getSingleResult());

        if (total == 0L || (long) safePage * safeSize >= total) {
            return new PageImpl<>(List.of(), pageable, total);
        }

        String dataSql = """
                SELECT
                    CAST(b.id AS text),
                    b.status,
                    b.created_at,
                    b.updated_at,
                    b.completed_at,
                    b.address,
                    b.vehicle_brand,
                    b.vehicle_model,
                    b.vehicle_license_plate,
                    CAST(c.id AS text),
                    c.full_name,
                    c.phone,
                    CAST(p.id AS text),
                    p.business_name,
                    b.payment_method,
                    fq.total_amount,
                    rv.rating
                FROM bookings b
                LEFT JOIN users c ON c.id = b.customer_id
                LEFT JOIN provider_profile p ON p.id = b.provider_id
                LEFT JOIN reviews rv ON rv.booking_id = b.id
                LEFT JOIN LATERAL (
                    SELECT rq.total_amount
                    FROM repair_quotes rq
                    WHERE rq.booking_id = b.id AND rq.status = 'ACCEPTED'
                    ORDER BY rq.version DESC
                    LIMIT 1
                ) fq ON true
                """ + where + " ORDER BY b.created_at DESC, b.id DESC";

        Query dataQ = entityManager.createNativeQuery(dataSql);
        params.forEach(dataQ::setParameter);
        dataQ.setFirstResult(safePage * safeSize);
        dataQ.setMaxResults(safeSize);

        @SuppressWarnings("unchecked")
        List<Object[]> rows = dataQ.getResultList();
        List<AdminBookingSummaryResponse> content = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            UUID id = UUID.fromString(String.valueOf(r[0]));
            BookingStatus st = r[1] != null ? BookingStatus.valueOf(String.valueOf(r[1])) : null;
            PaymentMethod pm = r[14] != null ? PaymentMethod.valueOf(String.valueOf(r[14])) : null;
            BigDecimal finalAmount = toBigDecimal(r[15]);
            Integer rating = r[16] instanceof Number n ? n.intValue() : null;
            content.add(new AdminBookingSummaryResponse(
                    id,
                    shortCode(id),
                    st,
                    toInstant(r[2]),
                    toInstant(r[3]),
                    toInstant(r[4]),
                    (String) r[5],
                    (String) r[6],
                    (String) r[7],
                    (String) r[8],
                    r[9] != null ? UUID.fromString(String.valueOf(r[9])) : null,
                    (String) r[10],
                    (String) r[11],
                    r[12] != null ? UUID.fromString(String.valueOf(r[12])) : null,
                    (String) r[13],
                    pm,
                    finalAmount,
                    rating
            ));
        }

        return new PageImpl<>(content, pageable, total);
    }

    @Transactional(readOnly = true)
    public AdminBookingDetailResponse getBookingDetail(UUID bookingId) {
        Booking b = bookingRepository.findByIdWithDetails(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn cứu hộ"));

        List<RepairQuote> quoteEntities = repairQuoteRepository.findByBookingIdOrderByVersionAsc(bookingId);
        List<QuoteResponse> quotes = quoteEntities.stream()
                .map(QuoteResponse::from)
                .toList();

        BigDecimal finalAmount = quoteEntities.stream()
                .filter(q -> q.getStatus() == QuoteStatus.ACCEPTED)
                .reduce((first, second) -> second)
                .map(RepairQuote::getTotalAmount)
                .orElse(null);

        AdminBookingDetailResponse.ReviewInfo reviewInfo = reviewRepository.findByBookingId(bookingId)
                .map(r -> new AdminBookingDetailResponse.ReviewInfo(
                        r.getId(), r.getRating(), r.getComment(), r.getCreatedAt()))
                .orElse(null);

        AdminBookingDetailResponse.CustomerInfo customerInfo = b.getCustomer() != null
                ? new AdminBookingDetailResponse.CustomerInfo(
                        b.getCustomer().getId(),
                        b.getCustomer().getFullName(),
                        b.getCustomer().getEmail(),
                        b.getCustomer().getPhone(),
                        b.getCustomer().getStatus())
                : null;

        AdminBookingDetailResponse.ProviderInfo providerInfo = b.getProvider() != null
                ? new AdminBookingDetailResponse.ProviderInfo(
                        b.getProvider().getId(),
                        b.getProvider().getUser() != null ? b.getProvider().getUser().getId() : null,
                        b.getProvider().getBusinessName(),
                        b.getProvider().getUser() != null ? b.getProvider().getUser().getFullName() : null,
                        b.getProvider().getUser() != null ? b.getProvider().getUser().getPhone() : null,
                        b.getProvider().getAddress(),
                        b.getProvider().getApprovalStatus(),
                        b.getProvider().getRatingAvg())
                : null;

        PaymentMethod paymentMethod = b.getPaymentMethod();

        return new AdminBookingDetailResponse(
                b.getId(),
                shortCode(b.getId()),
                b.getStatus(),
                b.getProblemDescription(),
                b.getAddress(),
                b.getLatitude(),
                b.getLongitude(),
                b.getVehicleBrand(),
                b.getVehicleModel(),
                b.getVehicleLicensePlate(),
                customerInfo,
                providerInfo,
                quotes,
                paymentMethod,
                finalAmount,
                reviewInfo,
                b.getCreatedAt(),
                b.getUpdatedAt(),
                b.getCompletedAt()
        );
    }

    @Transactional(readOnly = true)
    public Page<AdminUserSummaryResponse> listUsers(
            String q,
            String roleParam,
            String statusParam,
            int page,
            int size
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(100, size));
        Pageable pageable = PageRequest.of(safePage, safeSize);

        StringBuilder where = new StringBuilder("""
                 WHERE NOT EXISTS (
                    SELECT 1 FROM user_roles aur
                    JOIN roles ar ON ar.id = aur.role_id
                    WHERE aur.user_id = u.id AND UPPER(ar.name) = 'ADMIN'
                 )
                """);
        Map<String, Object> params = new HashMap<>();

        if (statusParam != null && !statusParam.isBlank() && !"ALL".equalsIgnoreCase(statusParam.trim())) {
            String st = statusParam.trim().toLowerCase();
            if (!"active".equals(st) && !"locked".equals(st)) {
                throw new BadRequestException("Trạng thái tài khoản không hợp lệ: " + statusParam);
            }
            where.append(" AND LOWER(u.status) = :status ");
            params.put("status", st);
        }
        if (roleParam != null && !roleParam.isBlank() && !"ALL".equalsIgnoreCase(roleParam.trim())) {
            String role = roleParam.trim().toUpperCase();
            if (!"CUSTOMER".equals(role) && !"PROVIDER".equals(role)) {
                throw new BadRequestException("Vai trò lọc không hợp lệ: " + roleParam);
            }
            if ("PROVIDER".equals(role)) {
                where.append("""
                         AND (
                            EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id = ur.role_id WHERE ur.user_id = u.id AND UPPER(r.name) = 'PROVIDER')
                            OR EXISTS (SELECT 1 FROM provider_profile pp WHERE pp.user_id = u.id)
                         )
                        """);
            } else {
                where.append("""
                         AND EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id = ur.role_id WHERE ur.user_id = u.id AND UPPER(r.name) IN ('CUSTOMER', 'USER'))
                        """);
            }
        }
        if (q != null && !q.isBlank()) {
            where.append("""
                     AND (
                        LOWER(u.full_name) LIKE :kw
                        OR LOWER(u.email) LIKE :kw
                        OR LOWER(u.phone) LIKE :kw
                     )
                    """);
            params.put("kw", "%" + q.trim().toLowerCase() + "%");
        }

        Query countQ = entityManager.createNativeQuery("SELECT COUNT(*) FROM users u " + where);
        params.forEach(countQ::setParameter);
        long total = toLong(countQ.getSingleResult());

        if (total == 0L || (long) safePage * safeSize >= total) {
            return new PageImpl<>(List.of(), pageable, total);
        }

        String dataSql = """
                WITH page_users AS (
                    SELECT u.id, u.full_name, u.email, u.phone, u.avatar_url, u.status,
                           u."current_role", u.auth_provider, u.created_at
                    FROM users u
                """ + where + """
                    ORDER BY u.created_at DESC, u.id DESC
                    LIMIT :pageLimit OFFSET :pageOffset
                )
                SELECT
                    CAST(pu.id AS text),
                    pu.full_name,
                    pu.email,
                    pu.phone,
                    pu.avatar_url,
                    pu.status,
                    rr.roles_csv,
                    pu."current_role",
                    pu.auth_provider,
                    pp.approval_status,
                    pp.is_active,
                    pu.created_at
                FROM page_users pu
                LEFT JOIN provider_profile pp ON pp.user_id = pu.id
                LEFT JOIN LATERAL (
                    SELECT STRING_AGG(r.name, ',' ORDER BY r.name) AS roles_csv
                    FROM user_roles ur
                    JOIN roles r ON r.id = ur.role_id
                    WHERE ur.user_id = pu.id
                ) rr ON true
                ORDER BY pu.created_at DESC, pu.id DESC
                """;
        Query dataQ = entityManager.createNativeQuery(dataSql);
        params.forEach(dataQ::setParameter);
        dataQ.setParameter("pageLimit", safeSize);
        dataQ.setParameter("pageOffset", safePage * safeSize);

        @SuppressWarnings("unchecked")
        List<Object[]> rows = dataQ.getResultList();
        List<AdminUserSummaryResponse> content = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            String rolesCsv = r[6] != null ? String.valueOf(r[6]) : "";
            Set<String> roles = rolesCsv.isBlank()
                    ? Set.of()
                    : Arrays.stream(rolesCsv.split(","))
                            .map(String::trim)
                            .filter(s -> !s.isEmpty())
                            .collect(Collectors.toCollection(LinkedHashSet::new));
            ApprovalStatus approval = r[9] != null ? ApprovalStatus.valueOf(String.valueOf(r[9])) : null;
            Boolean isActive = r[10] instanceof Boolean bVal ? bVal : (r[10] != null ? Boolean.valueOf(String.valueOf(r[10])) : null);
            content.add(new AdminUserSummaryResponse(
                    UUID.fromString(String.valueOf(r[0])),
                    (String) r[1],
                    (String) r[2],
                    (String) r[3],
                    (String) r[4],
                    (String) r[5],
                    roles,
                    (String) r[7],
                    (String) r[8],
                    approval,
                    isActive,
                    toInstant(r[11])
            ));
        }

        return new PageImpl<>(content, pageable, total);
    }

    @Transactional(readOnly = true)
    public AdminUserDetailResponse getUserDetail(UUID userId) {
        User u = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy người dùng"));
        return toUserDetail(u);
    }

    @Transactional
    public AdminUserDetailResponse updateUserStatus(UUID targetUserId, String requestedStatus, User adminActor) {
        if (requestedStatus == null || requestedStatus.isBlank()) {
            throw new BadRequestException("Trạng thái tài khoản là bắt buộc");
        }
        String normalized = requestedStatus.trim().toLowerCase();
        if (!"active".equals(normalized) && !"locked".equals(normalized)) {
            throw new BadRequestException("Trạng thái tài khoản chỉ chấp nhận 'active' hoặc 'locked'");
        }
        if (adminActor != null && adminActor.getId() != null && adminActor.getId().equals(targetUserId)) {
            throw new BadRequestException("Không thể tự khóa tài khoản quản trị viên của chính bạn");
        }

        User user = userRepository.findByIdWithLock(targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy người dùng"));

        boolean targetIsAdmin = user.getRoles() != null && user.getRoles().stream()
                .anyMatch(r -> "ADMIN".equalsIgnoreCase(r.getName()));
        if (targetIsAdmin) {
            throw new AccessDeniedException("Không thể thay đổi trạng thái tài khoản Quản trị viên");
        }

        if ("locked".equals(normalized)) {
            // Block locking if user has any active rescue booking (as customer or provider)
            userService.checkNoActiveBookings(user, "Không thể khóa tài khoản khi người dùng đang có đơn cứu hộ chưa hoàn tất");

            user.setStatus("locked");

            // Force provider offline if present
            if (user.getProviderProfile() != null && user.getProviderProfile().isActive()) {
                ProviderProfile pp = user.getProviderProfile();
                pp.setActive(false);
                providerProfileRepository.save(pp);
            }

            // Increment tokenVersion & revoke all auth sessions/refresh tokens
            authSessionService.invalidateAll(user);
            userRepository.saveAndFlush(user);

            // Deactivate push tokens and end any active voice calls
            userPushTokenRepository.deactivateAllByUserId(targetUserId, Instant.now());
            if (voiceCallService != null) {
                voiceCallService.endActiveCallsForUser(targetUserId, "ACCOUNT_LOCKED");
            }
            log.info("Admin {} locked user {}", adminActor != null ? adminActor.getId() : null, targetUserId);
        } else {
            user.setStatus("active");
            userRepository.saveAndFlush(user);
            log.info("Admin {} unlocked user {}", adminActor != null ? adminActor.getId() : null, targetUserId);
        }

        return toUserDetail(user);
    }

    private AdminUserDetailResponse toUserDetail(User u) {
        UUID userId = u.getId();
        long custTotal = querySingleLongWithUuid("SELECT COUNT(*) FROM bookings WHERE customer_id = :id", userId);
        long custCompleted = querySingleLongWithUuid("SELECT COUNT(*) FROM bookings WHERE customer_id = :id AND status = 'COMPLETED'", userId);
        long custCancelled = querySingleLongWithUuid("SELECT COUNT(*) FROM bookings WHERE customer_id = :id AND status = 'CANCELLED'", userId);
        long custActive = Math.max(0L, custTotal - custCompleted - custCancelled);

        ProviderProfile pp = u.getProviderProfile();
        AdminUserDetailResponse.ProviderSummary providerSummary = null;
        long provActive = 0L;
        if (pp != null) {
            long provTotal = querySingleLongWithUuid("SELECT COUNT(*) FROM bookings WHERE provider_id = :id", pp.getId());
            long provCompleted = querySingleLongWithUuid("SELECT COUNT(*) FROM bookings WHERE provider_id = :id AND status = 'COMPLETED'", pp.getId());
            long provCancelled = querySingleLongWithUuid("SELECT COUNT(*) FROM bookings WHERE provider_id = :id AND status = 'CANCELLED'", pp.getId());
            provActive = Math.max(0L, provTotal - provCompleted - provCancelled);
            providerSummary = new AdminUserDetailResponse.ProviderSummary(
                    pp.getId(),
                    pp.getBusinessName(),
                    pp.getAddress(),
                    pp.getApprovalStatus(),
                    pp.isActive(),
                    pp.getRatingAvg(),
                    pp.getRatingCount(),
                    provTotal,
                    provCompleted
            );
        }

        Set<String> roles = u.getRoles() != null
                ? u.getRoles().stream().map(Role::getName).collect(Collectors.toCollection(LinkedHashSet::new))
                : Set.of();

        return new AdminUserDetailResponse(
                u.getId(),
                u.getFullName(),
                u.getEmail(),
                u.getPhone(),
                u.getAvatarUrl(),
                u.getGender(),
                u.getStatus(),
                roles,
                u.getCurrentRole(),
                u.getAuthProvider(),
                u.getCreatedAt(),
                u.getUpdatedAt(),
                custTotal,
                custCompleted,
                custCancelled,
                custActive + provActive,
                providerSummary
        );
    }

    private long querySingleLong(String sql) {
        Object res = entityManager.createNativeQuery(sql).getSingleResult();
        return toLong(res);
    }

    private long querySingleLongWithUuid(String sql, UUID id) {
        Object res = entityManager.createNativeQuery(sql)
                .setParameter("id", id)
                .getSingleResult();
        return toLong(res);
    }

    private static long toLong(Object val) {
        return val instanceof Number n ? n.longValue() : 0L;
    }

    private static BigDecimal toBigDecimal(Object val) {
        if (val == null) return null;
        if (val instanceof BigDecimal bd) return bd;
        if (val instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        return new BigDecimal(String.valueOf(val));
    }

    private static Instant toInstant(Object val) {
        if (val == null) return null;
        if (val instanceof Instant inst) return inst;
        if (val instanceof java.sql.Timestamp ts) return ts.toInstant();
        if (val instanceof OffsetDateTime odt) return odt.toInstant();
        if (val instanceof LocalDateTime ldt) return ldt.toInstant(ZoneOffset.UTC);
        return Instant.parse(String.valueOf(val));
    }

    private static LocalDate toLocalDate(Object val) {
        if (val == null) return null;
        if (val instanceof LocalDate ld) return ld;
        if (val instanceof java.sql.Date sd) return sd.toLocalDate();
        if (val instanceof java.sql.Timestamp ts) return ts.toInstant().atZone(VN_ZONE).toLocalDate();
        return LocalDate.parse(String.valueOf(val));
    }

    private static String shortCode(UUID id) {
        if (id == null) return "";
        String clean = id.toString().replace("-", "").toUpperCase();
        return "#" + (clean.length() > 8 ? clean.substring(0, 8) : clean);
    }
}
