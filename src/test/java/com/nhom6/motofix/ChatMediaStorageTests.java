package com.nhom6.motofix;

import com.nhom6.motofix.dto.respond.UploadChatMediaResponse;
import com.nhom6.motofix.enums.MediaType;
import com.nhom6.motofix.exception.BadRequestException;
import com.nhom6.motofix.service.SupabaseStorageService;
import java.io.IOException;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.multipart.MultipartFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ChatMediaStorageTests {
    private static final String STORAGE_URL = "http://storage.test";
    private static final String BUCKET = "chat-media";
    private final UUID bookingId = UUID.randomUUID();
    private final UUID uploaderId = UUID.randomUUID();
    private SupabaseStorageService storage;
    private MockRestServiceServer server;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        storage = new SupabaseStorageService();
        ReflectionTestUtils.setField(storage, "restClient", builder.build());
        ReflectionTestUtils.setField(storage, "supabaseUrl", STORAGE_URL);
        ReflectionTestUtils.setField(storage, "supabaseKey", "fixture");
        ReflectionTestUtils.setField(storage, "chatMediaBucket", BUCKET);
    }

    @Test
    void uploadsPngUnderTheBookingAndUploaderThenChecksExistence() throws IOException {
        byte[] png = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        String prefix = BUCKET + "/" + bookingId + "/" + uploaderId + "/";
        server.expect(requestTo(org.hamcrest.Matchers.startsWith(STORAGE_URL + "/storage/v1/object/" + prefix)))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess());

        UploadChatMediaResponse metadata = storage.uploadChatMedia(bookingId, uploaderId,
                new MockMultipartFile("file", "sample.png", "image/png", png));
        assertTrue(metadata.mediaPath().startsWith(prefix));
        assertTrue(metadata.mediaPath().endsWith(".png"));
        assertEquals(png.length, metadata.fileSizeBytes());
        assertEquals(MediaType.IMAGE, metadata.mediaType());
        server.verify();

        server.reset();
        server.expect(requestTo(STORAGE_URL + "/storage/v1/object/sign/" + metadata.mediaPath()))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"signedURL\":\"/object/sign/sample\"}",
                        org.springframework.http.MediaType.APPLICATION_JSON));
        storage.assertChatMediaExistsForSender(bookingId, uploaderId, metadata.mediaPath(), MediaType.IMAGE);
        server.verify();
    }

    @Test
    void rejectsMissingObjectAfterCallingStorage() {
        String path = BUCKET + "/" + bookingId + "/" + uploaderId + "/" + UUID.randomUUID() + ".png";
        server.expect(requestTo(STORAGE_URL + "/storage/v1/object/sign/" + path))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withResourceNotFound());

        assertThrows(BadRequestException.class,
                () -> storage.assertChatMediaExistsForSender(bookingId, uploaderId, path, MediaType.IMAGE));
        server.verify();
    }

    @Test
    void rejectsDifferentBookingOrUploaderBeforeCallingStorage() {
        String path = BUCKET + "/" + bookingId + "/" + uploaderId + "/" + UUID.randomUUID() + ".png";
        assertThrows(BadRequestException.class,
                () -> storage.assertChatMediaExistsForSender(UUID.randomUUID(), uploaderId, path, MediaType.IMAGE));
        assertThrows(BadRequestException.class,
                () -> storage.assertChatMediaExistsForSender(bookingId, UUID.randomUUID(), path, MediaType.IMAGE));
        assertThrows(BadRequestException.class,
                () -> storage.assertChatMediaExistsForSender(bookingId, uploaderId, path, MediaType.VIDEO));
        server.verify();
    }

    @Test
    void rejectsVideoAboveFiftyMiBBeforeUploading() {
        MultipartFile video = mock(MultipartFile.class);
        when(video.getOriginalFilename()).thenReturn("sample.mp4");
        when(video.getContentType()).thenReturn("video/mp4");
        when(video.getSize()).thenReturn(50L * 1024 * 1024 + 1);

        assertThrows(BadRequestException.class, () -> storage.uploadChatMedia(bookingId, uploaderId, video));
        server.verify();
    }

    @Test
    void uploadsWebmWithTheExpectedContentTypeAndBody() throws IOException {
        byte[] header = {0x1a, 0x45, (byte) 0xdf, (byte) 0xa3, 0, 0, 0, 0};
        String prefix = BUCKET + "/" + bookingId + "/" + uploaderId + "/";
        server.expect(requestTo(org.hamcrest.Matchers.startsWith(STORAGE_URL + "/storage/v1/object/" + prefix)))
                .andExpect(method(HttpMethod.POST))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers
                        .header("Content-Type", "video/webm"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.content().bytes(header))
                .andRespond(withSuccess());

        UploadChatMediaResponse uploaded = storage.uploadChatMedia(bookingId, uploaderId,
                new MockMultipartFile("file", "sample.webm", "video/webm", header));
        assertTrue(uploaded.mediaPath().endsWith(".webm"));
        assertEquals(MediaType.VIDEO, uploaded.mediaType());
        assertEquals(header.length, uploaded.fileSizeBytes());
        server.verify();
    }
}
