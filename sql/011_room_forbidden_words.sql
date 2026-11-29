USE java_chat;

CREATE TABLE IF NOT EXISTS chat_room_forbidden_words (
    room_id BIGINT NOT NULL,
    word VARCHAR(100) NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (room_id, word),
    CONSTRAINT fk_forbidden_room FOREIGN KEY (room_id)
        REFERENCES chat_rooms(room_id) ON DELETE CASCADE
);
