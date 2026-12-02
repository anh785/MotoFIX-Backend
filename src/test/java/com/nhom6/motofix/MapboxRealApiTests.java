package com.nhom6.motofix;

import com.nhom6.motofix.service.MapboxService;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MapboxRealApiTests {

    private static MapboxService mapboxService;

    @BeforeAll
    static void init() throws Exception {
        String token = System.getenv("MAPBOX_ACCESS_TOKEN");
        if (token == null || token.isBlank()) {
            Path envPath = Path.of(".env");
            if (Files.exists(envPath)) {
                for (String line : Files.readAllLines(envPath)) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("MAPBOX_ACCESS_TOKEN=")) {
                        token = trimmed.substring("MAPBOX_ACCESS_TOKEN=".length()).trim();
                        if ((token.startsWith("\"") && token.endsWith("\""))
                                || (token.startsWith("'") && token.endsWith("'"))) {
                            token = token.substring(1, token.length() - 1);
                        }
                        break;
                    }
                }
            }
        }
        Assumptions.assumeTrue(token != null && !token.isBlank(), "MAPBOX_ACCESS_TOKEN must be present in env or .env");
        mapboxService = new MapboxService(
                token,
                "mapbox/driving",
                Duration.ofSeconds(5),
                Duration.ofSeconds(10),
                24
        );
    }

    @Test
    @DisplayName("Real Mapbox Matrix API: 1 provider & multi-provider (TP.HCM)")
    void realMatrixApi_vietnamCoordinates() {
        double destLat = 10.7716; // Bitexco Q1
        double destLng = 106.7044;

        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        UUID p3 = UUID.randomUUID();

        // 1 provider
        Map<UUID, MapboxService.RouteMetrics> single = mapboxService.calculateMatrix(
                List.of(new MapboxService.CoordinateOrigin(p1, 10.7721, 106.6983)),
                destLat, destLng
        );
        assertEquals(1, single.size());
        assertTrue(single.get(p1).distanceM() > 100);
        assertTrue(single.get(p1).durationSeconds() > 10);

        // Multi-provider (Q1, Bình Thạnh, Q3)
        Map<UUID, MapboxService.RouteMetrics> multi = mapboxService.calculateMatrix(
                List.of(
                        new MapboxService.CoordinateOrigin(p1, 10.7721, 106.6983),
                        new MapboxService.CoordinateOrigin(p2, 10.8015, 106.7114),
                        new MapboxService.CoordinateOrigin(p3, 10.7844, 106.6845)
                ),
                destLat, destLng
        );
        assertEquals(3, multi.size());
        assertTrue(multi.get(p1).distanceM() < multi.get(p2).distanceM(),
                "Thợ ở Q1 phải gần Bitexco hơn thợ ở Hàng Xanh (Bình Thạnh)");
    }

    @Test
    @DisplayName("Real Mapbox Directions API: GeoJSON LineString + steps (Bình Thạnh -> Q1)")
    void realDirectionsApi_vietnamCoordinates() {
        MapboxService.RouteDetails details = mapboxService.getDirections(
                10.8015, 106.7114,
                10.7716, 106.7044
        );
        assertNotNull(details);
        assertTrue(details.distanceM() > 1000, "Khoảng cách đường bộ Hàng Xanh -> Q1 phải > 1 km");
        assertTrue(details.durationSeconds() > 60, "Thời gian di chuyển phải > 1 phút");

        @SuppressWarnings("unchecked")
        Map<String, Object> geom = (Map<String, Object>) details.geometry();
        assertEquals("LineString", geom.get("type"));
        List<?> coords = (List<?>) geom.get("coordinates");
        assertNotNull(coords);
        assertTrue(coords.size() >= 2);

        assertNotNull(details.steps());
        assertFalse(details.steps().isEmpty());
        assertNotNull(details.steps().get(0).instruction());
        assertFalse(details.steps().get(0).instruction().isBlank());
    }
}
