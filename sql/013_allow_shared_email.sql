USE java_chat;

-- 003_email_recovery.sql에서 만든 이메일 고유 제약을 제거한다.
-- 가입 시 이메일 인증은 계속 필요하며, 아이디와 닉네임의 고유 제약은 유지한다.
ALTER TABLE users
    DROP INDEX uq_users_email,
    ADD INDEX idx_users_email (email);
