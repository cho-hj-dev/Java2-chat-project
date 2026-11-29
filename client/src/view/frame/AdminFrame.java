package view.frame;

import app.Application;
import dto.request.AdminRoomListRequest;
import dto.request.AdminRoomMembersRequest;
import dto.request.AdminRoomCloseRequest;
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
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;

/** 서버의 관리자 권한 확인 응답을 받은 뒤 여는 관리 화면. */
public class AdminFrame extends JFrame {
    private final DefaultTableModel rooms = readOnlyModel(
            "방 ID", "방 이름", "종류", "생성 시각", "참여 인원", "입장 중");
    private final DefaultTableModel members = readOnlyModel(
            "아이디", "닉네임", "참여 시각", "현재 방 입장");
    private final JTable roomTable = new JTable(rooms);
    private final JLabel roomStatus = new JLabel("채팅방 조회 준비 중");
    private String roomRequestId;
    private String memberRequestId;
    private String closeRequestId;

    public AdminFrame(JFrame owner) {
        super("관리자 화면");
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        JPanel content = new JPanel(new BorderLayout(0, 12));
        content.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        content.add(new JLabel("관리자 기능", SwingConstants.CENTER),
                BorderLayout.NORTH);

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("채팅방", createRoomsPanel());
        tabs.addTab("메시지", placeholder("메시지 관리"));
        tabs.addTab("회원", placeholder("회원 관리"));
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
        JPanel top = new JPanel(new BorderLayout());
        top.add(new JLabel("방을 선택하면 DB 참여자 목록이 표시됩니다."),
                BorderLayout.CENTER);
        JPanel actions = new JPanel();
        actions.add(refresh);
        actions.add(closeRoom);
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
        if (selected < 0 || closeRequestId != null) return;
        long roomId = ((Number) roomTable.getValueAt(selected, 0)).longValue();
        String roomName = (String) roomTable.getValueAt(selected, 1);
        int answer = JOptionPane.showConfirmDialog(this,
                "[" + roomName + "] 방을 강제로 종료하시겠습니까?\n"
                + "참여자 전원이 나가고 방의 대화 기록도 DB에서 삭제됩니다.",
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

    private static String decode(String value) {
        return new String(Base64.getDecoder().decode(value),
                StandardCharsets.UTF_8);
    }

    public void addRoom(String message) {
        String[] fields = message.split(",", -1);
        if (fields.length != 7 || !fields[0].equals(roomRequestId)) return;
        rooms.addRow(new Object[] {Long.parseLong(fields[1]),
                decode(fields[2]), fields[3], fields[4].replace('T', ' '),
                Integer.parseInt(fields[5]), Integer.parseInt(fields[6])});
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

    private static JPanel placeholder(String title) {
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(new JLabel(title, SwingConstants.CENTER), BorderLayout.CENTER);
        return panel;
    }
}
