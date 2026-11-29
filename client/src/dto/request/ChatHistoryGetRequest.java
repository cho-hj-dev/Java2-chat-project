package dto.request;

import dto.type.DtoType;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

public class ChatHistoryGetRequest extends DTO {
    private final String roomName;

    public ChatHistoryGetRequest(String roomName) {
        super(DtoType.CHAT_HISTORY_GET);
        this.roomName = roomName;
    }

    @Override public String toString() {
        return super.toString() + Base64.getEncoder()
                .encodeToString(roomName.getBytes(StandardCharsets.UTF_8));
    }
}
