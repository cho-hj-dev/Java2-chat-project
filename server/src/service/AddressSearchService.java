package service;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

public class AddressSearchService {
    private static final String ENDPOINT =
            "https://www.juso.go.kr/addrlink/addrLinkApi.do";
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).build();

    public record Address(String zipNo, String roadAddress) {}
    public record Result(int totalCount, List<Address> addresses) {}

    public Result search(String keyword, int page)
            throws IOException, InterruptedException {
        String key = System.getenv("JUSO_API_KEY");
        if (key == null || key.isBlank()) {
            throw new IllegalStateException("JUSO_API_KEY is not configured");
        }
        if (keyword == null || keyword.trim().length() < 2
                || keyword.length() > 100 || page < 1 || page > 100) {
            throw new IllegalArgumentException("Invalid address search request");
        }

        // 승인키는 클라이언트에 전달하거나 로그에 출력하지 않는다.
        String url = ENDPOINT
                + "?confmKey=" + URLEncoder.encode(key, StandardCharsets.UTF_8)
                + "&currentPage=" + page
                + "&countPerPage=10"
                + "&keyword=" + URLEncoder.encode(keyword.trim(), StandardCharsets.UTF_8)
                + "&resultType=json";
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(8)).GET().build();
        HttpResponse<String> response = client.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new IOException("Address API HTTP " + response.statusCode());
        }
        try {
            JsonObject results = JsonParser.parseString(response.body())
                    .getAsJsonObject().getAsJsonObject("results");
            JsonObject common = results.getAsJsonObject("common");
            if (!"0".equals(common.get("errorCode").getAsString())) {
                throw new IOException("Address API rejected the request");
            }
            int total = Integer.parseInt(common.get("totalCount").getAsString());
            List<Address> addresses = new ArrayList<>();
            JsonElement juso = results.get("juso");
            JsonArray items = juso != null && juso.isJsonArray()
                    ? juso.getAsJsonArray() : null;
            if (items != null) {
                for (JsonElement item : items) {
                    JsonObject address = item.getAsJsonObject();
                    String zipNo = address.get("zipNo").getAsString();
                    String road = address.has("roadAddrPart1")
                            ? address.get("roadAddrPart1").getAsString()
                            : address.get("roadAddr").getAsString();
                    if (zipNo.matches("[0-9]{5}") && !road.isBlank()
                            && road.length() <= 255) {
                        addresses.add(new Address(zipNo, road));
                    }
                }
            }
            return new Result(total, addresses);
        } catch (RuntimeException e) {
            throw new IOException("Invalid address API response", e);
        }
    }
}
