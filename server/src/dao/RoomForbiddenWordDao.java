package dao;

import db.DBConnection;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class RoomForbiddenWordDao {
    public List<String> find(String roomName) throws SQLException {
        String sql = "SELECT f.word FROM chat_room_forbidden_words f "
                + "JOIN chat_rooms r ON r.room_id=f.room_id "
                + "WHERE r.room_name=? ORDER BY f.word";
        List<String> words = new ArrayList<>();
        try (Connection c = DBConnection.getConnection();
             PreparedStatement s = c.prepareStatement(sql)) {
            s.setString(1, roomName);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) words.add(r.getString(1));
            }
        }
        return words;
    }

    public boolean add(String roomName, String word) throws SQLException {
        String sql = "INSERT IGNORE INTO chat_room_forbidden_words(room_id,word) "
                + "SELECT room_id,? FROM chat_rooms WHERE room_name=?";
        try (Connection c = DBConnection.getConnection();
             PreparedStatement s = c.prepareStatement(sql)) {
            s.setString(1, word);
            s.setString(2, roomName);
            return s.executeUpdate() == 1;
        }
    }

    public boolean remove(String roomName, String word) throws SQLException {
        String sql = "DELETE f FROM chat_room_forbidden_words f "
                + "JOIN chat_rooms r ON r.room_id=f.room_id "
                + "WHERE r.room_name=? AND f.word=?";
        try (Connection c = DBConnection.getConnection();
             PreparedStatement s = c.prepareStatement(sql)) {
            s.setString(1, roomName);
            s.setString(2, word);
            return s.executeUpdate() == 1;
        }
    }
}
