package dao;

import db.DBConnection;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 관리자에게 보여줄 채팅방과 DB 참여 관계만 조회한다. */
public class AdminRoomDao {
    public record RoomRow(long id, String name, String type,
            LocalDateTime createdAt, int memberCount) {}
    public record MemberRow(String loginId, String nickname,
            LocalDateTime joinedAt) {}

    public List<RoomRow> findRooms() throws SQLException {
        String sql = """
                SELECT r.room_id, r.room_name, r.room_type, r.created_at,
                       COUNT(m.user_id) AS member_count
                FROM chat_rooms r
                LEFT JOIN chat_room_members m ON m.room_id = r.room_id
                WHERE r.room_name <> 'Lobby'
                GROUP BY r.room_id, r.room_name, r.room_type, r.created_at
                ORDER BY r.room_id DESC
                """;
        List<RoomRow> rows = new ArrayList<>();
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                rows.add(new RoomRow(result.getLong("room_id"),
                        result.getString("room_name"),
                        result.getString("room_type"),
                        result.getTimestamp("created_at").toLocalDateTime(),
                        result.getInt("member_count")));
            }
        }
        return rows;
    }

    public List<MemberRow> findMembers(long roomId) throws SQLException {
        String sql = """
                SELECT u.login_id, u.nickname, m.joined_at
                FROM chat_room_members m
                JOIN users u ON u.user_id = m.user_id
                JOIN chat_rooms r ON r.room_id = m.room_id
                WHERE m.room_id = ? AND r.room_name <> 'Lobby'
                ORDER BY m.joined_at, u.user_id
                """;
        List<MemberRow> rows = new ArrayList<>();
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, roomId);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    rows.add(new MemberRow(result.getString("login_id"),
                            result.getString("nickname"),
                            result.getTimestamp("joined_at").toLocalDateTime()));
                }
            }
        }
        return rows;
    }
}
