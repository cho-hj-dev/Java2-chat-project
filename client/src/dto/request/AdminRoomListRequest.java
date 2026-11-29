package dto.request;

import dto.type.DtoType;
import java.util.UUID;

public class AdminRoomListRequest extends DTO {
    private final String requestId;

    public AdminRoomListRequest(String requestId) {
        super(DtoType.ADMIN_ROOM_LIST);
        this.requestId = UUID.fromString(requestId).toString();
    }

    @Override public String toString() {
        return super.toString() + requestId;
    }
}
