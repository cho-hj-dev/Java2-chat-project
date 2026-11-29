package dto.request;

import dto.type.DtoType;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

public class AdminMessageDeleteRequest extends DTO {
    private final String requestId;
    private final String roomName;
    private final long messageId;

    public AdminMessageDeleteRequest(String requestId, String roomName,
            long messageId) {
        super(DtoType.ADMIN_MESSAGE_DELETE);
        this.requestId = UUID.fromString(requestId).toString();
        this.roomName = roomName;
        this.messageId = messageId;
    }

    @Override public String toString() {
        return super.toString() + requestId + "," + Base64.getEncoder()
                .encodeToString(roomName.getBytes(StandardCharsets.UTF_8))
                + "," + messageId;
    }
}
