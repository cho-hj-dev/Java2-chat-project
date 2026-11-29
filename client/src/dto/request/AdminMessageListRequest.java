package dto.request;

import dto.type.DtoType;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

public class AdminMessageListRequest extends DTO {
    private final String requestId;
    private final String roomName;

    public AdminMessageListRequest(String requestId, String roomName) {
        super(DtoType.ADMIN_MESSAGE_LIST);
        this.requestId = UUID.fromString(requestId).toString();
        this.roomName = roomName;
    }

    @Override public String toString() {
        return super.toString() + requestId + "," + Base64.getEncoder()
                .encodeToString(roomName.getBytes(StandardCharsets.UTF_8));
    }
}
