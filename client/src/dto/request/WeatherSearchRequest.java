package dto.request;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import dto.type.DtoType;

public class WeatherSearchRequest extends DTO {
    private final String keyword;

    public WeatherSearchRequest(String keyword) {
        super(DtoType.WEATHER_SEARCH);
        this.keyword = keyword;
    }

    @Override
    public String toString() {
        return super.toString() + Base64.getEncoder()
                .encodeToString(keyword.getBytes(StandardCharsets.UTF_8));
    }
}
