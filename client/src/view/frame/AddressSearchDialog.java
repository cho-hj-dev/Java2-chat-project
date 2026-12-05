package view.frame;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;

import javax.swing.*;

import app.Application;
import dto.request.AddressSearchRequest;

class AddressSearchDialog extends JDialog {
    private static final AtomicLong REQUEST_IDS = new AtomicLong();
    private final JTextField keywordField = new JTextField(26);
    private final JButton searchButton = new JButton("검색");
    private final JButton previousButton = new JButton("이전");
    private final JButton nextButton = new JButton("다음");
    private final JButton selectButton = new JButton("선택");
    private final JLabel statusLabel = new JLabel("도로명, 건물명 또는 지번을 입력하세요.");
    private final DefaultListModel<Address> model = new DefaultListModel<>();
    private final JList<Address> resultList = new JList<>(model);
    private final BiConsumer<String, String> onSelect;
    private String searchedKeyword = "";
    private int page;
    private int total;
    private long pendingRequestId;
    private boolean pending;

    private record Address(String zipNo, String roadAddress) {
        @Override
        public String toString() {
            return "[" + zipNo + "] " + roadAddress;
        }
    }

    AddressSearchDialog(JFrame owner, BiConsumer<String, String> onSelect) {
        super(owner, "우편번호 검색", true);
        this.onSelect = onSelect;
        setSize(650, 430);
        setLocationRelativeTo(owner);
        setLayout(new BorderLayout(8, 8));

        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT));
        top.add(new JLabel("주소 검색어"));
        top.add(keywordField);
        top.add(searchButton);
        add(top, BorderLayout.NORTH);

        resultList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        add(new JScrollPane(resultList), BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.add(statusLabel, BorderLayout.NORTH);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        actions.add(previousButton);
        actions.add(nextButton);
        actions.add(selectButton);
        JButton cancelButton = new JButton("닫기");
        cancelButton.addActionListener(e -> dispose());
        actions.add(cancelButton);
        bottom.add(actions, BorderLayout.SOUTH);
        add(bottom, BorderLayout.SOUTH);

        searchButton.addActionListener(e -> search(1));
        keywordField.addActionListener(e -> search(1));
        previousButton.addActionListener(e -> search(page - 1));
        nextButton.addActionListener(e -> search(page + 1));
        selectButton.addActionListener(e -> selectAddress());
        resultList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) updateButtons();
        });
        resultList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) selectAddress();
            }
        });
        updateButtons();
    }

    private void search(int requestedPage) {
        if (pending) return;
        String keyword = keywordField.getText().trim();
        if (keyword.length() < 2 || keyword.length() > 100) {
            statusLabel.setText("검색어를 2~100자로 입력하세요.");
            return;
        }
        if (!keyword.equals(searchedKeyword)) requestedPage = 1;
        if (requestedPage < 1 || requestedPage > 100) return;

        long requestId = REQUEST_IDS.incrementAndGet();
        pending = true;
        pendingRequestId = requestId;
        searchedKeyword = keyword;
        page = requestedPage;
        total = 0;
        model.clear();
        statusLabel.setText("주소 검색 중...");
        updateButtons();
        if (Application.sender == null || !Application.sender.sendMessage(
                new AddressSearchRequest(requestId, page, keyword))) {
            pending = false;
            statusLabel.setText("서버 연결을 확인하세요.");
            updateButtons();
        }
    }

    void showResult(String response) {
        if (!isDisplayable() || !pending) return;
        try {
            String[] parts = response.split(",", -1);
            if (parts.length < 3 || Long.parseLong(parts[0]) != pendingRequestId) return;
            pending = false;
            model.clear();
            total = Integer.parseInt(parts[2]);
            if ("OK".equals(parts[1])) {
                if ((parts.length - 3) % 2 != 0) throw new IllegalArgumentException();
                for (int i = 3; i < parts.length; i += 2) {
                    String road = new String(Base64.getDecoder().decode(parts[i + 1]),
                            StandardCharsets.UTF_8);
                    model.addElement(new Address(parts[i], road));
                }
                statusLabel.setText(total == 0 ? "검색 결과가 없습니다."
                        : model.isEmpty() ? "표시할 수 있는 주소가 없습니다."
                        : "검색 결과 " + total + "건 · " + page + "페이지");
            } else if ("NO_KEY".equals(parts[1])) {
                statusLabel.setText("주소 검색 승인키가 설정되지 않았습니다. 주소를 직접 입력하세요.");
            } else if ("INVALID".equals(parts[1])) {
                statusLabel.setText("검색어를 확인하세요.");
            } else {
                statusLabel.setText("주소 검색에 실패했습니다. 잠시 후 다시 시도하세요.");
            }
        } catch (RuntimeException e) {
            pending = false;
            statusLabel.setText("주소 검색 응답을 읽지 못했습니다.");
        }
        updateButtons();
    }

    void connectionFailed() {
        if (!isDisplayable() || !pending) return;
        pending = false;
        statusLabel.setText("서버 연결이 끊겼습니다.");
        updateButtons();
    }

    private void selectAddress() {
        Address selected = resultList.getSelectedValue();
        if (selected == null) return;
        onSelect.accept(selected.zipNo(), selected.roadAddress());
        dispose();
    }

    private void updateButtons() {
        keywordField.setEnabled(!pending);
        searchButton.setEnabled(!pending);
        previousButton.setEnabled(!pending && page > 1);
        nextButton.setEnabled(!pending && page * 10 < total && page < 100);
        selectButton.setEnabled(!pending && resultList.getSelectedValue() != null);
    }
}
