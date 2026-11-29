package dao;

import db.DBConnection;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 관리자용 메시지 목록과 단일 메시지 삭제. */
public class AdminMessageDao {
    public record MessageRow(long id, String sender, String type,
            String preview, LocalDateTime sentAt) {}

    public List<MessageRow> findRecent(String roomName) throws SQLException {
        String sql = """
                SELECT m.message_id, u.nickname AS sender_name,
                       m.message_type, m.sent_at,
                       CASE
                           WHEN m.message_type = 'FILE'
                               THEN CONCAT('[파일] ', COALESCE(a.original_name, ''))
                           WHEN m.message_type = 'IMAGE' THEN '[그림]'
                           WHEN m.message_type = 'EMOTICON' THEN '[이모티콘]'
                           ELSE LEFT(m.content, 120)
                       END AS preview
                FROM chat_messages m
                JOIN chat_rooms r ON r.room_id = m.room_id
                JOIN users u ON u.user_id = m.sender_user_id
                LEFT JOIN chat_attachments a ON a.message_id = m.message_id
                WHERE r.room_name = ?
                ORDER BY m.message_id DESC
                LIMIT 100
                """;
        List<MessageRow> rows = new ArrayList<>();
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, roomName);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    rows.add(new MessageRow(result.getLong("message_id"),
                            result.getString("sender_name"),
                            result.getString("message_type"),
                            result.getString("preview"),
                            result.getTimestamp("sent_at").toLocalDateTime()));
                }
            }
        }
        return rows;
    }

    public boolean delete(String roomName, long messageId) throws SQLException {
        String sql = """
                DELETE m FROM chat_messages m
                JOIN chat_rooms r ON r.room_id = m.room_id
                WHERE r.room_name = ? AND m.message_id = ?
                """;
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, roomName);
            statement.setLong(2, messageId);
            return statement.executeUpdate() == 1;
        }
    }
}
