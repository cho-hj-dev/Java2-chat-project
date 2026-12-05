USE java_chat;

-- 관리자 강제 종료 시 방·참여 관계·대화 기록을 보존한다.
-- 서버를 새 버전으로 실행하기 전에 한 번 적용한다.
ALTER TABLE chat_rooms
    ADD COLUMN is_closed BOOLEAN NOT NULL DEFAULT FALSE;
