package com.nhom6.motofix.service;

import com.nhom6.motofix.dto.respond.UploadChatMediaResponse;
import com.nhom6.motofix.dto.respond.UploadMediaResponse;
import com.nhom6.motofix.dto.respond.UploadProviderDocumentResponse;
import com.nhom6.motofix.exception.BadRequestException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class SupabaseStorageService {

    private static final long MAX_IMAGE_SIZE = 5L * 1024 * 1024;   // 5 MB
    private static final long MAX_VIDEO_SIZE = 50L * 1024 * 1024;  // 50 MB
    private static final int MAX_FILES = 10;
    private static final Pattern CHAT_MEDIA_FILENAME = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.[a-z0-9]+");

    @Value("${spring.supabase.url}")
    private String supabaseUrl;

    @Value("${spring.supabase.key}")
    private String supabaseKey;

    @Value("${spring.supabase.bucket-images}")
    private String imageBucket;

    @Value("${spring.supabase.bucket-videos}")
    private String videoBucket;

    @Value("${spring.supabase.bucket-provider-documents:provider-documents}")
    private String providerDocumentsBucket;

    @Value("${spring.supabase.bucket-chat-media:chat-media}")
    private String chatMediaBucket;

    private final RestClient restClient = createRestClient();

    private static RestClient createRestClient() {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                // Keep streamed uploads on HTTP/1.1 after Storage rejected the HTTP/2 body.
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(60));
        return RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }

    public String uploadImage(MultipartFile file) throws IOException {
        validate(file, MAX_IMAGE_SIZE, "image/");

        String extension = getFileExtension(file.getOriginalFilename());
        MediaType mediaType = getImageMediaType(extension);

        return upload(file, imageBucket, extension, mediaType);
    }

    public String uploadVideo(MultipartFile file) throws IOException {
        validate(file, MAX_VIDEO_SIZE, "video/");

        String extension = getFileExtension(file.getOriginalFilename());
        MediaType mediaType = getVideoMediaType(extension);

        return upload(file, videoBucket, extension, mediaType);
    }

    public UploadMediaResponse uploadMedia(MultipartFile file) throws IOException {
        var type = checkFile(file);

        String url = (type == com.nhom6.motofix.enums.MediaType.IMAGE)
                ? uploadImage(file)
                : uploadVideo(file);

        return new UploadMediaResponse(url, type);
    }

    public List<UploadMediaResponse> uploadMedia(List<MultipartFile> files) throws IOException {
        if (files == null || files.isEmpty()) {
            throw new IllegalArgumentException("No files provided");
        }
        if (files.size() > MAX_FILES) {
            throw new IllegalArgumentException("Too many files (max " + MAX_FILES + ")");
        }

        // Check hết trước, file nào sai thì từ chối cả lô, khỏi upload dở dang
        files.forEach(this::checkFile);

        List<UploadMediaResponse> results = new ArrayList<>();
        for (MultipartFile file : files) {
            results.add(uploadMedia(file));
        }
        return results;
    }

    /**
     * Xác định type (IMAGE/VIDEO) và validate size, content type, đuôi file.
     * Chưa upload gì cả.
     */
    private com.nhom6.motofix.enums.MediaType checkFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("File is empty");
        }

        String contentType = file.getContentType();
        String extension = getFileExtension(file.getOriginalFilename());

        if (contentType != null && contentType.startsWith("image/")) {
            validate(file, MAX_IMAGE_SIZE, "image/");
            getImageMediaType(extension); // ném lỗi nếu đuôi không hỗ trợ
            return com.nhom6.motofix.enums.MediaType.IMAGE;
        }
        if (contentType != null && contentType.startsWith("video/")) {
            validate(file, MAX_VIDEO_SIZE, "video/");
            getVideoMediaType(extension);
            return com.nhom6.motofix.enums.MediaType.VIDEO;
        }
        throw new IllegalArgumentException("Only image or video files are allowed");
    }

    public UploadProviderDocumentResponse uploadProviderDocument(UUID userId, MultipartFile file)
            throws IOException {
        if (userId == null) {
            throw new IllegalArgumentException("User ID is required");
        }
        if (file == null || file.isEmpty()) {
            throw new BadRequestException("File is empty");
        }
        if (file.getSize() > MAX_IMAGE_SIZE) {
            throw new BadRequestException("File is too large (max " + (MAX_IMAGE_SIZE / 1024 / 1024) + " MB)");
        }

        String contentType = file.getContentType();
        String extension = getFileExtension(file.getOriginalFilename());
        if (contentType == null || !isAllowedImageMime(contentType)) {
            throw new BadRequestException("Unsupported image type");
        }
        MediaType mediaType = getImageMediaType(extension);
        byte[] bytes = file.getBytes();
        if (!matchesImageMagicBytes(bytes, extension)) {
            throw new BadRequestException("Nội dung tệp ảnh không khớp định dạng JPG, PNG hoặc WebP.");
        }

        String storedName = UUID.randomUUID() + extension;
        String relativePath = userId + "/" + storedName;
        String uploadUrl = String.format(
                "%s/storage/v1/object/%s/%s",
                supabaseUrl,
                providerDocumentsBucket,
                relativePath
        );

        restClient.post()
                .uri(uploadUrl)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + supabaseKey)
                .header("apikey", supabaseKey)
                .contentType(mediaType)
                .body(bytes)
                .retrieve()
                .toBodilessEntity();

        return new UploadProviderDocumentResponse(providerDocumentsBucket + "/" + relativePath, "IMAGE");
    }

    public String createProviderDocumentSignedUrl(String storedPath, int expiresInSeconds) {
        return createBucketSignedUrl(providerDocumentsBucket, storedPath, expiresInSeconds, "Invalid private document path");
    }

    public UploadChatMediaResponse uploadChatMedia(UUID bookingId, UUID uploaderId, MultipartFile file) throws IOException {
        if (bookingId == null || uploaderId == null) {
            throw new BadRequestException("Booking ID and uploader ID are required");
        }
        if (file == null || file.isEmpty()) {
            throw new BadRequestException("File is empty");
        }

        String contentType = file.getContentType() != null ? file.getContentType().toLowerCase() : "";
        String extension = getFileExtension(file.getOriginalFilename());
        String relativePath = bookingId + "/" + uploaderId + "/" + UUID.randomUUID() + extension;

        if (isAllowedImageMime(contentType)) {
            if (file.getSize() > MAX_IMAGE_SIZE) {
                throw new BadRequestException("Ảnh vượt quá giới hạn 5 MB.");
            }
            MediaType mediaType;
            try {
                mediaType = getImageMediaType(extension);
            } catch (IllegalArgumentException ex) {
                throw new BadRequestException("Chỉ hỗ trợ ảnh JPG, PNG hoặc WebP.");
            }
            byte[] bytes = file.getBytes();
            if (!matchesImageMagicBytes(bytes, extension)) {
                throw new BadRequestException("Nội dung tệp ảnh không khớp định dạng JPG, PNG hoặc WebP.");
            }
            uploadPrivateBytes(chatMediaBucket, relativePath, mediaType, bytes);
            return new UploadChatMediaResponse(
                    chatMediaBucket + "/" + relativePath,
                    com.nhom6.motofix.enums.MediaType.IMAGE,
                    mediaType.toString(),
                    file.getSize()
            );
        }

        if (isAllowedVideoMime(contentType)) {
            if (file.getSize() > MAX_VIDEO_SIZE) {
                throw new BadRequestException("Video vượt quá giới hạn 50 MB.");
            }
            MediaType mediaType;
            try {
                mediaType = getVideoMediaType(extension);
            } catch (IllegalArgumentException ex) {
                throw new BadRequestException("Chỉ hỗ trợ video MP4, MOV hoặc WebM.");
            }
            byte[] header = new byte[16];
            int readBytes;
            try (var is = file.getInputStream()) {
                readBytes = is.readNBytes(header, 0, header.length);
            }
            if (readBytes < 8 || !matchesVideoMagicBytes(header, readBytes, extension)) {
                throw new BadRequestException("Nội dung tệp video không khớp định dạng MP4, MOV hoặc WebM.");
            }
            String uploadUrl = String.format("%s/storage/v1/object/%s/%s", supabaseUrl, chatMediaBucket, relativePath);
            restClient.post()
                    .uri(uploadUrl)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + supabaseKey)
                    .header("apikey", supabaseKey)
                    .contentType(mediaType)
                    .contentLength(file.getSize())
                    .body(file.getResource())
                    .retrieve()
                    .toBodilessEntity();
            return new UploadChatMediaResponse(
                    chatMediaBucket + "/" + relativePath,
                    com.nhom6.motofix.enums.MediaType.VIDEO,
                    mediaType.toString(),
                    file.getSize()
            );
        }

        throw new BadRequestException("Chỉ hỗ trợ ảnh (JPG, PNG, WebP tối đa 5 MB) hoặc video (MP4, MOV, WebM tối đa 50 MB).");
    }

    private void validateChatMediaPathForSender(
            UUID bookingId,
            UUID uploaderId,
            String storedPath,
            com.nhom6.motofix.enums.MediaType mediaType
    ) {
        if (bookingId == null || uploaderId == null || mediaType == null || storedPath == null || storedPath.isBlank()) {
            throw new BadRequestException("Thiếu thông tin tệp đính kèm.");
        }
        String prefix = chatMediaBucket + "/" + bookingId + "/" + uploaderId + "/";
        if (!storedPath.startsWith(prefix)) {
            throw new BadRequestException("Tệp đính kèm phải do bạn tải lên cho đơn cứu hộ này.");
        }
        String fileName = storedPath.substring(prefix.length());
        if (!CHAT_MEDIA_FILENAME.matcher(fileName).matches()) {
            throw new BadRequestException("Tên tệp đính kèm không hợp lệ.");
        }
        String extension = getFileExtension(fileName);
        try {
            if (mediaType == com.nhom6.motofix.enums.MediaType.IMAGE) {
                getImageMediaType(extension);
            } else {
                getVideoMediaType(extension);
            }
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException("Định dạng tệp không khớp loại media đã chọn.");
        }
    }

    public void assertChatMediaExistsForSender(
            UUID bookingId,
            UUID uploaderId,
            String storedPath,
            com.nhom6.motofix.enums.MediaType mediaType
    ) {
        validateChatMediaPathForSender(bookingId, uploaderId, storedPath, mediaType);
        try {
            createChatMediaSignedUrl(storedPath, 60);
        } catch (BadRequestException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new BadRequestException("Tệp đính kèm không tồn tại trên hệ thống lưu trữ hoặc chưa được tải lên hợp lệ.");
        }
    }

    public String createChatMediaSignedUrl(String storedPath, int expiresInSeconds) {
        return createBucketSignedUrl(chatMediaBucket, storedPath, expiresInSeconds, "Invalid chat media path");
    }

    private void uploadPrivateBytes(String bucket, String relativePath, MediaType mediaType, byte[] bytes) {
        String uploadUrl = String.format("%s/storage/v1/object/%s/%s", supabaseUrl, bucket, relativePath);
        restClient.post()
                .uri(uploadUrl)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + supabaseKey)
                .header("apikey", supabaseKey)
                .contentType(mediaType)
                .body(bytes)
                .retrieve()
                .toBodilessEntity();
    }

    private String createBucketSignedUrl(String bucket, String storedPath, int expiresInSeconds, String invalidMessage) {
        if (storedPath == null || storedPath.isBlank()) {
            throw new BadRequestException("Document path is missing");
        }
        String prefix = bucket + "/";
        if (!storedPath.startsWith(prefix) || storedPath.contains("..") || storedPath.contains("\\")
                || storedPath.contains("?") || storedPath.contains("#")) {
            throw new BadRequestException(invalidMessage);
        }
        String relativePath = storedPath.substring(prefix.length());
        if (relativePath.isBlank() || relativePath.startsWith("/")) {
            throw new BadRequestException(invalidMessage);
        }

        int ttl = Math.max(30, Math.min(expiresInSeconds, 600));
        String signEndpoint = String.format(
                "%s/storage/v1/object/sign/%s/%s",
                supabaseUrl,
                bucket,
                relativePath
        );

        Map<String, Object> body = restClient.post()
                .uri(signEndpoint)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + supabaseKey)
                .header("apikey", supabaseKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("expiresIn", ttl))
                .retrieve()
                .body(new ParameterizedTypeReference<Map<String, Object>>() {});

        Object signedRaw = body == null ? null : body.get("signedURL");
        if (!(signedRaw instanceof String signedPath) || signedPath.isBlank()) {
            throw new IllegalStateException("Supabase did not return a signedURL");
        }
        if (signedPath.startsWith("http://") || signedPath.startsWith("https://")) {
            return signedPath;
        }
        String normalizedSignedPath = signedPath.startsWith("/") ? signedPath : "/" + signedPath;
        return supabaseUrl + "/storage/v1" + normalizedSignedPath;
    }

    public boolean isPrivateProviderDocumentPath(String value) {
        return value != null && value.startsWith(providerDocumentsBucket + "/");
    }

    private boolean isAllowedImageMime(String contentType) {
        String lower = contentType.toLowerCase();
        return lower.equals("image/jpeg")
                || lower.equals("image/jpg")
                || lower.equals("image/png")
                || lower.equals("image/webp");
    }

    private boolean isAllowedVideoMime(String contentType) {
        String lower = contentType.toLowerCase();
        return lower.equals("video/mp4")
                || lower.equals("video/quicktime")
                || lower.equals("video/webm");
    }

    private boolean matchesVideoMagicBytes(byte[] header, int len, String extension) {
        if (header == null || len < 8) return false;
        return switch (extension) {
            case ".mp4", ".mov" -> {
                String boxType = new String(header, 4, 4, StandardCharsets.US_ASCII);
                yield "ftyp".equals(boxType) || "moov".equals(boxType) || "mdat".equals(boxType)
                        || "wide".equals(boxType) || "free".equals(boxType);
            }
            case ".webm" -> (header[0] & 0xFF) == 0x1A
                    && (header[1] & 0xFF) == 0x45
                    && (header[2] & 0xFF) == 0xDF
                    && (header[3] & 0xFF) == 0xA3;
            default -> false;
        };
    }

    private boolean matchesImageMagicBytes(byte[] bytes, String extension) {
        if (bytes == null) return false;
        return switch (extension) {
            case ".jpg", ".jpeg" -> bytes.length >= 3
                    && (bytes[0] & 0xFF) == 0xFF
                    && (bytes[1] & 0xFF) == 0xD8
                    && (bytes[2] & 0xFF) == 0xFF;
            case ".png" -> bytes.length >= 8
                    && (bytes[0] & 0xFF) == 0x89
                    && bytes[1] == 0x50
                    && bytes[2] == 0x4E
                    && bytes[3] == 0x47
                    && bytes[4] == 0x0D
                    && bytes[5] == 0x0A
                    && bytes[6] == 0x1A
                    && bytes[7] == 0x0A;
            case ".webp" -> bytes.length >= 12
                    && "RIFF".equals(new String(bytes, 0, 4, StandardCharsets.US_ASCII))
                    && "WEBP".equals(new String(bytes, 8, 4, StandardCharsets.US_ASCII));
            default -> false;
        };
    }

    private String upload(MultipartFile file, String bucket, String extension, MediaType mediaType)
            throws IOException {
        String storedName = UUID.randomUUID() + extension;

        String uploadUrl = String.format(
                "%s/storage/v1/object/%s/%s",
                supabaseUrl,
                bucket,
                storedName
        );

        restClient.post()
                .uri(uploadUrl)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + supabaseKey)
                .header("apikey", supabaseKey)
                .contentType(mediaType)
                .contentLength(file.getSize())
                .body(file.getResource())
                .retrieve()
                .toBodilessEntity();

        return String.format(
                "%s/storage/v1/object/public/%s/%s",
                supabaseUrl,
                bucket,
                storedName
        );
    }

    private void validate(MultipartFile file, long maxSize, String contentTypePrefix) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("File is empty");
        }

        if (file.getSize() > maxSize) {
            throw new IllegalArgumentException(
                    "File is too large (max " + (maxSize / 1024 / 1024) + " MB)");
        }

        String contentType = file.getContentType();
        if (contentType == null || !contentType.startsWith(contentTypePrefix)) {
            throw new IllegalArgumentException("Invalid file content type");
        }
    }

    private String getFileExtension(String fileName) {
        if (fileName == null || !fileName.contains(".")) {
            return "";
        }

        return fileName.substring(fileName.lastIndexOf(".")).toLowerCase();
    }

    private MediaType getImageMediaType(String extension) {
        return switch (extension) {
            case ".jpg", ".jpeg" -> MediaType.IMAGE_JPEG;
            case ".png" -> MediaType.IMAGE_PNG;
            case ".webp" -> MediaType.parseMediaType("image/webp");
            default -> throw new IllegalArgumentException("Unsupported image type");
        };
    }

    private MediaType getVideoMediaType(String extension) {
        return switch (extension) {
            case ".mp4" -> MediaType.parseMediaType("video/mp4");
            case ".mov" -> MediaType.parseMediaType("video/quicktime");
            case ".webm" -> MediaType.parseMediaType("video/webm");
            default -> throw new IllegalArgumentException("Unsupported video type");
        };
    }
}
