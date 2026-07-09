package ai.safepath.roadintelligence.service;

import ai.safepath.roadintelligence.client.OpenWeatherClient;
import ai.safepath.roadintelligence.dto.Point;
import ai.safepath.roadintelligence.dto.RequestContext;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link WeatherEnricher} — the caller-wins precedence and the graceful fallback
 * when OpenWeather is unavailable. The {@link OpenWeatherClient} is mocked (no network).
 */
class WeatherEnricherTest {

    private static final double BLR_LAT = 12.9716;
    private static final double BLR_LNG = 77.5946;

    @Test
    void enrichesWeatherWhenCallerDidNotSupplyIt() {
        OpenWeatherClient client = mock(OpenWeatherClient.class);
        when(client.currentCondition(BLR_LAT, BLR_LNG)).thenReturn(Optional.of("rain"));
        WeatherEnricher enricher = new WeatherEnricher(client);

        RequestContext in = new RequestContext("2026-07-09T21:30:00+05:30", null, "high");
        RequestContext out = enricher.enrich(in, BLR_LAT, BLR_LNG);

        assertThat(out.weather()).isEqualTo("rain");
        // Other fields preserved.
        assertThat(out.timestamp()).isEqualTo("2026-07-09T21:30:00+05:30");
        assertThat(out.trafficDensity()).isEqualTo("high");
    }

    @Test
    void callerSuppliedWeatherWins() {
        OpenWeatherClient client = mock(OpenWeatherClient.class);
        WeatherEnricher enricher = new WeatherEnricher(client);

        RequestContext in = new RequestContext("2026-07-09T21:30:00+05:30", "fog", "low");
        RequestContext out = enricher.enrich(in, BLR_LAT, BLR_LNG);

        // Caller's value is kept untouched (critical for scripted/demo mode)...
        assertThat(out.weather()).isEqualTo("fog");
        // ...the caller-supplied timestamp wins over the Asia/Kolkata default...
        assertThat(out.timestamp()).isEqualTo("2026-07-09T21:30:00+05:30");
        // ...and OpenWeather is never even consulted.
        verifyNoInteractions(client);
    }

    @Test
    void callerSuppliedTimestampWins() {
        OpenWeatherClient client = mock(OpenWeatherClient.class);
        when(client.currentCondition(BLR_LAT, BLR_LNG)).thenReturn(Optional.of("rain"));
        WeatherEnricher enricher = new WeatherEnricher(client);

        // Caller sent a timestamp but no weather: we enrich weather yet keep their timestamp.
        RequestContext in = new RequestContext("2026-07-09T21:30:00+05:30", null, "high");
        RequestContext out = enricher.enrich(in, BLR_LAT, BLR_LNG);

        assertThat(out.timestamp()).isEqualTo("2026-07-09T21:30:00+05:30");
        assertThat(out.weather()).isEqualTo("rain");
        assertThat(out.trafficDensity()).isEqualTo("high");
    }

    @Test
    void fallsBackToUnsetWeatherWhenOpenWeatherUnavailable() {
        OpenWeatherClient client = mock(OpenWeatherClient.class);
        when(client.currentCondition(anyDouble(), anyDouble())).thenReturn(Optional.empty());
        WeatherEnricher enricher = new WeatherEnricher(client);

        RequestContext in = new RequestContext("2026-07-09T21:30:00+05:30", null, "high");
        RequestContext out = enricher.enrich(in, BLR_LAT, BLR_LNG);

        // Weather stays unset -> ai-service applies its synthetic default. Request is NOT failed.
        assertThat(out.weather()).isNull();
        assertThat(out.trafficDensity()).isEqualTo("high");
        // Caller-supplied timestamp is preserved even on the weather-unavailable path.
        assertThat(out.timestamp()).isEqualTo("2026-07-09T21:30:00+05:30");
    }

    @Test
    void handlesNullContext() {
        OpenWeatherClient client = mock(OpenWeatherClient.class);
        when(client.currentCondition(BLR_LAT, BLR_LNG)).thenReturn(Optional.of("storm"));
        WeatherEnricher enricher = new WeatherEnricher(client);

        RequestContext out = enricher.enrich(null, BLR_LAT, BLR_LNG);

        assertThat(out).isNotNull();
        assertThat(out.weather()).isEqualTo("storm");
        assertThat(out.trafficDensity()).isNull();
        // Phase 7 fix: a defaulted timestamp is always present so the ai-service never 422s.
        assertValidDefaultedTimestamp(out.timestamp());
    }

    @Test
    void enrichedContextAlwaysHasTimestampWhenCallerOmitsIt() {
        // Reproduces the reported regression: caller sends NO context (Android always does) and
        // OpenWeather succeeds -> the old code built {weather, timestamp:null} -> ai-service 422.
        OpenWeatherClient client = mock(OpenWeatherClient.class);
        when(client.currentCondition(anyDouble(), anyDouble())).thenReturn(Optional.of("clear"));
        WeatherEnricher enricher = new WeatherEnricher(client);

        RequestContext out = enricher.enrichForPoints(null, List.of(new Point("seg", BLR_LAT, BLR_LNG)));

        assertThat(out).isNotNull();
        assertThat(out.weather()).isEqualTo("clear");
        assertValidDefaultedTimestamp(out.timestamp());
    }

    @Test
    void doesNotFetchWhenCoordinatesMissing() {
        OpenWeatherClient client = mock(OpenWeatherClient.class);
        WeatherEnricher enricher = new WeatherEnricher(client);

        RequestContext in = new RequestContext(null, null, null);
        RequestContext out = enricher.enrich(in, null, null);

        // We never hit OpenWeather when we have no coordinates...
        verify(client, never()).currentCondition(anyDouble(), anyDouble());
        // ...but we still guarantee a timestamp so the ai-service accepts the context.
        assertValidDefaultedTimestamp(out.timestamp());
    }

    @Test
    void enrichForPointsUsesFirstUsablePoint() {
        OpenWeatherClient client = mock(OpenWeatherClient.class);
        when(client.currentCondition(BLR_LAT, BLR_LNG)).thenReturn(Optional.of("cloudy"));
        WeatherEnricher enricher = new WeatherEnricher(client);

        List<Point> points = List.of(
                new Point("seg_a", BLR_LAT, BLR_LNG),
                new Point("seg_b", 12.98, 77.60));
        RequestContext out = enricher.enrichForPoints(new RequestContext(null, null, null), points);

        assertThat(out.weather()).isEqualTo("cloudy");
        assertValidDefaultedTimestamp(out.timestamp());
        // Only one (cached) lookup per request — the first usable point.
        verify(client).currentCondition(BLR_LAT, BLR_LNG);
        verify(client, never()).currentCondition(12.98, 77.60);
    }

    @Test
    void enrichForPointsSkipsPointsWithoutCoordinates() {
        OpenWeatherClient client = mock(OpenWeatherClient.class);
        when(client.currentCondition(BLR_LAT, BLR_LNG)).thenReturn(Optional.of("clear"));
        WeatherEnricher enricher = new WeatherEnricher(client);

        List<Point> points = List.of(
                new Point("seg_missing", null, null),
                new Point("seg_ok", BLR_LAT, BLR_LNG));
        RequestContext out = enricher.enrichForPoints(new RequestContext(null, null, null), points);

        assertThat(out.weather()).isEqualTo("clear");
        assertValidDefaultedTimestamp(out.timestamp());
        verify(client).currentCondition(BLR_LAT, BLR_LNG);
    }

    @Test
    void enrichForPointsKeepsCallerWeather() {
        OpenWeatherClient client = mock(OpenWeatherClient.class);
        WeatherEnricher enricher = new WeatherEnricher(client);

        RequestContext in = new RequestContext(null, "rain", null);
        RequestContext out = enricher.enrichForPoints(in, List.of(new Point("s", BLR_LAT, BLR_LNG)));

        assertThat(out.weather()).isEqualTo("rain");
        // Caller weather wins (no OpenWeather call), but a timestamp is still defaulted in.
        assertValidDefaultedTimestamp(out.timestamp());
        verifyNoInteractions(client);
    }

    /**
     * Assert a defaulted timestamp is a valid ISO-8601 offset datetime near "now". We tolerate a
     * wide window (10 minutes) so the test is robust regardless of the runner's wall clock / zone;
     * the point is that a parseable timestamp is present, not its exact value.
     */
    private static void assertValidDefaultedTimestamp(String timestamp) {
        assertThat(timestamp).as("enriched context must carry a timestamp").isNotBlank();
        OffsetDateTime parsed = OffsetDateTime.parse(timestamp);
        long now = OffsetDateTime.now(ZoneOffset.UTC).toEpochSecond();
        long ts = parsed.toEpochSecond();
        assertThat(Math.abs(now - ts)).as("defaulted timestamp should be ~now").isLessThan(600);
    }
}
