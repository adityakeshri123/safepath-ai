package ai.safepath.roadintelligence.client;

import ai.safepath.roadintelligence.client.OpenWeatherClient.OpenWeatherCondition;
import ai.safepath.roadintelligence.client.OpenWeatherClient.OpenWeatherResponse;
import ai.safepath.roadintelligence.config.WeatherProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link OpenWeatherClient} — the OpenWeather-condition → ai-service-enum mapping
 * and the graceful no-key fallback path. Verifies the mapping only ever produces values in the
 * frozen ai-service weather vocabulary ({@code clear|cloudy|rain|fog|storm}).
 */
class OpenWeatherClientTest {

    /** Weather config with no API key — enrichment is disabled, everything falls back. */
    private static WeatherProperties noKeyProps() {
        return new WeatherProperties(null, null, null, null, null, null, null, null, null, null);
    }

    /** Weather config with a (fake) key so the Bengaluru-scoping path is exercised. */
    private static WeatherProperties keyedProps() {
        return new WeatherProperties("fake-test-key", null, null, null, null, null, null, null, null, null);
    }

    // --- OpenWeather condition-id → ai-service enum mapping ---------------------------------

    @ParameterizedTest
    @CsvSource({
            // Thunderstorm 2xx -> storm
            "200, Thunderstorm, storm",
            "232, Thunderstorm, storm",
            // Drizzle 3xx -> rain
            "300, Drizzle, rain",
            "321, Drizzle, rain",
            // Rain 5xx -> rain
            "500, Rain, rain",
            "504, Rain, rain",
            "531, Rain, rain",
            // Snow 6xx -> rain (wet-road analogue; n/a in Bengaluru)
            "600, Snow, rain",
            "622, Snow, rain",
            // Atmosphere 7xx (mist/fog/haze/smoke/dust) -> fog
            "701, Mist, fog",
            "711, Smoke, fog",
            "721, Haze, fog",
            "741, Fog, fog",
            "781, Tornado, fog",
            // Clear 800 -> clear
            "800, Clear, clear",
            // Clouds 80x -> cloudy
            "801, Clouds, cloudy",
            "804, Clouds, cloudy",
    })
    void mapsConditionIdOntoAiServiceEnum(int id, String main, String expected) {
        assertThat(OpenWeatherClient.mapConditionId(id, main)).isEqualTo(expected);
    }

    @Test
    void unknownIdFallsBackToMainGroup() {
        // Numeric code out of the documented ranges: fall back to the coarse `main` group.
        assertThat(OpenWeatherClient.mapConditionId(0, "Rain")).isEqualTo("rain");
        assertThat(OpenWeatherClient.mapConditionId(9999, "Clouds")).isEqualTo("cloudy");
        assertThat(OpenWeatherClient.mapConditionId(0, "Thunderstorm")).isEqualTo("storm");
        assertThat(OpenWeatherClient.mapConditionId(0, "Fog")).isEqualTo("fog");
    }

    @Test
    void unknownIdAndUnknownMainFallsBackToClear() {
        assertThat(OpenWeatherClient.mapConditionId(0, null)).isEqualTo("clear");
        assertThat(OpenWeatherClient.mapConditionId(0, "somethingWeird")).isEqualTo("clear");
    }

    // --- response-level mapping ------------------------------------------------------------

    @Test
    void mapConditionReadsFirstConditionOfResponse() {
        OpenWeatherResponse response = new OpenWeatherResponse(
                List.of(new OpenWeatherCondition(500, "Rain", "light rain")));
        assertThat(OpenWeatherClient.mapCondition(response)).contains("rain");
    }

    @Test
    void mapConditionEmptyForNullOrEmptyResponse() {
        assertThat(OpenWeatherClient.mapCondition(null)).isEmpty();
        assertThat(OpenWeatherClient.mapCondition(new OpenWeatherResponse(null))).isEmpty();
        assertThat(OpenWeatherClient.mapCondition(new OpenWeatherResponse(List.of()))).isEmpty();
    }

    // --- graceful fallback / scoping (no network) ------------------------------------------

    @Test
    void noApiKeyReturnsEmptyWithoutCallingNetwork() {
        OpenWeatherClient client = new OpenWeatherClient(noKeyProps());
        // Bengaluru coords, but no key -> empty (weather stays unset; synthetic default applies).
        Optional<String> condition = client.currentCondition(12.9716, 77.5946);
        assertThat(condition).isEmpty();
    }

    @Test
    void outsideBengaluruReturnsEmptyWithoutCallingNetwork() {
        OpenWeatherClient client = new OpenWeatherClient(keyedProps());
        // Delhi coords: outside the Bengaluru box -> skipped even with a key (no network call).
        Optional<String> condition = client.currentCondition(28.6139, 77.2090);
        assertThat(condition).isEmpty();
    }
}
