package dto.request;

import dto.type.DtoType;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

public class WeatherRequest extends DTO {
    private final String payload;

    public WeatherRequest() {
        // DTO의 toString()이 "WEATHER:"를 만든다.
        // 날씨 조회는 별도 입력값이 필요하지 않다.
        super(DtoType.WEATHER);
        payload = "";
    }

    public WeatherRequest(double latitude, double longitude, String name) {
        super(DtoType.WEATHER);
        payload = latitude + "," + longitude + "," + Base64.getEncoder()
                .encodeToString(name.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public String toString() {
        return super.toString() + payload;
    }
}
