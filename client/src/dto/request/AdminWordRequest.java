package dto.request;

import dto.type.DtoType;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

public class AdminWordRequest extends DTO {
    private final String requestId;
    private final String roomName;
    private final String word;

    public AdminWordRequest(DtoType type, String requestId, String roomName,
            String word) {
        super(type);
        if (type != DtoType.ADMIN_WORD_LIST && type != DtoType.ADMIN_WORD_ADD
                && type != DtoType.ADMIN_WORD_REMOVE) {
            throw new IllegalArgumentException("Invalid word request type");
        }
        this.requestId = UUID.fromString(requestId).toString();
        this.roomName = roomName;
        this.word = word;
    }

    private static String encode(String value) {
        return Base64.getEncoder().encodeToString(
                value.getBytes(StandardCharsets.UTF_8));
    }

    @Override public String toString() {
        return super.toString() + requestId + "," + encode(roomName)
                + (word == null ? "" : "," + encode(word));
    }
}
