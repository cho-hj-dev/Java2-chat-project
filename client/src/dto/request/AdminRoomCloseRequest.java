package dto.request;

import dto.type.DtoType;
import java.util.UUID;

public class AdminRoomCloseRequest extends DTO {
    private final String requestId;
    private final long roomId;

    public AdminRoomCloseRequest(String requestId, long roomId) {
        super(DtoType.ADMIN_ROOM_CLOSE);
        if (roomId <= 0) throw new IllegalArgumentException("Invalid room ID");
        this.requestId = UUID.fromString(requestId).toString();
        this.roomId = roomId;
    }

    @Override public String toString() {
        return super.toString() + requestId + "," + roomId;
    }
}
