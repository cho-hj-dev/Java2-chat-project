package view.frame;

import app.Application;
import dto.request.AdminRoomListRequest;
import dto.request.AdminRoomMembersRequest;
import dto.request.AdminRoomCloseRequest;
import dto.request.AdminRoomReopenRequest;
import dto.request.AdminMessageListRequest;
import dto.request.AdminMessageDeleteRequest;
import dto.request.AdminWordRequest;
import dto.request.AdminUserRequest;
import dto.type.DtoType;
import java.awt.BorderLayout;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JComboBox;
import javax.swing.JList;
import javax.swing.DefaultListModel;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;

/** 서버의 관리자 권한 확인 응답을 받은 뒤 여는 관리 화면. */
public class AdminFrame extends JFrame {
    private final DefaultTableModel rooms = readOnlyModel(
            "방 ID", "방 이름", "종류", "생성 시각", "참여 인원", "입장 중", "상태");
    private final DefaultTableModel members = readOnlyModel(
            "아이디", "닉네임", "참여 시각", "현재 방 입장");
    private final JTable roomTable = new JTable(rooms);
    private final JLabel roomStatus = new JLabel("채팅방 조회 준비 중");
    private final DefaultTableModel messages = readOnlyModel(
            "메시지 ID", "보낸 사람", "종류", "내용", "전송 시각");
    private final JTable messageTable = new JTable(messages);
    private final JComboBox<String> messageRoom = new JComboBox<>(
            new String[] {"Lobby"});
    private final JLabel messageStatus = new JLabel("메시지 조회 준비 중");
    private String messageRequestId;
    private String deleteRequestId;
    private final DefaultListModel<String> wordModel = new DefaultListModel<>();
    private final JList<String> wordList = new JList<>(wordModel);
    private final JTextField wordInput = new JTextField(14);
    private String wordRequestId;
    private String wordChangeId;
    private String roomRequestId;
    private String memberRequestId;
    private String closeRequestId;
    private String reopenRequestId;
    private final DefaultTableModel users = readOnlyModel(
            "회원 ID", "아이디", "닉네임", "권한", "가입 시각", "삭제 시각");
    private final JTable userTable = new JTable(users);
    private final JLabel userStatus = new JLabel("회원 조회 준비 중");
    private String userRequestId;
    private String userChangeId;

    public AdminFrame(JFrame owner) {
        super("관리자 화면");
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        JPanel content = new JPanel(new BorderLayout(0, 12));
        content.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        content.add(new JLabel("관리자 기능", SwingConstants.CENTER),
                BorderLayout.NORTH);

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("채팅방", createRoomsPanel());
        tabs.addTab("메시지", createMessagesPanel());
        tabs.addTab("회원", createUsersPanel());
        tabs.addChangeListener(e -> {
            if (tabs.getSelectedIndex() == 1) {
                refreshMessages();
                refreshWords();
            } else if (tabs.getSelectedIndex() == 2) {
                refreshUsers();
            }
        });
        content.add(tabs, BorderLayout.CENTER);
        setContentPane(content);

        addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) {
                if (Application.adminFrame == AdminFrame.this) {
                    Application.adminFrame = null;
                }
            }
        });
        setSize(850, 560);
        setLocationRelativeTo(owner);
        SwingUtilities.invokeLater(this::refreshRooms);
    }

    private static DefaultTableModel readOnlyModel(String... columns) {
        return new DefaultTableModel(columns, 0) {
            @Override public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
    }

    private JPanel createRoomsPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        JButton refresh = new JButton("새로고침");
        refresh.addActionListener(e -> refreshRooms());
        JButton closeRoom = new JButton("선택한 방 강제종료");
        closeRoom.addActionListener(e -> closeSelectedRoom());
        JButton reopenRoom = new JButton("선택한 방 재개");
        reopenRoom.addActionListener(e -> reopenSelectedRoom());
        JPanel top = new JPanel(new BorderLayout());
        top.add(new JLabel("방을 선택하면 DB 참여자 목록이 표시됩니다."),
                BorderLayout.CENTER);
        JPanel actions = new JPanel();
        actions.add(refresh);
        actions.add(closeRoom);
        actions.add(reopenRoom);
        top.add(actions, BorderLayout.EAST);
        panel.add(top, BorderLayout.NORTH);

        roomTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        roomTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) loadSelectedMembers();
        });
        JScrollPane roomScroll = new JScrollPane(roomTable);
        roomScroll.setBorder(BorderFactory.createTitledBorder("채팅방"));
        JScrollPane memberScroll = new JScrollPane(new JTable(members));
        memberScroll.setBorder(BorderFactory.createTitledBorder("참여자"));
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                roomScroll, memberScroll);
        split.setResizeWeight(0.55);
        panel.add(split, BorderLayout.CENTER);
        panel.add(roomStatus, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel createMessagesPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        JPanel top = new JPanel();
        top.add(new JLabel("채팅방"));
        messageRoom.addActionListener(e -> {
            refreshMessages();
            refreshWords();
        });
        top.add(messageRoom);
        JButton refresh = new JButton("새로고침");
        refresh.addActionListener(e -> refreshMessages());
        top.add(refresh);
        JButton delete = new JButton("선택한 메시지 삭제");
        delete.addActionListener(e -> deleteSelectedMessage());
        top.add(delete);
        panel.add(top, BorderLayout.NORTH);
        messageTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                new JScrollPane(messageTable), createWordPanel());
        split.setResizeWeight(0.7);
        panel.add(split, BorderLayout.CENTER);
        panel.add(messageStatus, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel createWordPanel() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createTitledBorder("이 방의 금칙어"));
        panel.add(new JScrollPane(wordList), BorderLayout.CENTER);
        JPanel actions = new JPanel();
        actions.add(wordInput);
        JButton add = new JButton("등록");
        add.addActionListener(e -> changeWord(true));
        actions.add(add);
        JButton remove = new JButton("선택 삭제");
        remove.addActionListener(e -> changeWord(false));
        actions.add(remove);
        panel.add(actions, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel createUsersPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        JPanel actions = new JPanel();
        JButton refresh = new JButton("새로고침");
        refresh.addActionListener(e -> refreshUsers());
        actions.add(refresh);
        JButton delete = new JButton("선택 회원 삭제");
        delete.addActionListener(e -> changeSelectedUser(true));
        actions.add(delete);
        JButton restore = new JButton("선택 회원 복구");
        restore.addActionListener(e -> changeSelectedUser(false));
        actions.add(restore);
        panel.add(actions, BorderLayout.NORTH);
        userTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        panel.add(new JScrollPane(userTable), BorderLayout.CENTER);
        panel.add(userStatus, BorderLayout.SOUTH);
        return panel;
    }

    private void refreshUsers() {
        if (!isDisplayable()) return;
        users.setRowCount(0);
        userRequestId = UUID.randomUUID().toString();
        userStatus.setText("회원 조회 중...");
        if (Application.sender == null || !Application.sender.sendMessage(
                new AdminUserRequest(DtoType.ADMIN_USER_LIST, userRequestId, 0))) {
            userRequestId = null;
            userStatus.setText("회원 조회 요청을 보내지 못했습니다.");
        }
    }

    private void changeSelectedUser(boolean delete) {
        int selected = userTable.getSelectedRow();
        if (selected < 0 || userChangeId != null) return;
        int id = ((Number) userTable.getValueAt(selected, 0)).intValue();
        String loginId = (String) userTable.getValueAt(selected, 1);
        boolean deleted = !"-".equals(userTable.getValueAt(selected, 5));
        if (deleted == delete) {
            userStatus.setText(delete ? "이미 삭제된 회원입니다." : "삭제되지 않은 회원입니다.");
            return;
        }
        if (delete && Application.me != null
                && loginId.equals(Application.me.getId())) {
            userStatus.setText("본인 계정은 삭제할 수 없습니다.");
            return;
        }
        int answer = JOptionPane.showConfirmDialog(this,
                loginId + " 회원을 " + (delete ? "삭제" : "복구") + "하시겠습니까?"
                        + (delete ? "\n삭제 후에는 로그인할 수 없습니다." : ""),
                "회원 " + (delete ? "삭제" : "복구"),
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (answer != JOptionPane.YES_OPTION) return;
        userChangeId = UUID.randomUUID().toString();
        userStatus.setText("회원 상태 변경 중...");
        if (Application.sender == null || !Application.sender.sendMessage(
                new AdminUserRequest(delete ? DtoType.ADMIN_USER_DELETE
                        : DtoType.ADMIN_USER_RESTORE, userChangeId, id))) {
            userChangeId = null;
            userStatus.setText("회원 변경 요청을 보내지 못했습니다.");
        }
    }

    public void addUser(String message) {
        String[] fields = message.split(",", -1);
        if (fields.length != 7 || !fields[0].equals(userRequestId)) return;
        users.addRow(new Object[] {Integer.parseInt(fields[1]),
                decode(fields[2]), decode(fields[3]), fields[4],
                fields[5].replace('T', ' '), fields[6].replace('T', ' ')});
    }

    public void finishUsers(String message) {
        String[] fields = message.split(",", -1);
        if (fields.length != 2 || !fields[0].equals(userRequestId)) return;
        userRequestId = null;
        userStatus.setText("OK".equals(fields[1])
                ? "회원 " + users.getRowCount() + "명 조회 완료"
                : "회원 조회 거부 또는 오류: " + fields[1]);
    }

    public void finishUserChange(String message) {
        String[] fields = message.split(",", -1);
        if (fields.length != 2 || !fields[0].equals(userChangeId)) return;
        userChangeId = null;
        if ("OK".equals(fields[1])) refreshUsers();
        else userStatus.setText("회원 변경 거부 또는 오류: " + fields[1]);
    }

    private void refreshWords() {
        if (!isDisplayable() || messageRoom.getSelectedItem() == null) return;
        wordModel.clear();
        wordRequestId = UUID.randomUUID().toString();
        if (Application.sender == null || !Application.sender.sendMessage(
                new AdminWordRequest(DtoType.ADMIN_WORD_LIST, wordRequestId,
                        (String) messageRoom.getSelectedItem(), null))) {
            wordRequestId = null;
            messageStatus.setText("금칙어 조회 요청을 보내지 못했습니다.");
        }
    }

    private void changeWord(boolean add) {
        if (wordChangeId != null || messageRoom.getSelectedItem() == null) return;
        String word = add ? wordInput.getText().trim() : wordList.getSelectedValue();
        if (word == null || word.isBlank() || word.length() > 100) return;
        wordChangeId = UUID.randomUUID().toString();
        if (Application.sender == null || !Application.sender.sendMessage(
                new AdminWordRequest(add ? DtoType.ADMIN_WORD_ADD
                        : DtoType.ADMIN_WORD_REMOVE, wordChangeId,
                        (String) messageRoom.getSelectedItem(), word))) {
            wordChangeId = null;
            messageStatus.setText("금칙어 변경 요청을 보내지 못했습니다.");
        }
    }

    public void addWord(String message) {
        String[] fields = message.split(",", -1);
        if (fields.length == 2 && fields[0].equals(wordRequestId)) {
            wordModel.addElement(decode(fields[1]));
        }
    }

    public void finishWords(String message) {
        String[] fields = message.split(",", -1);
        if (fields.length != 2 || !fields[0].equals(wordRequestId)) return;
        wordRequestId = null;
        if (!"OK".equals(fields[1])) {
            messageStatus.setText("금칙어 조회 거부 또는 오류: " + fields[1]);
        }
    }

    public void finishWordChange(String message) {
        String[] fields = message.split(",", -1);
        if (fields.length != 2 || !fields[0].equals(wordChangeId)) return;
        wordChangeId = null;
        if ("OK".equals(fields[1])) {
            wordInput.setText("");
            refreshWords();
        } else {
            messageStatus.setText("금칙어 변경 거부 또는 오류: " + fields[1]);
        }
    }

    private void refreshMessages() {
        if (!isDisplayable() || messageRoom.getSelectedItem() == null) return;
        messages.setRowCount(0);
        messageRequestId = UUID.randomUUID().toString();
        messageStatus.setText("메시지 조회 중...");
        if (Application.sender == null || !Application.sender.sendMessage(
                new AdminMessageListRequest(messageRequestId,
                        (String) messageRoom.getSelectedItem()))) {
            messageRequestId = null;
            messageStatus.setText("조회 요청을 보내지 못했습니다.");
        }
    }

    private void deleteSelectedMessage() {
        int selected = messageTable.getSelectedRow();
        if (selected < 0 || deleteRequestId != null) return;
        long id = ((Number) messageTable.getValueAt(selected, 0)).longValue();
        String roomName = (String) messageRoom.getSelectedItem();
        int answer = JOptionPane.showConfirmDialog(this,
                "[" + roomName + "] 메시지 #" + id + "을 삭제하시겠습니까?\n"
                        + "DB와 참여자의 채팅 화면에서 삭제됩니다.",
                "메시지 삭제", JOptionPane.YES_NO_OPTION,
                JOptionPane.WARNING_MESSAGE);
        if (answer != JOptionPane.YES_OPTION) return;
        deleteRequestId = UUID.randomUUID().toString();
        messageStatus.setText("메시지 삭제 중...");
        if (Application.sender == null || !Application.sender.sendMessage(
                new AdminMessageDeleteRequest(deleteRequestId, roomName, id))) {
            deleteRequestId = null;
            messageStatus.setText("삭제 요청을 보내지 못했습니다.");
        }
    }

    public void addMessage(String message) {
        String[] fields = message.split(",", -1);
        if (fields.length != 6 || !fields[0].equals(messageRequestId)) return;
        messages.addRow(new Object[] {Long.parseLong(fields[1]),
                decode(fields[2]), fields[3], decode(fields[4]),
                fields[5].replace('T', ' ')});
    }

    public void finishMessages(String message) {
        String[] fields = message.split(",", -1);
        if (fields.length != 2 || !fields[0].equals(messageRequestId)) return;
        messageRequestId = null;
        messageStatus.setText("OK".equals(fields[1])
                ? "최근 메시지 " + messages.getRowCount() + "건 조회 완료"
                : "메시지 조회 거부 또는 오류: " + fields[1]);
    }

    public void finishDeleteMessage(String message) {
        String[] fields = message.split(",", -1);
        if (fields.length != 2 || !fields[0].equals(deleteRequestId)) return;
        deleteRequestId = null;
        if ("OK".equals(fields[1])) refreshMessages();
        else messageStatus.setText("메시지 삭제 거부 또는 오류: " + fields[1]);
    }

    public void refreshRooms() {
        if (!isDisplayable()) return;
        rooms.setRowCount(0);
        members.setRowCount(0);
        memberRequestId = null;
        roomRequestId = UUID.randomUUID().toString();
        roomStatus.setText("채팅방 조회 중...");
        if (Application.sender == null || !Application.sender.sendMessage(
                new AdminRoomListRequest(roomRequestId))) {
            roomRequestId = null;
            roomStatus.setText("조회 요청을 보내지 못했습니다.");
        }
    }

    private void loadSelectedMembers() {
        members.setRowCount(0);
        memberRequestId = null;
        int selected = roomTable.getSelectedRow();
        if (selected < 0 || !isDisplayable()) return;
        long roomId = ((Number) roomTable.getValueAt(selected, 0)).longValue();
        memberRequestId = UUID.randomUUID().toString();
        if (Application.sender == null || !Application.sender.sendMessage(
                new AdminRoomMembersRequest(memberRequestId, roomId))) {
            memberRequestId = null;
            roomStatus.setText("참여자 조회 요청을 보내지 못했습니다.");
        }
    }

    private void closeSelectedRoom() {
        int selected = roomTable.getSelectedRow();
        if (selected < 0 || closeRequestId != null || reopenRequestId != null) return;
        if (!"운영 중".equals(roomTable.getValueAt(selected, 6))) return;
        long roomId = ((Number) roomTable.getValueAt(selected, 0)).longValue();
        String roomName = (String) roomTable.getValueAt(selected, 1);
        int answer = JOptionPane.showConfirmDialog(this,
                "[" + roomName + "] 방을 강제로 종료하시겠습니까?\n"
                + "현재 입장자는 퇴장하고, 재개 전까지 일반 사용자에게 방이 보이지 않습니다.\n"
                + "방과 대화 기록은 DB에 남습니다.",
                "채팅방 강제종료", JOptionPane.YES_NO_OPTION,
                JOptionPane.WARNING_MESSAGE);
        if (answer != JOptionPane.YES_OPTION) return;
        closeRequestId = UUID.randomUUID().toString();
        roomStatus.setText("채팅방 강제종료 처리 중...");
        if (Application.sender == null || !Application.sender.sendMessage(
                new AdminRoomCloseRequest(closeRequestId, roomId))) {
            closeRequestId = null;
            roomStatus.setText("강제종료 요청을 보내지 못했습니다.");
        }
    }

    public void finishClose(String message) {
        String[] fields = message.split(",", -1);
        if (fields.length != 2 || !fields[0].equals(closeRequestId)) return;
        closeRequestId = null;
        if ("OK".equals(fields[1])) {
            refreshRooms();
        } else {
            roomStatus.setText("강제종료 거부 또는 오류: " + fields[1]);
        }
    }

    private void reopenSelectedRoom() {
        int selected = roomTable.getSelectedRow();
        if (selected < 0 || reopenRequestId != null || closeRequestId != null) return;
        if (!"종료됨".equals(roomTable.getValueAt(selected, 6))) return;
        long roomId = ((Number) roomTable.getValueAt(selected, 0)).longValue();
        String roomName = (String) roomTable.getValueAt(selected, 1);
        int answer = JOptionPane.showConfirmDialog(this,
                "[" + roomName + "] 방을 다시 열겠습니까?\n"
                + "기존 참여자가 방 목록에서 보고 다시 입장할 수 있습니다.",
                "채팅방 재개", JOptionPane.YES_NO_OPTION);
        if (answer != JOptionPane.YES_OPTION) return;
        reopenRequestId = UUID.randomUUID().toString();
        roomStatus.setText("채팅방 재개 처리 중...");
        if (Application.sender == null || !Application.sender.sendMessage(
                new AdminRoomReopenRequest(reopenRequestId, roomId))) {
            reopenRequestId = null;
            roomStatus.setText("재개 요청을 보내지 못했습니다.");
        }
    }

    public void finishReopen(String message) {
        String[] fields = message.split(",", -1);
        if (fields.length != 2 || !fields[0].equals(reopenRequestId)) return;
        reopenRequestId = null;
        if ("OK".equals(fields[1])) {
            refreshRooms();
        } else {
            roomStatus.setText("재개 거부 또는 오류: " + fields[1]);
        }
    }

    private static String decode(String value) {
        return new String(Base64.getDecoder().decode(value),
                StandardCharsets.UTF_8);
    }

    public void addRoom(String message) {
        String[] fields = message.split(",", -1);
        if (fields.length != 8 || !fields[0].equals(roomRequestId)) return;
        String name = decode(fields[2]);
        rooms.addRow(new Object[] {Long.parseLong(fields[1]),
                name, fields[3], fields[4].replace('T', ' '),
                Integer.parseInt(fields[5]), Integer.parseInt(fields[6]),
                "true".equals(fields[7]) ? "종료됨" : "운영 중"});
        if (messageRoom.getItemCount() == 1 || !hasMessageRoom(name)) {
            messageRoom.addItem(name);
        }
    }

    private boolean hasMessageRoom(String name) {
        for (int i = 0; i < messageRoom.getItemCount(); i++) {
            if (name.equals(messageRoom.getItemAt(i))) return true;
        }
        return false;
    }

    public void finishRooms(String message) {
        String[] fields = message.split(",", -1);
        if (fields.length != 2 || !fields[0].equals(roomRequestId)) return;
        roomRequestId = null;
        roomStatus.setText("OK".equals(fields[1])
                ? "채팅방 " + rooms.getRowCount() + "개 조회 완료"
                : "채팅방 조회 거부 또는 오류: " + fields[1]);
    }

    public void addMember(String message) {
        String[] fields = message.split(",", -1);
        if (fields.length != 6 || !fields[0].equals(memberRequestId)) return;
        members.addRow(new Object[] {decode(fields[2]), decode(fields[3]),
                fields[4].replace('T', ' '),
                "true".equals(fields[5]) ? "입장 중" : "미입장"});
    }

    public void finishMembers(String message) {
        String[] fields = message.split(",", -1);
        if (fields.length != 2 || !fields[0].equals(memberRequestId)) return;
        memberRequestId = null;
        roomStatus.setText("OK".equals(fields[1])
                ? "참여자 " + members.getRowCount() + "명 조회 완료"
                : "참여자 조회 거부 또는 오류: " + fields[1]);
    }

}
