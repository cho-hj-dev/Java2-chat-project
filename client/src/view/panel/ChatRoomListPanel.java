package view.panel;

import app.Application;
import domain.ChatRoom;
import dto.request.EnterChatRequest;
import view.frame.ChatFrame;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import view.style.MessengerTheme;

public class ChatRoomListPanel extends JPanel {

    JPanel labelPanel = new JPanel();

    JLabel label = new JLabel("채팅방 목록 (채팅방 이름 클릭 시 채팅방으로 이동)");

    public ChatRoomListPanel(JFrame frame) {
        setLayout(null);
        MessengerTheme.panel(this);
        MessengerTheme.title(label);
        labelPanel.setBackground(MessengerTheme.SURFACE);

        label.setBounds(0, 0, 400, 50);
        add(label);

        labelPanel.setSize(400, 200);
        labelPanel.setLayout(new BoxLayout(labelPanel, BoxLayout.Y_AXIS));

        JScrollPane scrPane = new JScrollPane(labelPanel);
        MessengerTheme.scroll(scrPane);
        scrPane.setBounds(0, 50, 400, 200);
        add(scrPane);

        frame.add(this);

        setBounds(410, 210, 400, 250);
    }

    public void paintChatRoomList() {
        labelPanel.removeAll();

        for (ChatRoom chatRoom : Application.chatRooms) {
            labelPanel.add(roomLabel(chatRoom.getName()));
        }

        labelPanel.revalidate();
        labelPanel.repaint();
    }

    public void addChatRoomLabel(String chatRoomName) {
        labelPanel.add(roomLabel(chatRoomName));

        labelPanel.revalidate();
        labelPanel.repaint();
    }

    private JLabel roomLabel(String chatRoomName) {
        JLabel room = new JLabel("  " + chatRoomName);
        room.setOpaque(true);
        room.setBackground(MessengerTheme.SURFACE);
        room.setForeground(MessengerTheme.TEXT);
        room.setFont(MessengerTheme.BODY_FONT);
        room.setBorder(BorderFactory.createMatteBorder(
                0, 0, 1, 0, MessengerTheme.BORDER));
        room.setAlignmentX(LEFT_ALIGNMENT);
        room.setMaximumSize(new Dimension(Integer.MAX_VALUE, 34));
        room.setPreferredSize(new Dimension(380, 34));
        room.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        room.addMouseListener(new ChatRoomMouseAdapter(chatRoomName));
        return room;
    }

    // 채팅방 레이블을 누르면, 해당 채팅방 접속
    class ChatRoomMouseAdapter extends MouseAdapter {

        String chatRoomName;

        public ChatRoomMouseAdapter(String chatRoomName) {
            this.chatRoomName = chatRoomName;
        }

        @Override public void mouseEntered(MouseEvent event) {
            event.getComponent().setBackground(MessengerTheme.SOFT);
        }

        @Override public void mouseExited(MouseEvent event) {
            event.getComponent().setBackground(MessengerTheme.SURFACE);
        }

        @Override
        public void mouseClicked(MouseEvent e) {
        	ChatPanel openedPanel = Application.chatPanelMap.get(chatRoomName);
        	if (openedPanel != null) {
        	    // X로 숨긴 창은 방을 다시 만들지 않고 화면에 재표시한다.
        	    JFrame openedFrame = openedPanel.getFrame();
        	    openedFrame.setVisible(true);
        	    openedFrame.toFront();
        	    return;
        	}

            ChatFrame chatFrame = new ChatFrame(chatRoomName);
            Application.chatPanelMap.put(chatRoomName, chatFrame.getChatPanel()); // 채팅방 화면 관리
            Application.chatRoomUserListPanelMap.put(chatRoomName, chatFrame.getChatRoomUserListPanel()); // 채팅방 사용자 리스트 관리

            Application.sender.sendMessage(new EnterChatRequest(chatRoomName, Application.me.getId()));
        }
    }
}
