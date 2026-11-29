USE java_chat;

-- 회원의 메시지와 채팅방 참여 기록을 유지하기 위해 행을 삭제하지 않는다.
-- NULL: 정상 회원, 시각이 있으면 관리자에 의해 삭제된 회원.
ALTER TABLE users
    ADD COLUMN deleted_at DATETIME(3) NULL DEFAULT NULL;

CREATE INDEX idx_users_deleted_at ON users (deleted_at);
