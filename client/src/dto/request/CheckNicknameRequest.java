package dto.request;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import dto.type.DtoType;

public class CheckNicknameRequest extends DTO {
    private final String nickname;

    public CheckNicknameRequest(String nickname) {
        super(DtoType.CHECK_NICKNAME);
        this.nickname = nickname;
    }

    @Override
    public String toString() {
        return super.toString() + Base64.getEncoder().encodeToString(
                nickname.getBytes(StandardCharsets.UTF_8));
    }
}
