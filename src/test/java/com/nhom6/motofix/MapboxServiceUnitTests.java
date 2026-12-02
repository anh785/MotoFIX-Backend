package com.nhom6.motofix;

import com.nhom6.motofix.exception.ExternalServiceException;
import com.nhom6.motofix.service.MapboxService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class MapboxServiceUnitTests {

    @Test
    @DisplayName("Missing Mapbox token throws clear ExternalServiceException without crashing startup")
    void missingToken_throwsClearError() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.mapbox.com");
        MapboxService service = new MapboxService("", "mapbox/driving", 24, builder.build());

        assertThrows(ExternalServiceException.class, () ->
                service.getDirections(10.77, 106.70, 10.78, 106.71));
        assertThrows(ExternalServiceException.class, () ->
                service.calculateMatrix(List.of(new MapboxService.CoordinateOrigin(UUID.randomUUID(), 10.77, 106.70)), 10.78, 106.71));
    }

    @Test
    @DisplayName("Matrix batching: 25 origins -> batch 1 uses Matrix API (24), batch 2 uses Directions API (1)")
    void matrixBatching_25Origins_splitsIntoMatrixAndDirections() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.mapbox.com");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        MapboxService service = new MapboxService("pk.test-token", "mapbox/driving", 24, builder.build());

        List<MapboxService.CoordinateOrigin> origins = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            origins.add(new MapboxService.CoordinateOrigin(UUID.randomUUID(), 10.77 + i * 0.001, 106.70));
        }

        StringBuilder distRows = new StringBuilder();
        StringBuilder durRows = new StringBuilder();
        for (int i = 0; i < 24; i++) {
            if (i > 0) {
                distRows.append(',');
                durRows.append(',');
            }
            distRows.append("[").append(1000.0 + i * 100).append("]");
            durRows.append("[").append(120 + i * 10).append("]");
        }

        String matrixJson = """
                {"code":"Ok","distances":[%s],"durations":[%s]}
                """.formatted(distRows, durRows);
        String directionsJson = """
                {"code":"Ok","routes":[{"distance":3500.5,"duration":420.2,"geometry":{"type":"LineString","coordinates":[[106.7,10.77],[106.71,10.78]]},"legs":[{"steps":[]}]}]}
                """;

        server.expect(once(), requestTo(containsString("/directions-matrix/v1/mapbox/driving/")))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(matrixJson, MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo(containsString("/directions/v5/mapbox/driving/")))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(directionsJson, MediaType.APPLICATION_JSON));

        Map<UUID, MapboxService.RouteMetrics> result = service.calculateMatrix(origins, 10.79, 106.72);
        server.verify();

        assertEquals(25, result.size());
        assertEquals(1000.0, result.get(origins.get(0).providerId()).distanceM());
        assertEquals(3500.5, result.get(origins.get(24).providerId()).distanceM());
        assertEquals(420, result.get(origins.get(24).providerId()).durationSeconds());
    }

    @Test
    @DisplayName("Directions API parses GeoJSON geometry and steps; NoRoute returns null")
    void directions_parsesGeometryAndSteps_andHandlesNoRoute() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.mapbox.com");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        MapboxService service = new MapboxService("pk.test-token", "mapbox/driving", 24, builder.build());

        String okJson = """
                {
                  "code": "Ok",
                  "routes": [{
                    "distance": 2450.0,
                    "duration": 310.4,
                    "geometry": {"type": "LineString", "coordinates": [[106.7, 10.77], [106.71, 10.78]]},
                    "legs": [{
                      "steps": [{
                        "distance": 500.0,
                        "duration": 60.0,
                        "name": "Lê Lợi",
                        "maneuver": {
                          "instruction": "Rẽ phải vào Lê Lợi",
                          "type": "turn",
                          "modifier": "right",
                          "location": [106.705, 10.775]
                        }
                      }]
                    }]
                  }]
                }
                """;

        server.expect(once(), requestTo(containsString("/directions/v5/mapbox/driving/")))
                .andRespond(withSuccess(okJson, MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo(containsString("/directions/v5/mapbox/driving/")))
                .andRespond(withSuccess("{\"code\":\"NoRoute\",\"routes\":[]}", MediaType.APPLICATION_JSON));

        MapboxService.RouteDetails details = service.getDirections(10.77, 106.70, 10.78, 106.71);
        assertNotNull(details);
        assertEquals(2450.0, details.distanceM());
        assertEquals(310, details.durationSeconds());
        assertNotNull(details.geometry());
        assertEquals(1, details.steps().size());
        assertEquals("Rẽ phải vào Lê Lợi", details.steps().get(0).instruction());
        assertEquals("turn", details.steps().get(0).maneuverType());

        assertNull(service.getDirections(10.77, 106.70, 10.78, 106.71));
        server.verify();
    }

    @Test
    @DisplayName("Retry on 429/503 transient errors and fail fast on 401 invalid token")
    void retryOnTransient_andFailFastOnUnauthorized() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.mapbox.com");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        MapboxService service = new MapboxService("pk.test-token", "mapbox/driving", 24, builder.build());

        String okJson = """
                {"code":"Ok","routes":[{"distance":1200.0,"duration":180.0,"geometry":{"type":"LineString","coordinates":[]},"legs":[{"steps":[]}]}]}
                """;

        server.expect(once(), requestTo(containsString("/directions/v5/")))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        server.expect(once(), requestTo(containsString("/directions/v5/")))
                .andRespond(withSuccess(okJson, MediaType.APPLICATION_JSON));
        server.expect(times(1), requestTo(containsString("/directions/v5/")))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        MapboxService.RouteDetails retried = service.getDirections(10.77, 106.70, 10.78, 106.71);
        assertNotNull(retried);
        assertEquals(1200.0, retried.distanceM());

        assertThrows(ExternalServiceException.class, () ->
                service.getDirections(10.77, 106.70, 10.78, 106.71));
        server.verify();
    }
}
