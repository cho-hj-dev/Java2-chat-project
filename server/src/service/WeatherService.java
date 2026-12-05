package service;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

public class WeatherService {

    // 첫 화면은 서울 날씨를 표시한다.
    private static final double SEOUL_LATITUDE = 37.5665;
    private static final double SEOUL_LONGITUDE = 126.9780;

    // 같은 좌표의 조회 결과는 10분 동안 재사용한다.
    private static final Duration CACHE_TIME = Duration.ofMinutes(10);

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private final Map<String, CachedWeather> cache = new HashMap<>();

    private record CachedWeather(WeatherInfo weather, Instant at) {}
    public record Location(String name, double latitude, double longitude) {}

    // 로비 화면에 표시할 값만 담는다.
    public record WeatherInfo(
            String city, double temperature, String description) {
    }

    public synchronized WeatherInfo getCurrentWeather()
            throws IOException, InterruptedException {
        return getWeather(SEOUL_LATITUDE, SEOUL_LONGITUDE, "서울");
    }

    public synchronized WeatherInfo getWeather(double latitude, double longitude,
            String locationName) throws IOException, InterruptedException {
        if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90
                || !Double.isFinite(longitude) || longitude < -180 || longitude > 180
                || locationName == null || locationName.isBlank()
                || locationName.length() > 120) {
            throw new IllegalArgumentException("잘못된 지역 좌표입니다.");
        }

        // 최근 조회한 날씨가 있으면 외부 API를 다시 호출하지 않는다.
        String cacheKey = latitude + "," + longitude;
        CachedWeather cached = cache.get(cacheKey);
        if (cached != null && Instant.now().isBefore(cached.at().plus(CACHE_TIME))) {
            WeatherInfo value = cached.weather();
            return new WeatherInfo(locationName, value.temperature(), value.description());
        }

        String apiKey = System.getenv("OPENWEATHER_API_KEY");
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException(
                    "OPENWEATHER_API_KEY 환경 변수가 없습니다.");
        }

        // API 키는 서버에서만 사용하며 요청 URL을 로그에 출력하지 않는다.
        String url = "https://api.openweathermap.org/data/2.5/weather"
                + "?lat=" + latitude
                + "&lon=" + longitude
                + "&units=metric"
                + "&lang=kr"
                + "&appid=" + URLEncoder.encode(
                        apiKey, StandardCharsets.UTF_8);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(8))
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        if (response.statusCode() != 200) {
            throw new IOException(
                    "날씨 API 요청 실패: HTTP " + response.statusCode());
        }

        try {
            // JSON 응답에서 지역명·기온·날씨 설명을 꺼낸다.
            JsonObject root =
                    JsonParser.parseString(response.body()).getAsJsonObject();

            double temperature = root.getAsJsonObject("main")
                    .get("temp").getAsDouble();
            String description = root.getAsJsonArray("weather")
                    .get(0).getAsJsonObject()
                    .get("description").getAsString();

            WeatherInfo result =
                    new WeatherInfo(locationName, temperature, description);

            if (cache.size() >= 50) cache.clear();
            cache.put(cacheKey, new CachedWeather(result, Instant.now()));
            return result;
        } catch (RuntimeException exception) {
            throw new IOException(
                    "날씨 API의 JSON 응답을 해석하지 못했습니다.",
                    exception);
        }
    }

    public List<Location> searchLocations(String keyword)
            throws IOException, InterruptedException {
        if (keyword == null || keyword.trim().length() < 2
                || keyword.length() > 80 || keyword.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("검색어를 확인하세요.");
        }
        String apiKey = System.getenv("OPENWEATHER_API_KEY");
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("OPENWEATHER_API_KEY 환경 변수가 없습니다.");
        }
        String url = "https://api.openweathermap.org/geo/1.0/direct?q="
                + URLEncoder.encode(keyword.trim(), StandardCharsets.UTF_8)
                + "&limit=5&appid="
                + URLEncoder.encode(apiKey, StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url)).timeout(Duration.ofSeconds(8)).GET().build();
        HttpResponse<String> response = httpClient.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new IOException("지역 검색 실패: HTTP " + response.statusCode());
        }
        try {
            JsonArray items = JsonParser.parseString(response.body()).getAsJsonArray();
            List<Location> locations = new ArrayList<>();
            for (int i = 0; i < items.size(); i++) {
                JsonObject item = items.get(i).getAsJsonObject();
                String name = item.get("name").getAsString();
                if (item.has("local_names") && item.get("local_names").isJsonObject()) {
                    JsonObject names = item.getAsJsonObject("local_names");
                    if (names.has("ko") && !names.get("ko").isJsonNull()) {
                        name = names.get("ko").getAsString();
                    }
                }
                String label = name;
                if (item.has("state") && !item.get("state").isJsonNull()) {
                    label += ", " + item.get("state").getAsString();
                }
                label += " (" + item.get("country").getAsString() + ")";
                locations.add(new Location(label,
                        item.get("lat").getAsDouble(), item.get("lon").getAsDouble()));
            }
            return locations;
        } catch (RuntimeException exception) {
            throw new IOException("지역 검색 응답을 읽지 못했습니다.", exception);
        }
    }

    // 서버 채팅 기능에 연결하기 전에 API 호출만 시험한다.
    public static void main(String[] args) {
        try {
            WeatherInfo weather =
                    new WeatherService().getCurrentWeather();

            System.out.printf(
                    "지역: %s / 기온: %.1f°C / 날씨: %s%n",
                    weather.city(),
                    weather.temperature(),
                    weather.description());
        } catch (Exception exception) {
            System.err.println(exception.getMessage());
        }
    }
}
