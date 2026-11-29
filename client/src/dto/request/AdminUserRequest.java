package dto.request;

import dto.type.DtoType;
import java.util.UUID;

public class AdminUserRequest extends DTO {
    private final String requestId;
    private final int userId;

    public AdminUserRequest(DtoType type, String requestId, int userId) {
        super(type);
        if (type != DtoType.ADMIN_USER_LIST && type != DtoType.ADMIN_USER_DELETE
                && type != DtoType.ADMIN_USER_RESTORE) {
            throw new IllegalArgumentException("Unsupported user request type");
        }
        this.requestId = UUID.fromString(requestId).toString();
        this.userId = userId;
    }

    @Override public String toString() {
        return super.toString() + requestId
                + (getType() == DtoType.ADMIN_USER_LIST ? "" : "," + userId);
    }
}
