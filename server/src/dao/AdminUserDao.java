package dao;

import db.DBConnection;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 회원 상태 변경은 DB 트랜잭션 안에서 관리자 권한까지 다시 확인한다. */
public class AdminUserDao {
    public record UserRow(int id, String loginId, String nickname,
            String role, LocalDateTime createdAt, LocalDateTime deletedAt) {}

    public enum ChangeResult { OK, DENIED, SELF, LAST_ADMIN, NOT_FOUND, UNCHANGED }

    public List<UserRow> findAll() throws SQLException {
        String sql = """
                SELECT user_id, login_id, nickname, user_role, created_at, deleted_at
                FROM users ORDER BY user_id
                """;
        List<UserRow> rows = new ArrayList<>();
        try (Connection connection = DBConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                var deleted = result.getTimestamp("deleted_at");
                rows.add(new UserRow(result.getInt("user_id"),
                        result.getString("login_id"), result.getString("nickname"),
                        result.getString("user_role"),
                        result.getTimestamp("created_at").toLocalDateTime(),
                        deleted == null ? null : deleted.toLocalDateTime()));
            }
        }
        return rows;
    }

    public ChangeResult change(int actorId, int targetId, boolean delete)
            throws SQLException {
        try (Connection connection = DBConnection.getConnection()) {
            connection.setAutoCommit(false);
            try {
                // 활성 관리자 행 전체를 잠가 동시 삭제에서도 마지막 관리자를 보호한다.
                List<Integer> activeAdmins = new ArrayList<>();
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT user_id FROM users WHERE user_role = 'ADMIN' "
                        + "AND deleted_at IS NULL ORDER BY user_id FOR UPDATE");
                     ResultSet result = statement.executeQuery()) {
                    while (result.next()) activeAdmins.add(result.getInt(1));
                }
                ChangeResult outcome;
                if (!activeAdmins.contains(actorId)) {
                    outcome = ChangeResult.DENIED;
                } else if (delete && actorId == targetId) {
                    outcome = ChangeResult.SELF;
                } else {
                    outcome = changeLocked(connection, targetId, delete, activeAdmins);
                }
                connection.commit();
                return outcome;
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            }
        }
    }

    private ChangeResult changeLocked(Connection connection, int targetId,
            boolean delete, List<Integer> activeAdmins) throws SQLException {
        String role;
        boolean deleted;
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT user_role, deleted_at FROM users WHERE user_id = ? FOR UPDATE")) {
            statement.setInt(1, targetId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) return ChangeResult.NOT_FOUND;
                role = result.getString("user_role");
                deleted = result.getTimestamp("deleted_at") != null;
            }
        }
        if (delete == deleted) return ChangeResult.UNCHANGED;
        if (delete && "ADMIN".equals(role) && activeAdmins.size() <= 1)
            return ChangeResult.LAST_ADMIN;
        String sql = delete
                ? "UPDATE users SET deleted_at = CURRENT_TIMESTAMP(3) WHERE user_id = ?"
                : "UPDATE users SET deleted_at = NULL WHERE user_id = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, targetId);
            return statement.executeUpdate() == 1
                    ? ChangeResult.OK : ChangeResult.NOT_FOUND;
        }
    }
}
