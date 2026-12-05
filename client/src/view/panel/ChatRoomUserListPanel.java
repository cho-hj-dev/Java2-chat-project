package view.panel;

import app.Application;
import domain.User;
import view.frame.PublicProfileFrame;
import view.frame.LobbyFrame;
import dto.request.WeatherRequest;
import dto.request.WeatherSearchRequest;

import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JButton;
import javax.swing.SwingConstants;
import javax.swing.BoxLayout;
import javax.swing.JOptionPane;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.ArrayList;
import java.awt.Dimension;
import java.util.List;
import view.style.MessengerTheme;

public class ChatRoomUserListPanel extends JPanel {

    private final JPanel labelPanel = new JPanel();
    private final JLabel label = new JLabel("채팅방 사용자 목록");
    private final JLabel weatherLabel = new JLabel("날씨: 조회 중...");
    private final JButton weatherSearchButton = new JButton("지역 검색");
    private final JFrame owner;

    public ChatRoomUserListPanel(JFrame frame) {
        this.owner = frame;
        setLayout(null);
        MessengerTheme.panel(this);
        MessengerTheme.title(label);
        MessengerTheme.secondary(weatherLabel);
        MessengerTheme.button(weatherSearchButton, false);
        labelPanel.setBackground(MessengerTheme.SURFACE);

        // 로비에서는 제목 공간의 절반을 날씨 표시에 사용한다.
        if (frame instanceof LobbyFrame) {
            label.setBounds(0, 0, 400, 25);
            weatherLabel.setBounds(0, 25, 305, 25);
            add(weatherLabel);
            weatherSearchButton.setBounds(310, 25, 90, 25);
            weatherSearchButton.addActionListener(e -> searchWeather());
            add(weatherSearchButton);
        } else {
            label.setBounds(0, 0, 400, 50);
        }
        add(label);

        labelPanel.setSize(400, 150);
        labelPanel.setLayout(new BoxLayout(labelPanel, BoxLayout.Y_AXIS));

        JScrollPane scrollPane = new JScrollPane(labelPanel);
        MessengerTheme.scroll(scrollPane);
        scrollPane.setBounds(0, 50, 400, 150);
        add(scrollPane);

        frame.add(this);
        setBounds(410, 10, 400, 200);
    }

    // 서버 응답을 받은 뒤 로비의 날씨 문구를 갱신한다.
    public void setWeatherText(String text) {
        weatherLabel.setText(text);
        weatherLabel.setToolTipText(text);
    }

    private void searchWeather() {
        String keyword = JOptionPane.showInputDialog(owner,
                "날씨를 볼 지역명을 입력하세요. (예: 부산, 대전)", "지역 검색",
                JOptionPane.QUESTION_MESSAGE);
        if (keyword == null) return;
        keyword = keyword.trim();
        if (keyword.length() < 2 || keyword.length() > 80) {
            JOptionPane.showMessageDialog(owner, "지역명을 2~80자로 입력하세요.");
            return;
        }
        if (Application.sender == null ||
                !Application.sender.sendMessage(new WeatherSearchRequest(keyword))) {
            JOptionPane.showMessageDialog(owner, "서버 연결을 확인하세요.");
            return;
        }
        weatherSearchButton.setEnabled(false);
        weatherSearchButton.setText("검색 중...");
    }

    public void showWeatherSearchResult(String response) {
        weatherSearchButton.setEnabled(true);
        weatherSearchButton.setText("지역 검색");
        try {
            String[] parts = response.split(",", -1);
            if (parts.length == 0 || !"OK".equals(parts[0])) {
                JOptionPane.showMessageDialog(owner, "지역 검색에 실패했습니다.");
                return;
            }
            if ((parts.length - 1) % 3 != 0) throw new IllegalArgumentException();
            if (parts.length == 1) {
                JOptionPane.showMessageDialog(owner, "검색 결과가 없습니다.");
                return;
            }
            record Location(String name, double latitude, double longitude) {
                @Override public String toString() { return name; }
            }
            List<Location> locations = new ArrayList<>();
            for (int i = 1; i < parts.length; i += 3) {
                locations.add(new Location(new String(Base64.getDecoder().decode(parts[i]),
                        StandardCharsets.UTF_8), Double.parseDouble(parts[i + 1]),
                        Double.parseDouble(parts[i + 2])));
            }
            Location selected = (Location) JOptionPane.showInputDialog(owner,
                    "날씨를 볼 지역을 선택하세요.", "지역 검색 결과",
                    JOptionPane.QUESTION_MESSAGE, null, locations.toArray(), locations.get(0));
            if (selected == null) return;
            if (Application.sender == null || !Application.sender.sendMessage(
                    new WeatherRequest(selected.latitude(), selected.longitude(), selected.name()))) {
                setWeatherText("날씨: 요청 실패");
                return;
            }
            setWeatherText("날씨: 조회 중...");
        } catch (RuntimeException exception) {
            JOptionPane.showMessageDialog(owner, "지역 검색 결과를 표시할 수 없습니다.");
        }
    }

    public void weatherConnectionFailed() {
        weatherSearchButton.setEnabled(false);
        weatherSearchButton.setText("지역 검색");
    }

    public void paintChatUsers(List<User> chatUsers) {
        labelPanel.removeAll();

        for (User user : chatUsers) {
            boolean isMe = Application.me != null
                    && Application.me.getId().equals(user.getId());
            JButton userButton = new JButton(
                    user.getName() + (isMe ? " (나)" : ""));
            MessengerTheme.button(userButton, false);
            userButton.setHorizontalAlignment(SwingConstants.LEFT);
            userButton.setAlignmentX(LEFT_ALIGNMENT);
            userButton.setMaximumSize(new Dimension(Integer.MAX_VALUE, 28));
            userButton.setPreferredSize(new Dimension(380, 28));
            userButton.setToolTipText("프로필 보기: " + user.getName());
            userButton.addActionListener(e -> {
                if (Application.me == null) return;
                PublicProfileFrame current = Application.publicProfileFrame;
                if (current != null && current.isDisplayable()) {
                    if (user.getId().equals(current.targetLoginId())) {
                        current.toFront();
                        return;
                    }
                    current.dispose();
                }
                PublicProfileFrame profile = new PublicProfileFrame(
                        owner, user.getId(), user.getName());
                profile.setVisible(true);
            });
            labelPanel.add(userButton);
        }

        labelPanel.revalidate();
        labelPanel.repaint();
    }
}
