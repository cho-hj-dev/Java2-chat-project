package dto.request;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import dto.type.DtoType;

public class AddressSearchRequest extends DTO {
    private final long requestId;
    private final int page;
    private final String keyword;

    public AddressSearchRequest(long requestId, int page, String keyword) {
        super(DtoType.ADDRESS_SEARCH);
        this.requestId = requestId;
        this.page = page;
        this.keyword = keyword;
    }

    @Override
    public String toString() {
        return super.toString() + requestId + "," + page + ","
                + Base64.getEncoder().encodeToString(
                        keyword.getBytes(StandardCharsets.UTF_8));
    }
}
