package com.nhom6.motofix.service;

import com.nhom6.motofix.dto.respond.RouteStepResponse;
import com.nhom6.motofix.exception.ExternalServiceException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
public class MapboxService {

    public record CoordinateOrigin(UUID providerId, double latitude, double longitude) {}

    public record RouteMetrics(double distanceM, int durationSeconds) {}

    public record RouteDetails(
            double distanceM,
            int durationSeconds,
            Object geometry,
            List<RouteStepResponse> steps
    ) {}

    private static final String MAPBOX_BASE_URL = "https://api.mapbox.com";
    private static final int MAX_RETRIES = 2;

    private final String accessToken;
    private final String routingProfile;
    private final int matrixBatchSize;
    private final RestClient restClient;

    @Autowired
    public MapboxService(
            @Value("${mapbox.access-token:}") String accessToken,
            @Value("${mapbox.routing-profile:mapbox/driving}") String routingProfile,
            @Value("${mapbox.connect-timeout:3s}") Duration connectTimeout,
            @Value("${mapbox.read-timeout:5s}") Duration readTimeout,
            @Value("${mapbox.matrix-batch-size:24}") int matrixBatchSize
    ) {
        this.accessToken = accessToken != null ? accessToken.trim() : "";
        this.routingProfile = (routingProfile == null || routingProfile.isBlank()) ? "mapbox/driving" : routingProfile.trim();
        this.matrixBatchSize = Math.max(1, Math.min(matrixBatchSize, 24));

        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeout);
        requestFactory.setReadTimeout(readTimeout);

        this.restClient = RestClient.builder()
                .baseUrl(MAPBOX_BASE_URL)
                .requestFactory(requestFactory)
                .build();
    }

    public MapboxService(String accessToken, String routingProfile, int matrixBatchSize, RestClient restClient) {
        this.accessToken = accessToken != null ? accessToken.trim() : "";
        this.routingProfile = (routingProfile == null || routingProfile.isBlank()) ? "mapbox/driving" : routingProfile.trim();
        this.matrixBatchSize = Math.max(1, Math.min(matrixBatchSize, 24));
        this.restClient = restClient;
    }

    public Map<UUID, RouteMetrics> calculateMatrix(List<CoordinateOrigin> origins, double destLat, double destLng) {
        if (origins == null || origins.isEmpty()) {
            return Map.of();
        }
        ensureConfigured();

        Map<UUID, RouteMetrics> results = new HashMap<>();
        int totalBatches = (origins.size() + matrixBatchSize - 1) / matrixBatchSize;
        int failedBatches = 0;

        for (int start = 0; start < origins.size(); start += matrixBatchSize) {
            List<CoordinateOrigin> batch = origins.subList(start, Math.min(start + matrixBatchSize, origins.size()));
            try {
                if (batch.size() == 1) {
                    CoordinateOrigin single = batch.get(0);
                    RouteDetails details = getDirections(single.latitude(), single.longitude(), destLat, destLng);
                    if (details != null) {
                        results.put(single.providerId(), new RouteMetrics(details.distanceM(), details.durationSeconds()));
                    }
                } else {
                    Map<UUID, RouteMetrics> batchResult = callMatrixBatch(batch, destLat, destLng);
                    results.putAll(batchResult);
                }
            } catch (ExternalServiceException ex) {
                failedBatches++;
                log.warn("Mapbox matrix batch failed ({}/{}): {}", failedBatches, totalBatches, ex.getMessage());
            }
        }

        if (failedBatches == totalBatches) {
            throw new ExternalServiceException("Không thể kết nối dịch vụ định tuyến Mapbox để tính khoảng cách đường bộ");
        }
        return results;
    }

    @SuppressWarnings("unchecked")
    public RouteDetails getDirections(double origLat, double origLng, double destLat, double destLng) {
        ensureConfigured();
        String coordinates = String.format(Locale.US, "%f,%f;%f,%f", origLng, origLat, destLng, destLat);
        String uri = "/directions/v5/" + routingProfile + "/" + coordinates
                + "?geometries=geojson&overview=full&steps=true&language=vi&access_token=" + accessToken;

        Map<String, Object> body = executeWithRetry(() ->
                restClient.get().uri(uri).retrieve().body(Map.class)
        );
        if (body == null) {
            throw new ExternalServiceException("Mapbox Directions trả về phản hồi rỗng");
        }
        String code = asString(body.get("code"));
        if ("NoRoute".equalsIgnoreCase(code) || "NoSegment".equalsIgnoreCase(code)) {
            return null;
        }
        if (code != null && !"Ok".equalsIgnoreCase(code)) {
            throw new ExternalServiceException("Mapbox Directions lỗi: " + code);
        }

        List<Map<String, Object>> routes = (List<Map<String, Object>>) body.get("routes");
        if (routes == null || routes.isEmpty()) {
            return null;
        }
        Map<String, Object> primaryRoute = routes.get(0);
        Double distance = asDouble(primaryRoute.get("distance"));
        Double duration = asDouble(primaryRoute.get("duration"));
        if (distance == null || duration == null) {
            return null;
        }

        Object geometry = primaryRoute.get("geometry");
        List<RouteStepResponse> steps = extractSteps((List<Map<String, Object>>) primaryRoute.get("legs"));
        return new RouteDetails(distance, (int) Math.round(duration), geometry, steps);
    }

    @SuppressWarnings("unchecked")
    private Map<UUID, RouteMetrics> callMatrixBatch(List<CoordinateOrigin> batch, double destLat, double destLng) {
        StringBuilder coords = new StringBuilder();
        StringBuilder sources = new StringBuilder();
        for (int i = 0; i < batch.size(); i++) {
            CoordinateOrigin o = batch.get(i);
            if (i > 0) {
                coords.append(';');
                sources.append(';');
            }
            coords.append(String.format(Locale.US, "%f,%f", o.longitude(), o.latitude()));
            sources.append(i);
        }
        int destIndex = batch.size();
        coords.append(String.format(Locale.US, ";%f,%f", destLng, destLat));

        String uri = "/directions-matrix/v1/" + routingProfile + "/" + coords
                + "?sources=" + sources + "&destinations=" + destIndex
                + "&annotations=distance,duration&access_token=" + accessToken;

        Map<String, Object> body = executeWithRetry(() ->
                restClient.get().uri(uri).retrieve().body(Map.class)
        );
        if (body == null) {
            throw new ExternalServiceException("Mapbox Matrix trả về phản hồi rỗng");
        }
        String code = asString(body.get("code"));
        if ("NoRoute".equalsIgnoreCase(code) || "NoSegment".equalsIgnoreCase(code)) {
            return Map.of();
        }
        if (code != null && !"Ok".equalsIgnoreCase(code)) {
            throw new ExternalServiceException("Mapbox Matrix lỗi: " + code);
        }

        List<List<Object>> distances = (List<List<Object>>) body.get("distances");
        List<List<Object>> durations = (List<List<Object>>) body.get("durations");
        if (distances == null || durations == null) {
            throw new ExternalServiceException("Mapbox Matrix thiếu dữ liệu distances/durations");
        }

        Map<UUID, RouteMetrics> map = new HashMap<>();
        for (int i = 0; i < batch.size() && i < distances.size() && i < durations.size(); i++) {
            List<Object> distRow = distances.get(i);
            List<Object> durRow = durations.get(i);
            if (distRow == null || durRow == null || distRow.isEmpty() || durRow.isEmpty()) {
                continue;
            }
            Double d = asDouble(distRow.get(0));
            Double t = asDouble(durRow.get(0));
            if (d != null && t != null) {
                map.put(batch.get(i).providerId(), new RouteMetrics(d, (int) Math.round(t)));
            }
        }
        return map;
    }

    private <T> T executeWithRetry(java.util.function.Supplier<T> call) {
        int attempt = 0;
        while (true) {
            try {
                return call.get();
            } catch (HttpClientErrorException ex) {
                int status = ex.getStatusCode().value();
                if (status == 429 && attempt < MAX_RETRIES) {
                    attempt++;
                    sleepBackoff(attempt);
                    continue;
                }
                if (status == 401 || status == 403) {
                    throw new ExternalServiceException("Mapbox access token không hợp lệ hoặc bị từ chối quyền");
                }
                throw new ExternalServiceException("Mapbox từ chối yêu cầu định tuyến (HTTP " + status + ")");
            } catch (HttpServerErrorException | ResourceAccessException ex) {
                if (attempt < MAX_RETRIES) {
                    attempt++;
                    sleepBackoff(attempt);
                    continue;
                }
                throw new ExternalServiceException("Dịch vụ Mapbox tạm thời không phản hồi hoặc quá thời gian chờ");
            }
        }
    }

    private void sleepBackoff(int attempt) {
        try {
            Thread.sleep(150L * attempt);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private void ensureConfigured() {
        if (accessToken == null || accessToken.isBlank()) {
            throw new ExternalServiceException("Chưa cấu hình MAPBOX_ACCESS_TOKEN cho dịch vụ định tuyến");
        }
    }

    @SuppressWarnings("unchecked")
    private List<RouteStepResponse> extractSteps(List<Map<String, Object>> legs) {
        if (legs == null || legs.isEmpty()) {
            return List.of();
        }
        List<RouteStepResponse> result = new ArrayList<>();
        for (Map<String, Object> leg : legs) {
            List<Map<String, Object>> steps = (List<Map<String, Object>>) leg.get("steps");
            if (steps == null) continue;
            for (Map<String, Object> step : steps) {
                Map<String, Object> maneuver = (Map<String, Object>) step.get("maneuver");
                String instruction = maneuver != null ? asString(maneuver.get("instruction")) : null;
                String maneuverType = maneuver != null ? asString(maneuver.get("type")) : null;
                String maneuverModifier = maneuver != null ? asString(maneuver.get("modifier")) : null;
                List<Double> location = null;
                if (maneuver != null && maneuver.get("location") instanceof List<?> rawLoc) {
                    location = new ArrayList<>();
                    for (Object val : rawLoc) {
                        Double d = asDouble(val);
                        if (d != null) location.add(d);
                    }
                }
                Double dist = asDouble(step.get("distance"));
                Double dur = asDouble(step.get("duration"));
                result.add(new RouteStepResponse(
                        instruction,
                        dist,
                        dur != null ? (int) Math.round(dur) : null,
                        asString(step.get("name")),
                        maneuverType,
                        maneuverModifier,
                        location
                ));
            }
        }
        return result;
    }

    private static String asString(Object val) {
        return val != null ? val.toString() : null;
    }

    private static Double asDouble(Object val) {
        if (val instanceof Number num) {
            return num.doubleValue();
        }
        return null;
    }
}
