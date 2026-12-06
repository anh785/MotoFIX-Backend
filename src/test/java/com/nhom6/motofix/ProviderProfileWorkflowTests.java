package com.nhom6.motofix;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nhom6.motofix.dto.request.ProviderActiveRequest;
import com.nhom6.motofix.dto.request.ProviderProfileRequest;
import com.nhom6.motofix.dto.respond.ProviderProfileResponse;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.Role;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.ApprovalStatus;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.exception.BadRequestException;
import com.nhom6.motofix.exception.ResourceNotFoundException;
import com.nhom6.motofix.exception.UnauthorizedException;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.repository.RoleRepository;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.entity.BookingOffer;
import com.nhom6.motofix.entity.NearbyProviderView;
import com.nhom6.motofix.enums.OfferStatus;
import com.nhom6.motofix.repository.BookingOfferRepository;
import com.nhom6.motofix.service.AuthService;
import com.nhom6.motofix.service.BookingService;
import com.nhom6.motofix.service.UserService;
import com.nhom6.motofix.dto.request.RejectProviderRequest;
import com.nhom6.motofix.dto.request.UpdateUserProfileRequest;
import com.nhom6.motofix.dto.request.CreateBookingRequest;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.ProviderService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@Transactional
class ProviderProfileWorkflowTests {

    private MockMvc mockMvc;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private ProviderProfileRepository providerProfileRepository;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private ProviderService providerService;

    @Autowired
    private BookingOfferRepository bookingOfferRepository;

    @Autowired
    private BookingService bookingService;

    @Autowired
    private UserService userService;

    @Autowired
    private AuthService authService;

    @Autowired
    private EntityManager entityManager;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private User providerUser;
    private ProviderProfile providerProfile;
    private String providerToken;

    private User plainCustomer;
    private String customerToken;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();

        Role providerRole = roleRepository.findByName("PROVIDER").orElseGet(() -> {
            Role r = new Role();
            r.setName("PROVIDER");
            return roleRepository.save(r);
        });

        Role customerRole = roleRepository.findByName("CUSTOMER").orElseGet(() -> {
            Role r = new Role();
            r.setName("CUSTOMER");
            return roleRepository.save(r);
        });

        // Tạo Provider User
        providerUser = new User();
        providerUser.setFullName("Thợ Sửa Xe Test");
        providerUser.setEmail("provider_" + UUID.randomUUID() + "@motofix.vn");
        providerUser.setPhone("098" + (System.currentTimeMillis() % 10000000));
        providerUser.setPasswordHash(passwordEncoder.encode("Password123@"));
        providerUser.setStatus("active");
        providerUser.getRoles().add(providerRole);
        providerUser = userRepository.save(providerUser);
        providerToken = jwtService.generateToken(providerUser);

        // Tạo Provider Profile ban đầu (APPROVED, offline)
        providerProfile = new ProviderProfile();
        providerProfile.setUser(providerUser);
        providerProfile.setBusinessName("Tiệm Sửa Xe Phát Đạt");
        providerProfile.setIdDocumentUrl("https://supabase.co/storage/id_doc_1.jpg");
        providerProfile.setBusinessLicenseUrl("https://supabase.co/storage/license_1.jpg");
        providerProfile.setBaseLat(10.7769f);
        providerProfile.setBaseLng(106.7009f);
        providerProfile.setServiceRadiusKm(5.0f);
        providerProfile.setApprovalStatus(ApprovalStatus.APPROVED);
        providerProfile.setActive(false);
        providerProfile.setRatingAvg(4.8f);
        providerProfile.setRatingCount(12);
        providerProfile = providerProfileRepository.save(providerProfile);

        // Tạo Plain Customer (chưa có ProviderProfile)
        plainCustomer = new User();
        plainCustomer.setFullName("Khách Hàng Thường");
        plainCustomer.setEmail("customer_" + UUID.randomUUID() + "@motofix.vn");
        plainCustomer.setPhone("097" + ((System.currentTimeMillis() + 999) % 10000000));
        plainCustomer.setPasswordHash(passwordEncoder.encode("Password123@"));
        plainCustomer.setStatus("active");
        plainCustomer.getRoles().add(customerRole);
        plainCustomer = userRepository.save(plainCustomer);
        customerToken = jwtService.generateToken(plainCustomer);
    }

    // =========================================================================
    // 1. GET /api/providers/me
    // =========================================================================

    @Test
    @DisplayName("GET /api/providers/me: Provider APPROVED trả về 200 và đúng thông tin")
    void testGetMyProfile_ApprovedProvider_Success() throws Exception {
        mockMvc.perform(get("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(providerProfile.getId().toString()))
                .andExpect(jsonPath("$.businessName").value("Tiệm Sửa Xe Phát Đạt"))
                .andExpect(jsonPath("$.approvalStatus").value("APPROVED"))
                .andExpect(jsonPath("$.isActive").value(false))
                .andExpect(jsonPath("$.baseLat").value(10.7769))
                .andExpect(jsonPath("$.baseLng").value(106.7009));
    }

    @Test
    @DisplayName("GET /api/providers/me: Provider PENDING trả về 200")
    void testGetMyProfile_PendingProvider_Success() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.PENDING);
        providerProfileRepository.save(providerProfile);

        mockMvc.perform(get("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalStatus").value("PENDING"))
                .andExpect(jsonPath("$.isActive").value(false));
    }

    @Test
    @DisplayName("GET /api/providers/me: Provider REJECTED trả về 200 kèm rejectionReason")
    void testGetMyProfile_RejectedProvider_Success() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.REJECTED);
        providerProfile.setRejectionReason("Ảnh CCCD bị mờ, vui lòng chụp lại rõ nét");
        providerProfileRepository.save(providerProfile);

        mockMvc.perform(get("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalStatus").value("REJECTED"))
                .andExpect(jsonPath("$.rejectionReason").value("Ảnh CCCD bị mờ, vui lòng chụp lại rõ nét"))
                .andExpect(jsonPath("$.isActive").value(false));
    }

    @Test
    @DisplayName("GET /api/providers/me: Người dùng chưa đăng ký Provider trả về 404")
    void testGetMyProfile_UserWithoutProviderProfile_NotFound() throws Exception {
        mockMvc.perform(get("/api/providers/me")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("GET /api/providers/me: Chưa đăng nhập trả về 401 Unauthorized / 4xx")
    void testGetMyProfile_Unauthenticated_Unauthorized() throws Exception {
        assertThrows(UnauthorizedException.class, () -> providerService.getMyProfile(null));

        mockMvc.perform(get("/api/providers/me"))
                .andExpect(status().is4xxClientError());
    }

    // =========================================================================
    // 2. PUT /api/providers/me
    // =========================================================================

    @Test
    @DisplayName("PUT /api/providers/me: Cập nhật thành công khi PENDING, offline và không có booking")
    void testUpdateMyProfile_PendingOfflineNoBooking_Success() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.PENDING);
        providerProfile.setActive(false);
        providerProfileRepository.save(providerProfile);

        ProviderProfileRequest request = new ProviderProfileRequest(
                "Tiệm Sửa Xe Tiến Lên",
                "https://supabase.co/storage/id_new.jpg",
                "https://supabase.co/storage/license_new.jpg",
                10.8231f,
                106.6297f,
                7.0f
        );

        mockMvc.perform(put("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.businessName").value("Tiệm Sửa Xe Tiến Lên"))
                .andExpect(jsonPath("$.idDocumentUrl").value("https://supabase.co/storage/id_new.jpg"))
                .andExpect(jsonPath("$.approvalStatus").value("PENDING"))
                .andExpect(jsonPath("$.isActive").value(false));

        ProviderProfile updated = providerProfileRepository.findById(providerProfile.getId()).orElseThrow();
        assertEquals("Tiệm Sửa Xe Tiến Lên", updated.getBusinessName());
        assertEquals(ApprovalStatus.PENDING, updated.getApprovalStatus());
        assertFalse(updated.isActive());
    }

    @Test
    @DisplayName("PUT /api/providers/me: Cập nhật thành công khi REJECTED, chuyển về PENDING và xóa rejectionReason")
    void testUpdateMyProfile_RejectedOfflineNoBooking_Success() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.REJECTED);
        providerProfile.setRejectionReason("Cần bổ sung giấy phép");
        providerProfile.setActive(false);
        providerProfileRepository.save(providerProfile);

        ProviderProfileRequest request = new ProviderProfileRequest(
                "Tiệm Sửa Xe Phát Đạt Đã Bổ Sung",
                "https://supabase.co/storage/id_clear.jpg",
                "https://supabase.co/storage/valid_license.jpg",
                10.7769f,
                106.7009f,
                5.0f
        );

        mockMvc.perform(put("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalStatus").value("PENDING"))
                .andExpect(jsonPath("$.rejectionReason").doesNotExist())
                .andExpect(jsonPath("$.isActive").value(false));

        ProviderProfile updated = providerProfileRepository.findById(providerProfile.getId()).orElseThrow();
        assertEquals(ApprovalStatus.PENDING, updated.getApprovalStatus());
        assertNull(updated.getRejectionReason());
        assertFalse(updated.isActive());
    }

    @Test
    @DisplayName("PUT /api/providers/me: Cập nhật thành công khi APPROVED, chuyển về PENDING chờ duyệt lại")
    void testUpdateMyProfile_ApprovedOfflineNoBooking_Success() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.APPROVED);
        providerProfile.setActive(false);
        providerProfileRepository.save(providerProfile);

        ProviderProfileRequest request = new ProviderProfileRequest(
                "Tiệm Sửa Xe 24/7",
                "https://supabase.co/storage/id_doc_1.jpg",
                null,
                10.7769f,
                106.7009f,
                10.0f
        );

        mockMvc.perform(put("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.businessName").value("Tiệm Sửa Xe 24/7"))
                .andExpect(jsonPath("$.approvalStatus").value("PENDING"))
                .andExpect(jsonPath("$.isActive").value(false));

        ProviderProfile updated = providerProfileRepository.findById(providerProfile.getId()).orElseThrow();
        assertEquals(ApprovalStatus.PENDING, updated.getApprovalStatus());
        assertFalse(updated.isActive());
    }

    @Test
    @DisplayName("PUT /api/providers/me: Từ chối cập nhật khi Provider đang ONLINE (400 Bad Request)")
    void testUpdateMyProfile_WhenOnline_BadRequest() throws Exception {
        providerProfile.setActive(true);
        providerProfileRepository.save(providerProfile);

        ProviderProfileRequest request = new ProviderProfileRequest(
                "Tiệm Mới",
                "https://supabase.co/storage/id_doc_1.jpg",
                null,
                10.7769f,
                106.7009f,
                5.0f
        );

        mockMvc.perform(put("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("PUT /api/providers/me: Từ chối cập nhật khi Provider có booking đang xử lý dù đang offline (400 Bad Request)")
    void testUpdateMyProfile_WhenOffline_WithActiveBooking_BadRequest() throws Exception {
        providerProfile.setActive(false);
        providerProfileRepository.save(providerProfile);

        // Tạo 1 booking gán cho provider này ở trạng thái IN_PROGRESS
        Booking booking = new Booking();
        booking.setCustomer(plainCustomer);
        booking.setProvider(providerProfile);
        booking.setProblemDescription("Thủng lốp xe");
        booking.setLatitude(10.7769);
        booking.setLongitude(106.7009);
        booking.setStatus(BookingStatus.IN_PROGRESS);
        booking.setCreatedAt(Instant.now());
        bookingRepository.save(booking);

        ProviderProfileRequest request = new ProviderProfileRequest(
                "Tiệm Mới",
                "https://supabase.co/storage/id_doc_1.jpg",
                null,
                10.7769f,
                106.7009f,
                5.0f
        );

        mockMvc.perform(put("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("PUT /api/providers/me: Từ chối cập nhật khi vừa ONLINE vừa có booking đang xử lý (400 Bad Request)")
    void testUpdateMyProfile_WhenOnline_AndWithActiveBooking_BadRequest() throws Exception {
        providerProfile.setActive(true);
        providerProfileRepository.save(providerProfile);

        Booking booking = new Booking();
        booking.setCustomer(plainCustomer);
        booking.setProvider(providerProfile);
        booking.setProblemDescription("Chết bugi");
        booking.setLatitude(10.7769);
        booking.setLongitude(106.7009);
        booking.setStatus(BookingStatus.INSPECTING);
        booking.setCreatedAt(Instant.now());
        bookingRepository.save(booking);

        ProviderProfileRequest request = new ProviderProfileRequest(
                "Tiệm Mới",
                "https://supabase.co/storage/id_doc_1.jpg",
                null,
                10.7769f,
                106.7009f,
                5.0f
        );

        mockMvc.perform(put("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("PUT /api/providers/me: Cho phép cập nhật khi booking của provider đã COMPLETED hoặc CANCELLED")
    void testUpdateMyProfile_WhenBookingsCompletedOrCancelled_Success() throws Exception {
        providerProfile.setActive(false);
        providerProfileRepository.save(providerProfile);

        Booking completedBooking = new Booking();
        completedBooking.setCustomer(plainCustomer);
        completedBooking.setProvider(providerProfile);
        completedBooking.setProblemDescription("Thay nhớt đã xong");
        completedBooking.setLatitude(10.7769);
        completedBooking.setLongitude(106.7009);
        completedBooking.setStatus(BookingStatus.COMPLETED);
        completedBooking.setCreatedAt(Instant.now().minus(Duration.ofDays(1)));
        bookingRepository.save(completedBooking);

        Booking cancelledBooking = new Booking();
        cancelledBooking.setCustomer(plainCustomer);
        cancelledBooking.setProvider(providerProfile);
        cancelledBooking.setProblemDescription("Khách đổi ý hủy đơn");
        cancelledBooking.setLatitude(10.7769);
        cancelledBooking.setLongitude(106.7009);
        cancelledBooking.setStatus(BookingStatus.CANCELLED);
        cancelledBooking.setCreatedAt(Instant.now().minus(Duration.ofHours(2)));
        bookingRepository.save(cancelledBooking);

        ProviderProfileRequest request = new ProviderProfileRequest(
                "Tiệm Phát Đạt Hoàn Tất Đơn Cũ",
                "https://supabase.co/storage/id_doc_1.jpg",
                null,
                10.7769f,
                106.7009f,
                5.0f
        );

        mockMvc.perform(put("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.businessName").value("Tiệm Phát Đạt Hoàn Tất Đơn Cũ"))
                .andExpect(jsonPath("$.approvalStatus").value("PENDING"));
    }

    @Test
    @DisplayName("PUT /api/providers/me: Ghi đè trực tiếp trên bản ghi hiện tại, không tạo bản ghi mới (ID không đổi)")
    void testUpdateMyProfile_OverwritesExistingRecord_NoDuplicateCreated() throws Exception {
        providerProfile.setActive(false);
        providerProfileRepository.save(providerProfile);

        long countBefore = providerProfileRepository.count();
        UUID originalId = providerProfile.getId();

        ProviderProfileRequest request = new ProviderProfileRequest(
                "Tiệm Ghi Đè Bản Ghi",
                "https://supabase.co/storage/id_new.jpg",
                null,
                10.7769f,
                106.7009f,
                5.0f
        );

        mockMvc.perform(put("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(originalId.toString()));

        long countAfter = providerProfileRepository.count();
        assertEquals(countBefore, countAfter, "Số lượng bản ghi ProviderProfile không được tăng thêm");
    }

    @Test
    @DisplayName("PUT /api/providers/me: Thiếu trường bắt buộc trả về 400 Bad Request")
    void testUpdateMyProfile_MissingRequiredFields_BadRequest() throws Exception {
        providerProfile.setActive(false);
        providerProfileRepository.save(providerProfile);

        // Thiếu idDocumentUrl và baseLat, baseLng
        String invalidJson = """
                {
                    "business_name": "Tiệm Thiếu Trường",
                    "id_document_url": ""
                }
                """;

        mockMvc.perform(put("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidJson))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("PUT /api/providers/me: Chưa đăng nhập trả về 401 Unauthorized / 4xx")
    void testUpdateMyProfile_Unauthenticated_Unauthorized() throws Exception {
        ProviderProfileRequest request = new ProviderProfileRequest(
                "Tiệm Test", "https://supabase.co/id.jpg", null, 10.7f, 106.7f, 5.0f
        );

        assertThrows(UnauthorizedException.class, () -> providerService.updateMyProfile(null, request));

        mockMvc.perform(put("/api/providers/me")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().is4xxClientError());
    }

    @Test
    @DisplayName("PUT /api/providers/me: Người dùng không có ProviderProfile trả về 404 Not Found")
    void testUpdateMyProfile_UserWithoutProviderProfile_NotFound() throws Exception {
        ProviderProfileRequest request = new ProviderProfileRequest(
                "Tiệm Test", "https://supabase.co/id.jpg", null, 10.7f, 106.7f, 5.0f
        );

        mockMvc.perform(put("/api/providers/me")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isNotFound());
    }

    // =========================================================================
    // 3. PATCH /api/providers/me/active
    // =========================================================================

    @Test
    @DisplayName("PATCH /api/providers/me/active: Provider APPROVED bật online thành công")
    void testUpdateActiveStatus_ApprovedProvider_TurnOn_Success() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.APPROVED);
        providerProfile.setActive(false);
        providerProfileRepository.save(providerProfile);

        sendFreshGps(providerToken, 10.7769, 106.7009);
        ProviderActiveRequest request = new ProviderActiveRequest(true);

        mockMvc.perform(patch("/api/providers/me/active")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(true));

        ProviderProfile updated = providerProfileRepository.findById(providerProfile.getId()).orElseThrow();
        assertTrue(updated.isActive());
    }

    @Test
    @DisplayName("PATCH /api/providers/me/active: Provider APPROVED tắt online thành công")
    void testUpdateActiveStatus_ApprovedProvider_TurnOff_Success() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.APPROVED);
        providerProfile.setActive(true);
        providerProfileRepository.save(providerProfile);

        ProviderActiveRequest request = new ProviderActiveRequest(false);

        mockMvc.perform(patch("/api/providers/me/active")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(false));

        ProviderProfile updated = providerProfileRepository.findById(providerProfile.getId()).orElseThrow();
        assertFalse(updated.isActive());
    }

    @Test
    @DisplayName("PATCH /api/providers/me/active: Provider PENDING không thể bật online (400 Bad Request)")
    void testUpdateActiveStatus_PendingProvider_CannotTurnOn_BadRequest() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.PENDING);
        providerProfile.setActive(false);
        providerProfileRepository.save(providerProfile);

        ProviderActiveRequest request = new ProviderActiveRequest(true);

        mockMvc.perform(patch("/api/providers/me/active")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());

        ProviderProfile current = providerProfileRepository.findById(providerProfile.getId()).orElseThrow();
        assertFalse(current.isActive(), "Trạng thái nhận đơn phải vẫn là false");
    }

    @Test
    @DisplayName("PATCH /api/providers/me/active: Provider REJECTED không thể bật online (400 Bad Request)")
    void testUpdateActiveStatus_RejectedProvider_CannotTurnOn_BadRequest() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.REJECTED);
        providerProfile.setActive(false);
        providerProfileRepository.save(providerProfile);

        ProviderActiveRequest request = new ProviderActiveRequest(true);

        mockMvc.perform(patch("/api/providers/me/active")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());

        ProviderProfile current = providerProfileRepository.findById(providerProfile.getId()).orElseThrow();
        assertFalse(current.isActive());
    }

    @Test
    @DisplayName("PATCH /api/providers/me/active: Người dùng chưa có ProviderProfile trả về 404")
    void testUpdateActiveStatus_UserWithoutProviderProfile_NotFound() throws Exception {
        ProviderActiveRequest request = new ProviderActiveRequest(true);

        mockMvc.perform(patch("/api/providers/me/active")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("PATCH /api/providers/me/active: Không cho phép thay đổi approvalStatus qua request này")
    void testUpdateActiveStatus_CannotChangeApprovalStatusViaApi() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.PENDING);
        providerProfile.setActive(false);
        providerProfileRepository.save(providerProfile);

        // Cố tình gửi body chứa approvalStatus = APPROVED
        String maliciousPayload = """
                {
                    "isActive": true,
                    "approvalStatus": "APPROVED",
                    "approval_status": "APPROVED"
                }
                """;

        mockMvc.perform(patch("/api/providers/me/active")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(maliciousPayload))
                .andExpect(status().isBadRequest());

        ProviderProfile current = providerProfileRepository.findById(providerProfile.getId()).orElseThrow();
        assertEquals(ApprovalStatus.PENDING, current.getApprovalStatus(), "approvalStatus không được bị can thiệp");
    }

    // =========================================================================
    // 4. KIỂM THỬ TÍCH HỢP TOÀN BỘ LUỒNG NGHIỆP VỤ (End-to-End Workflow)
    // =========================================================================

    @Test
    @DisplayName("Kiểm thử tích hợp luồng nghiệp vụ 6 bước hoàn chỉnh")
    void testIntegratedBusinessFlow_FullLifecycle() throws Exception {
        // Bước 1: Provider đã duyệt (APPROVED) và đang online (is_active = true) -> không thể sửa hồ sơ
        providerProfile.setApprovalStatus(ApprovalStatus.APPROVED);
        providerProfile.setActive(true);
        providerProfileRepository.save(providerProfile);

        ProviderProfileRequest editReq = new ProviderProfileRequest(
                "Tiệm Sau Khi Sửa Đổi",
                "https://supabase.co/new_id.jpg",
                null,
                10.7769f,
                106.7009f,
                8.0f
        );

        mockMvc.perform(put("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(editReq)))
                .andExpect(status().isBadRequest());

        // Bước 2: Provider tắt online (is_active = false) nhưng vẫn có booking đang xử lý -> không thể sửa hồ sơ
        mockMvc.perform(patch("/api/providers/me/active")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ProviderActiveRequest(false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(false));

        Booking activeBooking = new Booking();
        activeBooking.setCustomer(plainCustomer);
        activeBooking.setProvider(providerProfile);
        activeBooking.setProblemDescription("Xe chết máy đang trên đường tới");
        activeBooking.setLatitude(10.7769);
        activeBooking.setLongitude(106.7009);
        activeBooking.setStatus(BookingStatus.PROVIDER_EN_ROUTE);
        activeBooking.setCreatedAt(Instant.now());
        activeBooking = bookingRepository.save(activeBooking);

        mockMvc.perform(put("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(editReq)))
                .andExpect(status().isBadRequest());

        // Bước 3: Đơn hoàn thành (COMPLETED), provider tắt online và không còn booking xử lý -> được phép sửa hồ sơ
        activeBooking.setStatus(BookingStatus.COMPLETED);
        bookingRepository.save(activeBooking);

        mockMvc.perform(put("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(editReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.businessName").value("Tiệm Sau Khi Sửa Đổi"))
                .andExpect(jsonPath("$.approvalStatus").value("PENDING"))
                .andExpect(jsonPath("$.isActive").value(false));

        // Bước 4: Sau khi sửa thành công -> trạng thái chuyển PENDING, is_active = false
        ProviderProfile refreshed = providerProfileRepository.findById(providerProfile.getId()).orElseThrow();
        assertEquals(ApprovalStatus.PENDING, refreshed.getApprovalStatus());
        assertFalse(refreshed.isActive());

        // Bước 5: Provider đang PENDING -> không thể bật online
        mockMvc.perform(patch("/api/providers/me/active")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ProviderActiveRequest(true))))
                .andExpect(status().isBadRequest());

        // Bước 6: Sau khi Admin duyệt lại (approveProvider) -> Provider có thể bật online và nhận booking mới
        providerService.approveProvider(providerProfile.getId());

        ProviderProfile approvedAgain = providerProfileRepository.findById(providerProfile.getId()).orElseThrow();
        assertEquals(ApprovalStatus.APPROVED, approvedAgain.getApprovalStatus());
        assertFalse(approvedAgain.isActive(), "Sau khi admin duyệt, thợ vẫn giữ offline (is_active = false) cho đến khi tự bật");

        // Có thể tắt/bật lại nhận đơn
        mockMvc.perform(patch("/api/providers/me/active")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ProviderActiveRequest(false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(false));

        sendFreshGps(providerToken, 10.7769, 106.7009);
        mockMvc.perform(patch("/api/providers/me/active")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ProviderActiveRequest(true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(true));
    }

    // =========================================================================
    // BE02 Test Suite
    // =========================================================================

    private void sendFreshGps(String token, double lat, double lng) throws Exception {
        String gpsJson = String.format(java.util.Locale.US,
                "{\"latitude\":%f,\"longitude\":%f,\"accuracyM\":10.0,\"recordedAt\":\"%s\"}",
                lat, lng, java.time.Instant.now().toString());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/providers/me/location")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(gpsJson))
                .andExpect(status().isOk());
    }

    private String createAdminToken() {
        Role adminRole = roleRepository.findByName("ADMIN").orElseGet(() -> {
            Role r = new Role();
            r.setName("ADMIN");
            return roleRepository.save(r);
        });
        User admin = new User();
        admin.setFullName("Admin Root");
        admin.setEmail("admin_" + UUID.randomUUID() + "@motofix.vn");
        admin.setPhone("098" + (System.currentTimeMillis() % 10000000));
        admin.setPasswordHash(passwordEncoder.encode("Password123@"));
        admin.setStatus("active");
        admin.setCurrentRole("ADMIN");
        admin.getRoles().add(adminRole);
        admin = userRepository.save(admin);
        return jwtService.generateToken(admin);
    }

    @Test
    @DisplayName("BE02: Ca duyệt sau logout -> Sau duyệt vẫn offline, không nhận offer cho đến khi tự bật")
    void testApproveAfterLogout_StaysOffline_ReceivesOfferOnlyAfterTurningOnline() throws Exception {
        // Avoid the shared seeded providers filling the nearest-100 result at Q1.
        float fixtureLat = 18.42f;
        float fixtureLng = 105.21f;
        // 1. Thợ nộp hồ sơ PENDING
        User applicant = new User();
        applicant.setFullName("Thợ Mới Nộp");
        applicant.setEmail("applicant_" + UUID.randomUUID() + "@motofix.vn");
        applicant.setPhone("093" + (System.currentTimeMillis() % 10000000));
        applicant.setPasswordHash(passwordEncoder.encode("Password123@"));
        applicant.setStatus("active");
        applicant = userRepository.save(applicant);
        String applicantToken = jwtService.generateToken(applicant);

        ProviderProfileRequest req = new ProviderProfileRequest(
                "Tiệm Cứu Hộ Mới",
                "https://supabase.co/id_new.jpg",
                null,
                "123 Lê Lợi, Quận 1, TP.HCM",
                fixtureLat,
                fixtureLng,
                5.0f
        );

        mockMvc.perform(post("/api/providers/register")
                        .header("Authorization", "Bearer " + applicantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.address").value("123 Lê Lợi, Quận 1, TP.HCM"))
                .andExpect(jsonPath("$.approvalStatus").value("PENDING"))
                .andExpect(jsonPath("$.isActive").value(false));

        ProviderProfile profile = providerProfileRepository.findByUserId(applicant.getId()).orElseThrow();

        // 2. Thợ đăng xuất
        mockMvc.perform(post("/api/auth/logout")
                        .header("X-MotoFix-CSRF", "1")
                        .header("Authorization", "Bearer " + applicantToken))
                .andExpect(status().isOk());

        // 3. Admin duyệt hồ sơ
        String adminToken = createAdminToken();
        mockMvc.perform(patch("/api/admin/providers/" + profile.getId() + "/approve")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalStatus").value("APPROVED"))
                .andExpect(jsonPath("$.isActive").value(false));

        ProviderProfile approvedProfile = providerProfileRepository.findById(profile.getId()).orElseThrow();
        assertEquals(ApprovalStatus.APPROVED, approvedProfile.getApprovalStatus());
        assertFalse(approvedProfile.isActive(), "Sau duyệt admin, hồ sơ thợ phải giữ offline");

        // 4. Khách tạo booking quanh cơ sở thợ -> thợ KHÔNG nhận được offer vì đang offline
        List<NearbyProviderView> nearbyBeforeOnline = providerProfileRepository.findNearby(fixtureLat, fixtureLng, 3000, 100);
        boolean containsTho = nearbyBeforeOnline.stream().anyMatch(n -> n.getId().equals(profile.getId()));
        assertFalse(containsTho, "Thợ chưa bật online không được quét trúng");

        // 5. Thợ đăng nhập lại và tự bật online
        applicant.setCurrentRole("PROVIDER");
        userRepository.save(applicant);
        String newProviderToken = jwtService.generateToken(applicant);

        sendFreshGps(newProviderToken, fixtureLat, fixtureLng);
        mockMvc.perform(patch("/api/providers/me/active")
                        .header("Authorization", "Bearer " + newProviderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ProviderActiveRequest(true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(true));

        // 6. Quét lại -> thợ đã online được tìm thấy
        List<NearbyProviderView> nearbyAfterOnline = providerProfileRepository.findNearby(fixtureLat, fixtureLng, 3000, 100);
        boolean containsThoAfter = nearbyAfterOnline.stream().anyMatch(n -> n.getId().equals(profile.getId()));
        assertTrue(containsThoAfter, "Thợ sau khi tự bật online phải được quét trúng");
    }

    @Test
    @DisplayName("BE02: Hai admin đồng thời xử lý cùng hồ sơ -> Chỉ 1 quyết định thành công, quyết định sau bị từ chối")
    void testTwoAdmins_ConcurrentProcessSameProfile_OnlyOneSucceeds() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.PENDING);
        providerProfile.setActive(false);
        providerProfileRepository.save(providerProfile);

        String adminToken = createAdminToken();

        // Admin 1 duyệt thành công
        mockMvc.perform(patch("/api/admin/providers/" + providerProfile.getId() + "/approve")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalStatus").value("APPROVED"));

        // Admin 2 cố gắng từ chối trên cùng hồ sơ đã duyệt -> 400 Bad Request
        mockMvc.perform(patch("/api/admin/providers/" + providerProfile.getId() + "/reject")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RejectProviderRequest("Lý do từ chối"))))
                .andExpect(status().isBadRequest());

        // Trạng thái cuối cùng vẫn là APPROVED
        ProviderProfile finalProfile = providerProfileRepository.findById(providerProfile.getId()).orElseThrow();
        assertEquals(ApprovalStatus.APPROVED, finalProfile.getApprovalStatus());
    }

    @Test
    @DisplayName("BE02: Admin từ chối với lý do rỗng -> 400 Bad Request, giữ nguyên trạng thái PENDING")
    void testAdminReject_BlankReason_BadRequest_StatusUnchanged() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.PENDING);
        providerProfile.setActive(false);
        providerProfileRepository.save(providerProfile);

        String adminToken = createAdminToken();

        // Gửi lý do rỗng
        mockMvc.perform(patch("/api/admin/providers/" + providerProfile.getId() + "/reject")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"   \"}"))
                .andExpect(status().isBadRequest());

        ProviderProfile reloaded = providerProfileRepository.findById(providerProfile.getId()).orElseThrow();
        assertEquals(ApprovalStatus.PENDING, reloaded.getApprovalStatus());
    }

    @Test
    @DisplayName("BE02: Thợ đang có đơn hàng, đổi địa chỉ cơ sở -> 400 Bad Request, địa chỉ cũ giữ nguyên")
    void testUpdateFacilityAddress_BlockedWhenActiveBooking_KeepsOldAddress() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.APPROVED);
        providerProfile.setActive(false);
        providerProfile.setAddress("Cơ sở cũ Q1");
        providerProfile.setBaseLat(10.7769f);
        providerProfile.setBaseLng(106.7009f);
        providerProfile = providerProfileRepository.save(providerProfile);

        Booking activeBooking = new Booking();
        activeBooking.setCustomer(plainCustomer);
        activeBooking.setProvider(providerProfile);
        activeBooking.setStatus(BookingStatus.IN_PROGRESS);
        activeBooking.setProblemDescription("Xe đang sửa");
        activeBooking.setLatitude(10.7769);
        activeBooking.setLongitude(106.7009);
        bookingRepository.save(activeBooking);

        ProviderProfileRequest editReq = new ProviderProfileRequest(
                "Tiệm Đổi Địa Chỉ",
                "https://supabase.co/id.jpg",
                null,
                "Cơ sở mới Thủ Đức",
                10.8500f,
                106.7700f,
                5.0f
        );

        mockMvc.perform(put("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(editReq)))
                .andExpect(status().isBadRequest());

        ProviderProfile reloaded = providerProfileRepository.findById(providerProfile.getId()).orElseThrow();
        assertEquals("Cơ sở cũ Q1", reloaded.getAddress());
        assertEquals(10.7769f, reloaded.getBaseLat());
        assertEquals(106.7009f, reloaded.getBaseLng());
    }

    @Test
    @DisplayName("BE02: Tắt online trong khi có việc -> Đơn đang làm giữ nguyên, hết hạn các offer chưa chọn")
    void testTurnOffline_AllowedWhileWorking_KeepsCurrentBooking_ExpiresWaitingOffers() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.APPROVED);
        providerProfile.setActive(true);
        providerProfileRepository.save(providerProfile);

        // 1. Đơn được giao đang thực hiện (INSPECTING)
        Booking assignedBooking = new Booking();
        assignedBooking.setCustomer(plainCustomer);
        assignedBooking.setProvider(providerProfile);
        assignedBooking.setStatus(BookingStatus.INSPECTING);
        assignedBooking.setProblemDescription("Khám xe");
        assignedBooking.setLatitude(10.7769);
        assignedBooking.setLongitude(106.7009);
        assignedBooking = bookingRepository.save(assignedBooking);

        // 2. Khách khác có đơn SEARCHING và thợ đã gửi offer ACCEPTED
        User otherCustomer = new User();
        otherCustomer.setFullName("Khách Khác");
        otherCustomer.setEmail("other_cust_" + UUID.randomUUID() + "@motofix.vn");
        otherCustomer.setPhone("094" + (System.currentTimeMillis() % 10000000));
        otherCustomer.setPasswordHash(passwordEncoder.encode("Password123@"));
        otherCustomer.setStatus("active");
        otherCustomer = userRepository.save(otherCustomer);

        Booking searchingBooking = new Booking();
        searchingBooking.setCustomer(otherCustomer);
        searchingBooking.setStatus(BookingStatus.SEARCHING);
        searchingBooking.setProblemDescription("Chờ thợ");
        searchingBooking.setLatitude(10.7769);
        searchingBooking.setLongitude(106.7009);
        searchingBooking = bookingRepository.save(searchingBooking);

        BookingOffer offer = new BookingOffer();
        offer.setBooking(searchingBooking);
        offer.setProvider(providerProfile);
        offer.setStatus(OfferStatus.ACCEPTED);
        offer.setExpiresAt(Instant.now().plus(Duration.ofMinutes(10)));
        offer = bookingOfferRepository.save(offer);

        // 3. Thợ tắt online
        mockMvc.perform(patch("/api/providers/me/active")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ProviderActiveRequest(false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(false));

        // 4. Đơn đang làm giữ nguyên
        Booking reloadedAssigned = bookingRepository.findById(assignedBooking.getId()).orElseThrow();
        assertEquals(BookingStatus.INSPECTING, reloadedAssigned.getStatus());

        // 5. Offer chưa chọn chuyển sang EXPIRED
        BookingOffer reloadedOffer = bookingOfferRepository.findById(offer.getId()).orElseThrow();
        assertEquals(OfferStatus.EXPIRED, reloadedOffer.getStatus());
    }

    @Test
    @DisplayName("BE02: Điểm không gian sau đổi cơ sở -> Quét đúng cơ sở mới, không trúng ở cơ sở cũ")
    void testSpatialSearch_AfterChangingFacilityLocation() throws Exception {
        // Thợ ban đầu ở Q1: 10.7769, 106.7009, bán kính 5km
        providerProfile.setApprovalStatus(ApprovalStatus.APPROVED);
        providerProfile.setActive(false);
        providerProfile.setBaseLat(10.7769f);
        providerProfile.setBaseLng(106.7009f);
        providerProfile.setServiceRadiusKm(5.0f);
        providerProfile.setAddress("Cơ sở Quận 1");
        providerProfileRepository.save(providerProfile);

        // Thợ offline, hết đơn -> đổi cơ sở sang Thủ Đức (10.8500, 106.7700), cách Q1 khoảng 12km
        ProviderProfileRequest editReq = new ProviderProfileRequest(
                "Tiệm Cứu Hộ Thủ Đức",
                "https://supabase.co/id_doc.jpg",
                null,
                "Số 1 Võ Văn Ngân, TP. Thủ Đức",
                10.8500f,
                106.7700f,
                5.0f
        );

        mockMvc.perform(put("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(editReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.address").value("Số 1 Võ Văn Ngân, TP. Thủ Đức"))
                .andExpect(jsonPath("$.approvalStatus").value("PENDING"))
                .andExpect(jsonPath("$.isActive").value(false));

        // Admin duyệt lại
        String adminToken = createAdminToken();
        mockMvc.perform(patch("/api/admin/providers/" + providerProfile.getId() + "/approve")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());

        // Thợ gửi GPS mới và bật online
        sendFreshGps(providerToken, 10.8510, 106.7710);
        mockMvc.perform(patch("/api/providers/me/active")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ProviderActiveRequest(true))))
                .andExpect(status().isOk());

        // Quét quanh Thủ Đức (10.8510, 106.7710 - cách 150m) -> Tìm thấy thợ
        List<NearbyProviderView> nearbyThuDuc = providerProfileRepository.findNearby(10.8510, 106.7710, 5000, 10);
        assertTrue(nearbyThuDuc.stream().anyMatch(n -> n.getId().equals(providerProfile.getId())),
                "Phải quét trúng thợ quanh vị trí cơ sở mới");

        // Quét quanh Q1 (10.7769, 106.7009 - cách 12km > bán kính 5km) -> KHÔNG tìm thấy thợ
        List<NearbyProviderView> nearbyQ1 = providerProfileRepository.findNearby(10.7769, 106.7009, 5000, 10);
        assertFalse(nearbyQ1.stream().anyMatch(n -> n.getId().equals(providerProfile.getId())),
                "Không được quét trúng thợ ở vị trí cơ sở cũ ngoài bán kính");
    }

    @Test
    @DisplayName("BE02: Khách xem hồ sơ thợ công khai -> Không lộ giấy tờ tùy thân và giấy phép")
    void testGetPublicProfile_CustomerCannotSeeVerificationDocuments() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.APPROVED);
        providerProfile.setBusinessName("Tiệm Xe Uy Tín");
        providerProfile.setAddress("456 Nguyễn Trãi, Quận 5");
        providerProfile.setIdDocumentUrl("https://supabase.co/secret_id.jpg");
        providerProfile.setBusinessLicenseUrl("https://supabase.co/secret_license.jpg");
        providerProfileRepository.save(providerProfile);

        mockMvc.perform(get("/api/providers/" + providerProfile.getId())
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(providerProfile.getId().toString()))
                .andExpect(jsonPath("$.businessName").value("Tiệm Xe Uy Tín"))
                .andExpect(jsonPath("$.address").value("456 Nguyễn Trãi, Quận 5"))
                .andExpect(jsonPath("$.idDocumentUrl").doesNotExist())
                .andExpect(jsonPath("$.businessLicenseUrl").doesNotExist())
                .andExpect(jsonPath("$.rejectionReason").doesNotExist());
    }

    @Test
    @DisplayName("BE02: Khách xem hồ sơ thợ chưa duyệt (PENDING) -> 404 Not Found")
    void testGetPublicProfile_UnapprovedProvider_Returns404() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.PENDING);
        providerProfileRepository.save(providerProfile);

        mockMvc.perform(get("/api/providers/" + providerProfile.getId())
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("BE02: Sửa hồ sơ cá nhân người dùng (PUT /api/users/me) không làm mất trạng thái duyệt của thợ")
    void testUpdateUserProfile_PreservesProviderApprovalStatus() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.APPROVED);
        providerProfile.setActive(false);
        providerProfileRepository.save(providerProfile);

        UpdateUserProfileRequest updateReq = new UpdateUserProfileRequest(
                "Tên Mới Sau Khi Đổi",
                "0987654321",
                "FEMALE",
                "https://supabase.co/avatar_new.jpg"
        );

        mockMvc.perform(put("/api/users/me")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fullName").value("Tên Mới Sau Khi Đổi"));

        ProviderProfile reloaded = providerProfileRepository.findById(providerProfile.getId()).orElseThrow();
        assertEquals(ApprovalStatus.APPROVED, reloaded.getApprovalStatus(),
                "Cập nhật hồ sơ cá nhân không được làm mất trạng thái APPROVED của thợ");
    }

    @Test
    @DisplayName("BE02: Dữ liệu cũ thiếu địa chỉ (address = null) vẫn đọc được bình thường")
    void testLegacyData_NullAddress_ReadsSuccessfully() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.APPROVED);
        providerProfile.setAddress(null);
        providerProfileRepository.save(providerProfile);

        // 1. Thợ đọc hồ sơ của mình
        mockMvc.perform(get("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.address").doesNotExist());

        // 2. Khách đọc hồ sơ công khai
        mockMvc.perform(get("/api/providers/" + providerProfile.getId())
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.businessName").value("Tiệm Sửa Xe Phát Đạt"))
                .andExpect(jsonPath("$.address").doesNotExist());
    }

    @Test
    @DisplayName("Security: POST /api/providers/documents kiểm tra auth, MIME và magic bytes")
    void testUploadProviderDocument_ValidationAndAuth() throws Exception {
        MockMultipartFile fakePng = new MockMultipartFile(
                "file",
                "fake.png",
                "image/png",
                "NOT_A_VALID_PNG_HEADER".getBytes()
        );
        mockMvc.perform(multipart("/api/providers/documents").file(fakePng))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(multipart("/api/providers/documents")
                        .file(fakePng)
                        .header("Authorization", "Bearer " + providerToken))
                .andExpect(status().isBadRequest());

        MockMultipartFile invalidMime = new MockMultipartFile(
                "file",
                "doc.pdf",
                "application/pdf",
                "%PDF-1.4".getBytes()
        );
        mockMvc.perform(multipart("/api/providers/documents")
                        .file(invalidMime)
                        .header("Authorization", "Bearer " + providerToken))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Security: Chống IDOR đường dẫn giấy tờ & phân quyền signed-url (401/403/400/404)")
    void testPrivateDocIdorAndSignedUrlAuthorization() throws Exception {
        providerProfile.setApprovalStatus(ApprovalStatus.PENDING);
        providerProfile.setActive(false);
        providerProfile.setIdDocumentUrl("https://legacy.example/public.jpg");
        providerProfile.setBusinessLicenseUrl(null);
        providerProfileRepository.save(providerProfile);

        // Chặn IDOR: dùng path thuộc userId khác -> 403
        ProviderProfileRequest idorReq = new ProviderProfileRequest(
                "Tiệm IDOR",
                "provider-documents/" + UUID.randomUUID() + "/other.png",
                null,
                "123 Lê Lợi, Q1",
                10.7769f,
                106.7009f,
                5.0f
        );
        mockMvc.perform(put("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(idorReq)))
                .andExpect(status().isForbidden());

        // Chặn lưu Signed URL có thời hạn vào DB -> 400
        ProviderProfileRequest signedUrlReq = new ProviderProfileRequest(
                "Tiệm Signed URL",
                "https://xyz.supabase.co/storage/v1/object/sign/provider-documents/a.png?token=abc",
                null,
                "123 Lê Lợi, Q1",
                10.7769f,
                106.7009f,
                5.0f
        );
        mockMvc.perform(put("/api/providers/me")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(signedUrlReq)))
                .andExpect(status().isBadRequest());

        // Owner signed-url endpoint: 401 unauth, 400 non-private path, 404 missing optional doc, 400 invalid docType
        mockMvc.perform(get("/api/providers/me/documents/id-document/signed-url"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/providers/me/documents/id-document/signed-url")
                        .header("Authorization", "Bearer " + providerToken))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/providers/me/documents/business-license/signed-url")
                        .header("Authorization", "Bearer " + providerToken))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/providers/me/documents/unknown/signed-url")
                        .header("Authorization", "Bearer " + providerToken))
                .andExpect(status().isBadRequest());

        // Admin signed-url endpoint: 401 unauth, 403 customer/provider, 400 non-private doc
        String adminToken = createAdminToken();
        mockMvc.perform(get("/api/admin/providers/" + providerProfile.getId() + "/documents/id-document/signed-url"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/admin/providers/" + providerProfile.getId() + "/documents/id-document/signed-url")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/admin/providers/" + providerProfile.getId() + "/documents/id-document/signed-url")
                        .header("Authorization", "Bearer " + providerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/admin/providers/" + providerProfile.getId() + "/documents/id-document/signed-url")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Admin Reject: Cho phép đúng 500 ký tự, từ chối 501 ký tự và chuỗi rỗng")
    void testRejectProvider_500CharsAllowed_Over500Rejected() throws Exception {
        String adminToken = createAdminToken();
        providerProfile.setApprovalStatus(ApprovalStatus.PENDING);
        providerProfileRepository.save(providerProfile);

        String reason501 = "a".repeat(501);
        mockMvc.perform(patch("/api/admin/providers/" + providerProfile.getId() + "/reject")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RejectProviderRequest(reason501))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(patch("/api/admin/providers/" + providerProfile.getId() + "/reject")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RejectProviderRequest("   "))))
                .andExpect(status().isBadRequest());

        String reason500 = "x".repeat(500);
        mockMvc.perform(patch("/api/admin/providers/" + providerProfile.getId() + "/reject")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RejectProviderRequest(reason500))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalStatus").value("REJECTED"))
                .andExpect(jsonPath("$.rejectionReason").value(reason500));

        entityManager.flush();
        entityManager.clear();
        ProviderProfile reloaded = providerProfileRepository.findById(providerProfile.getId()).orElseThrow();
        assertEquals(500, reloaded.getRejectionReason().length());
    }

    @Test
    @DisplayName("Admin Pending Sort & VIA_DTO: Sắp xếp updatedAt DESC, id DESC mới nhất lên đầu")
    void testAdminPendingProviders_SortedNewestFirst_ViaDtoShape() throws Exception {
        String adminToken = createAdminToken();
        Role providerRole = roleRepository.findByName("PROVIDER").orElseThrow();

        User olderUser = new User();
        olderUser.setFullName("Older Pending");
        olderUser.setEmail("older_pend_" + UUID.randomUUID() + "@motofix.vn");
        olderUser.setPhone("096" + (System.currentTimeMillis() % 10000000));
        olderUser.setPasswordHash(passwordEncoder.encode("Password123@"));
        olderUser.setStatus("active");
        olderUser.getRoles().add(providerRole);
        olderUser = userRepository.save(olderUser);

        ProviderProfile older = new ProviderProfile();
        older.setUser(olderUser);
        older.setBusinessName("Older Sort Pending");
        older.setIdDocumentUrl("provider-documents/" + olderUser.getId() + "/a.png");
        older.setAddress("Addr 1");
        older.setBaseLat(10.77f);
        older.setBaseLng(106.70f);
        older.setServiceRadiusKm(5.0f);
        older.setApprovalStatus(ApprovalStatus.PENDING);
        older.setActive(false);
        older = providerProfileRepository.save(older);

        User newerUser = new User();
        newerUser.setFullName("Newer Pending");
        newerUser.setEmail("newer_pend_" + UUID.randomUUID() + "@motofix.vn");
        newerUser.setPhone("097" + ((System.currentTimeMillis() + 1) % 10000000));
        newerUser.setPasswordHash(passwordEncoder.encode("Password123@"));
        newerUser.setStatus("active");
        newerUser.getRoles().add(providerRole);
        newerUser = userRepository.save(newerUser);

        ProviderProfile newer = new ProviderProfile();
        newer.setUser(newerUser);
        newer.setBusinessName("Newer Sort Pending");
        newer.setIdDocumentUrl("provider-documents/" + newerUser.getId() + "/b.png");
        newer.setAddress("Addr 2");
        newer.setBaseLat(10.78f);
        newer.setBaseLng(106.71f);
        newer.setServiceRadiusKm(5.0f);
        newer.setApprovalStatus(ApprovalStatus.PENDING);
        newer.setActive(false);
        newer = providerProfileRepository.save(newer);

        entityManager.flush();
        Instant futureBase = Instant.now().plus(Duration.ofDays(3650));
        entityManager.createQuery("UPDATE ProviderProfile p SET p.updatedAt = :ts WHERE p.id = :id")
                .setParameter("ts", futureBase)
                .setParameter("id", older.getId())
                .executeUpdate();
        entityManager.createQuery("UPDATE ProviderProfile p SET p.updatedAt = :ts WHERE p.id = :id")
                .setParameter("ts", futureBase.plus(Duration.ofMinutes(5)))
                .setParameter("id", newer.getId())
                .executeUpdate();
        entityManager.flush();
        entityManager.clear();

        mockMvc.perform(get("/api/admin/providers/pending")
                        .param("page", "0")
                        .param("size", "10")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(newer.getId().toString()))
                .andExpect(jsonPath("$.content[1].id").value(older.getId().toString()))
                .andExpect(jsonPath("$.page.number").value(0))
                .andExpect(jsonPath("$.page.size").value(10))
                .andExpect(jsonPath("$.page.totalElements").isNumber());
    }

    @Test
    @DisplayName("WebSocket: Bean wsHeartbeatTaskScheduler được đăng ký đúng")
    void testWebSocketHeartbeatSchedulerConfigured() {
        assertTrue(webApplicationContext.containsBean("wsHeartbeatTaskScheduler"));
        Object bean = webApplicationContext.getBean("wsHeartbeatTaskScheduler");
        assertInstanceOf(ThreadPoolTaskScheduler.class, bean);
    }
}

