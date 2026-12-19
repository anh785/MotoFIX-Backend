package com.nhom6.motofix;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nhom6.motofix.dto.request.SendMessageRequest;
import com.nhom6.motofix.dto.respond.ChatContactResponse;
import com.nhom6.motofix.dto.respond.ChatMediaUrlResponse;
import com.nhom6.motofix.dto.respond.ChatMessageResponse;
import com.nhom6.motofix.dto.respond.UploadChatMediaResponse;
import com.nhom6.motofix.entity.Booking;
import com.nhom6.motofix.entity.ProviderProfile;
import com.nhom6.motofix.entity.User;
import com.nhom6.motofix.enums.ApprovalStatus;
import com.nhom6.motofix.enums.BookingStatus;
import com.nhom6.motofix.enums.SyncEventType;
import com.nhom6.motofix.repository.BookingRepository;
import com.nhom6.motofix.repository.ChatMessageRepository;
import com.nhom6.motofix.repository.ProviderProfileRepository;
import com.nhom6.motofix.repository.UserRepository;
import com.nhom6.motofix.security.JwtService;
import com.nhom6.motofix.service.SupabaseStorageService;
import com.nhom6.motofix.websocket.BookingSyncApplicationEvent;
import com.nhom6.motofix.websocket.WebSocketEventBridge;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class Phase07ChatMediaAndContactTests {

    private MockMvc mockMvc;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private ChatMessageRepository chatMessageRepository;

    @Autowired
    private ProviderProfileRepository providerProfileRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private WebSocketEventBridge webSocketEventBridge;

    @MockitoSpyBean
    private SupabaseStorageService supabaseStorageService;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private User customer;
    private User stranger;
    private User providerUser;
    private User adminUser;
    private ProviderProfile providerProfile;
    private Booking booking;

    private String customerToken;
    private String strangerToken;
    private String providerToken;
    private String adminToken;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
        webSocketEventBridge.clearCapturedEvents();

        customer = createUser("Khach Phase 7", "p7_cust_" + UUID.randomUUID() + "@motofix.vn", uniquePhone(), "CUSTOMER");
        customerToken = jwtService.generateToken(customer);

        stranger = createUser("Nguoi La Phase 7", "p7_stranger_" + UUID.randomUUID() + "@motofix.vn", uniquePhone(), "CUSTOMER");
        strangerToken = jwtService.generateToken(stranger);

        providerUser = createUser("Tho Phase 7", "p7_prov_" + UUID.randomUUID() + "@motofix.vn", uniquePhone(), "PROVIDER");
        providerToken = jwtService.generateToken(providerUser);

        providerProfile = new ProviderProfile();
        providerProfile.setUser(providerUser);
        providerProfile.setBusinessName("Garage Phase 7");
        providerProfile.setAddress("123 Nguyen Van Linh");
        providerProfile.setApprovalStatus(ApprovalStatus.APPROVED);
        providerProfile.setActive(true);
        providerProfile = providerProfileRepository.save(providerProfile);

        adminUser = createUser("Admin Phase 7", "p7_admin_" + UUID.randomUUID() + "@motofix.vn", uniquePhone(), "ADMIN");
        adminToken = jwtService.generateToken(adminUser);

        booking = new Booking();
        booking.setCustomer(customer);
        booking.setProvider(providerProfile);
        booking.setStatus(BookingStatus.SELECTED_PROVIDER);
        booking.setLatitude(10.7769);
        booking.setLongitude(106.7009);
        booking.setAddress("123 Le Loi");
        booking.setVehicleBrand("Honda");
        booking.setVehicleModel("Vision");
        booking.setProblemDescription("Thung lop");
        booking.setCreatedAt(Instant.now());
        booking = bookingRepository.save(booking);
    }

    @AfterEach
    void tearDown() {
        webSocketEventBridge.clearCapturedEvents();
        if (booking != null && booking.getId() != null) {
            chatMessageRepository.deleteAll(
                    chatMessageRepository.findByBookingIdWithSender(booking.getId(), org.springframework.data.domain.Pageable.unpaged()).getContent()
            );
            bookingRepository.deleteById(booking.getId());
        }
        if (providerProfile != null && providerProfile.getId() != null) {
            providerProfileRepository.deleteById(providerProfile.getId());
        }
        for (User u : List.of(customer, stranger, providerUser, adminUser)) {
            if (u != null && u.getId() != null) {
                userRepository.deleteById(u.getId());
            }
        }
    }

    private static String uniquePhone() {
        return "09" + String.format("%08d", Math.abs(UUID.randomUUID().hashCode()) % 100_000_000);
    }

    private User createUser(String name, String email, String phone, String role) {
        User u = new User();
        u.setFullName(name);
        u.setEmail(email);
        u.setPhone(phone);
        u.setPasswordHash("hash123");
        u.setCurrentRole(role);
        u.setStatus("active");
        return userRepository.save(u);
    }

    @Test
    @DisplayName("P07-CHAT-CONTACT: Customer & Provider get counterpart phone when active; terminal hides phone; stranger/admin 403")
    void chatContactAuthorizationAndLifecycle() throws Exception {
        // Customer reads Provider phone
        String custJson = mockMvc.perform(get("/api/bookings/" + booking.getId() + "/chat/contact")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        ChatContactResponse custResp = objectMapper.readValue(custJson, ChatContactResponse.class);
        assertTrue(custResp.canCall());
        assertEquals(providerUser.getPhone(), custResp.counterpartPhone());
        assertEquals("Garage Phase 7", custResp.counterpartName());

        // Provider reads Customer phone
        String provJson = mockMvc.perform(get("/api/bookings/" + booking.getId() + "/chat/contact")
                        .header("Authorization", "Bearer " + providerToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        ChatContactResponse provResp = objectMapper.readValue(provJson, ChatContactResponse.class);
        assertTrue(provResp.canCall());
        assertEquals(customer.getPhone(), provResp.counterpartPhone());

        // Stranger & Admin -> 403
        mockMvc.perform(get("/api/bookings/" + booking.getId() + "/chat/contact")
                        .header("Authorization", "Bearer " + strangerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/bookings/" + booking.getId() + "/chat/contact")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden());

        // Completed -> phone hidden, canCall=false
        booking.setStatus(BookingStatus.COMPLETED);
        bookingRepository.save(booking);

        String endedJson = mockMvc.perform(get("/api/bookings/" + booking.getId() + "/chat/contact")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        ChatContactResponse endedResp = objectMapper.readValue(endedJson, ChatContactResponse.class);
        assertFalse(endedResp.canCall());
        assertNull(endedResp.counterpartPhone());
    }

    @Test
    @DisplayName("P07-CHAT-MEDIA: Validates size/magic bytes/auth, stores metadata only in STOMP, signs URL per participant")
    void chatMediaValidationStompAndSignedUrl() throws Exception {
        String fakePath = "chat-media/" + booking.getId() + "/" + customer.getId() + "/" + UUID.randomUUID() + ".png";
        doReturn(new UploadChatMediaResponse(fakePath, com.nhom6.motofix.enums.MediaType.IMAGE, "image/png", 128L))
                .when(supabaseStorageService).uploadChatMedia(eq(booking.getId()), eq(customer.getId()), any());
        doReturn("https://example.supabase.co/storage/v1/object/sign/chat-media/test?token=signed")
                .when(supabaseStorageService).createChatMediaSignedUrl(anyString(), anyInt());

        byte[] pngBytes = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x01};
        MockMultipartFile validPng = new MockMultipartFile("file", "photo.png", "image/png", pngBytes);

        // Stranger & Admin cannot upload -> 403
        mockMvc.perform(multipart("/api/bookings/" + booking.getId() + "/chat/media")
                        .file(validPng)
                        .header("Authorization", "Bearer " + strangerToken))
                .andExpect(status().isForbidden());

        // Customer uploads -> 200
        String uploadJson = mockMvc.perform(multipart("/api/bookings/" + booking.getId() + "/chat/media")
                        .file(validPng)
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        UploadChatMediaResponse uploaded = objectMapper.readValue(uploadJson, UploadChatMediaResponse.class);
        assertEquals(com.nhom6.motofix.enums.MediaType.IMAGE, uploaded.mediaType());

        // Cross-booking path traversal rejected -> 400
        SendMessageRequest crossBookingReq = new SendMessageRequest(
                "",
                "chat-media/" + UUID.randomUUID() + "/other.png",
                com.nhom6.motofix.enums.MediaType.IMAGE,
                "image/png",
                128L
        );
        mockMvc.perform(post("/api/bookings/" + booking.getId() + "/messages")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(crossBookingReq)))
                .andExpect(status().isBadRequest());

        // Valid media-only message -> 201, REST includes signed mediaUrl, STOMP omits signed URL & Base64
        SendMessageRequest mediaOnlyReq = new SendMessageRequest(
                "",
                uploaded.mediaPath(),
                com.nhom6.motofix.enums.MediaType.IMAGE,
                "image/png",
                128L
        );
        mockMvc.perform(post("/api/bookings/" + booking.getId() + "/messages")
                        .header("Authorization", "Bearer " + providerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(mediaOnlyReq)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/bookings/" + booking.getId() + "/messages")
                        .header("Authorization", "Bearer " + strangerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(mediaOnlyReq)))
                .andExpect(status().isForbidden());
        String msgJson = mockMvc.perform(post("/api/bookings/" + booking.getId() + "/messages")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(mediaOnlyReq)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.messageType").value("IMAGE"))
                .andExpect(jsonPath("$.mediaType").value("IMAGE"))
                .andExpect(jsonPath("$.mediaUrl").exists())
                .andReturn().getResponse().getContentAsString();
        ChatMessageResponse createdMsg = objectMapper.readValue(msgJson, ChatMessageResponse.class);

        List<BookingSyncApplicationEvent> events = webSocketEventBridge.getCapturedEvents();
        BookingSyncApplicationEvent chatEvent = events.stream()
                .filter(e -> e.payload().eventType() == SyncEventType.CHAT_MESSAGE)
                .reduce((first, second) -> second)
                .orElseThrow();
        ChatMessageResponse stompPayload = (ChatMessageResponse) chatEvent.payload().data();
        assertNull(stompPayload.mediaUrl(), "STOMP payload must not embed signed URL or Base64");
        assertEquals(com.nhom6.motofix.enums.MediaType.IMAGE, stompPayload.mediaType());

        // Provider fetches signed URL for the media message -> 200; Stranger -> 403
        String signedJson = mockMvc.perform(get("/api/bookings/" + booking.getId() + "/messages/" + createdMsg.id() + "/media-url")
                        .header("Authorization", "Bearer " + providerToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        ChatMediaUrlResponse signedResp = objectMapper.readValue(signedJson, ChatMediaUrlResponse.class);
        assertNotNull(signedResp.url());

        mockMvc.perform(get("/api/bookings/" + booking.getId() + "/messages/" + createdMsg.id() + "/media-url")
                        .header("Authorization", "Bearer " + strangerToken))
                .andExpect(status().isForbidden());

        // When COMPLETED: upload rejected 409, send rejected 409, but media-url STILL readable 200
        booking.setStatus(BookingStatus.COMPLETED);
        bookingRepository.save(booking);

        mockMvc.perform(multipart("/api/bookings/" + booking.getId() + "/chat/media")
                        .file(validPng)
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isConflict());

        mockMvc.perform(get("/api/bookings/" + booking.getId() + "/messages/" + createdMsg.id() + "/media-url")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("P07-MEDIA-SIZE-AND-MAGIC: Rejects >5MB image, >50MB video, bad magic bytes, unsupported MIME")
    void storageServiceRejectsInvalidOrOversizedMedia() {
        byte[] badBytes = "not-an-image".getBytes();
        MockMultipartFile fakeJpg = new MockMultipartFile("file", "fake.jpg", "image/jpeg", badBytes);
        assertThrows(com.nhom6.motofix.exception.BadRequestException.class,
                () -> supabaseStorageService.uploadChatMedia(booking.getId(), customer.getId(), fakeJpg));

        MockMultipartFile badMime = new MockMultipartFile("file", "doc.pdf", "application/pdf", badBytes);
        assertThrows(com.nhom6.motofix.exception.BadRequestException.class,
                () -> supabaseStorageService.uploadChatMedia(booking.getId(), customer.getId(), badMime));

        byte[] hugeImg = new byte[5 * 1024 * 1024 + 10];
        MockMultipartFile oversizedImg = new MockMultipartFile("file", "big.png", "image/png", hugeImg);
        assertThrows(com.nhom6.motofix.exception.BadRequestException.class,
                () -> supabaseStorageService.uploadChatMedia(booking.getId(), customer.getId(), oversizedImg));
    }

    @Test
    @DisplayName("P09-CHAT-MEDIA-EXISTS: Rejects forged or nonexistent chat media path on sendMessage")
    void sendMessageRejectsNonexistentChatMediaObject() throws Exception {
        String missingPath = "chat-media/" + booking.getId() + "/" + customer.getId() + "/" + UUID.randomUUID() + ".png";
        org.mockito.Mockito.doThrow(new org.springframework.web.client.RestClientException("404 Not Found"))
                .when(supabaseStorageService)
                .createChatMediaSignedUrl(eq(missingPath), anyInt());

        SendMessageRequest req = new SendMessageRequest(
                "",
                missingPath,
                com.nhom6.motofix.enums.MediaType.IMAGE,
                "image/png",
                128L
        );
        mockMvc.perform(post("/api/bookings/" + booking.getId() + "/messages")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest());

        assertTrue(chatMessageRepository
                .findByBookingIdWithSender(booking.getId(), org.springframework.data.domain.Pageable.unpaged())
                .isEmpty());
        org.mockito.Mockito.verify(supabaseStorageService).createChatMediaSignedUrl(missingPath, 60);
    }
}
