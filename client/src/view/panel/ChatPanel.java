package view.panel;

import dto.request.GalleryListRequest;
import javax.swing.JTextArea;

import app.Application;
import domain.User;
import dto.request.MessageRequest;
import dto.request.ReplyMessageRequest;
import dto.response.ChatHistoryItem;
import dto.response.ChatSearchItem;
import dto.type.MessageType;
import network.FileUploadClient;
import view.frame.ChatAppearanceDialog;
import view.frame.ChatSearchDialog;
import view.frame.DrawingFrame;
import view.style.ChatAppearance;
import view.style.EmoticonIcons;
import view.style.MessengerTheme;

import java.awt.Color;
import java.awt.Font;
import java.awt.Image;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import javax.imageio.ImageIO;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.JTextPane;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.AttributeSet;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;

import network.FileDownloadClient;
import network.ImageGalleryClient;

public class ChatPanel extends JPanel implements ActionListener {

    private static final int MAX_PNG_BYTES = 256 * 1024;
    private static final String REPLY_ID_ATTRIBUTE = "replyMessageId";
    private static final String REPLY_SENDER_ATTRIBUTE = "replySender";
    private static final String REPLY_TEXT_ATTRIBUTE = "replyText";
    private static final String MENTION_MARKER = "mentionedMe";
    private static final DateTimeFormatter HISTORY_TIME_FORMAT =
            DateTimeFormatter.ofPattern("MM-dd HH:mm");

    private final List<ChatHistoryItem> historyItems = new ArrayList<>();
    private boolean historyLoaded = false;
    
    // 현재 방에서 확인한 파일을 ID별로 보관한다.
    private final Map<Long, ReceivedFile> receivedFiles =
            new LinkedHashMap<>();

    private record ReceivedFile(
            long id, String name, int sizeBytes, String senderName) {

        @Override
        public String toString() {
            return name + " - " + senderName
                    + " (" + sizeBytes + "바이트, #" + id + ")";
        }
    }

    private final String chatRoomName;
    private final JFrame frame;

    // JTextPane은 텍스트와 그림을 한 채팅 영역에 표시할 수 있다.
    private final JTextPane chatPane = new JTextPane();
    private final JTextField msgTextF = new JTextField(50);
    private final JPopupMenu mentionPopup = new JPopupMenu();
    private final DefaultListModel<User> mentionChoices =
            new DefaultListModel<>();
    private final JList<User> mentionList = new JList<>(mentionChoices);
    private JScrollPane mentionScroll;
    private int activeMentionAt = -1;
    private boolean insertingMention;
    private final JLabel replyPreview = new JLabel();
    private final JButton cancelReplyBtn = new JButton("×");
    private long replyTargetId;

    private final JButton sendBtn = new JButton("전송");
    private final JButton drawingBtn = new JButton("그림판");
    private final JButton whisperBtn = new JButton("귓속말");

    private final JButton searchBtn = new JButton("대화 검색");
    private ChatSearchDialog searchDialog;

    private final JButton appearanceBtn = new JButton("화면 설정");
    private final JButton emoticonBtn = new JButton("이모티콘");
    private final JButton fileBtn = new JButton("파일");
    private final JPopupMenu emoticonMenu = new JPopupMenu();

    // 서버가 보내준 현재 방 참여자 목록이다.
    private List<User> roomUsers = new ArrayList<>();
    private boolean connectionClosed = false;
    
    // 갤러리 목록 요청 중인 방과 수신한 결과를 보관한다.
    private String galleryRequestedRoom;
    // 목록의 메시지 ID를 보관해야 선택한 원본을 다시 요청할 수 있다.
    private record GalleryChoice(
            long messageId, String imageName, String description) {

        @Override
        public String toString() {
            return description;
        }
    }

    private final List<GalleryChoice> galleryChoices =
            new ArrayList<>();

    public ChatPanel(JFrame frame, String chatRoomName) {
        this.frame = frame;
        this.chatRoomName = chatRoomName;

        setLayout(null);
        setBounds(10, 10, 400, 500);
        MessengerTheme.panel(this);
        MessengerTheme.button(appearanceBtn, false);
        MessengerTheme.button(emoticonBtn, false);
        MessengerTheme.button(fileBtn, false);
        MessengerTheme.button(searchBtn, false);
        MessengerTheme.button(sendBtn, true);
        MessengerTheme.button(whisperBtn, false);
        MessengerTheme.button(drawingBtn, false);
        MessengerTheme.button(cancelReplyBtn, false);
        MessengerTheme.input(msgTextF);
        MessengerTheme.secondary(replyPreview);

        chatPane.setEditable(false);
        chatPane.setMargin(new Insets(10, 12, 10, 12));
        JScrollPane scrollPane = new JScrollPane(chatPane);
        MessengerTheme.scroll(scrollPane);

        // 상단의 네 버튼이 채팅 영역 너비 380px 안에 들어가도록 배치한다.
        appearanceBtn.setBounds(10, 0, 90, 30);
        appearanceBtn.addActionListener(
                event -> new ChatAppearanceDialog(frame));
        add(appearanceBtn);

        refreshEmoticonMenu();
        emoticonBtn.setBounds(105, 0, 90, 30);
        emoticonBtn.addActionListener(event ->
                emoticonMenu.show(
                        emoticonBtn, 0, emoticonBtn.getHeight()));
        add(emoticonBtn);

        fileBtn.setBounds(200, 0, 90, 30);
        fileBtn.addActionListener(event -> chooseFile());
        add(fileBtn);

        searchBtn.setBounds(295, 0, 95, 30);
        searchBtn.addActionListener(event -> openSearchDialog());
        add(searchBtn);

        // 입력창 바로 위에 답장 원문을 보여줄 공간을 확보한다.
        scrollPane.setBounds(10, 35, 380, 380);
        add(scrollPane);

        replyPreview.setBounds(10, 420, 340, 30);
        replyPreview.setVisible(false);
        add(replyPreview);

        cancelReplyBtn.setBounds(350, 420, 40, 30);
        cancelReplyBtn.setVisible(false);
        cancelReplyBtn.addActionListener(event -> clearReplyTarget());
        add(cancelReplyBtn);

        // 화살표에 기록된 message_id를 클릭해 답장 대상을 선택한다.
        chatPane.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                int offset = chatPane.viewToModel2D(event.getPoint());
                StyledDocument document = chatPane.getStyledDocument();
                if (offset < 0 || offset >= document.getLength()) return;

                AttributeSet attributes = document
                        .getCharacterElement(offset).getAttributes();
                Object id = attributes.getAttribute(REPLY_ID_ATTRIBUTE);
                if (!(id instanceof Long messageId)) return;

                replyTargetId = messageId;
                String sender = (String) attributes
                        .getAttribute(REPLY_SENDER_ATTRIBUTE);
                String original = (String) attributes
                        .getAttribute(REPLY_TEXT_ATTRIBUTE);
                replyPreview.setText("↳ " + sender + ": " + oneLine(original));
                replyPreview.setVisible(true);
                cancelReplyBtn.setVisible(true);
                msgTextF.requestFocusInWindow();
            }
        });

        // 새로 연 채팅방은 저장된 화면 설정을 처음부터 적용한다.
        applyAppearance(ChatAppearance.load());

        msgTextF.setBounds(10, 460, 150, 35);
        add(msgTextF);
        installMentionSuggestions();

        sendBtn.setBounds(165, 460, 65, 35);
        sendBtn.addActionListener(this);
        add(sendBtn);

        whisperBtn.setBounds(235, 460, 75, 35);
        whisperBtn.addActionListener(event -> sendWhisper());
        add(whisperBtn);

        drawingBtn.setBounds(315, 460, 75, 35);
        drawingBtn.addActionListener(event ->
                new DrawingFrame(frame, this::sendDrawing));
        add(drawingBtn);

        // 이전 대화 수신이 끝나기 전에는 새 메시지를 보내지 않는다.
        setComposerEnabled(false);
        frame.add(this);
    }

    private void installMentionSuggestions() {
        mentionList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        mentionList.setFocusable(false);
        mentionList.setCellRenderer((list, user, index, selected, focus) -> {
            JLabel label = (JLabel) new DefaultListCellRenderer()
                    .getListCellRendererComponent(
                            list, user, index, selected, focus);
            // 목록에는 현재 방 사용자의 닉네임을 보여준다.
            boolean mine = Application.me != null
                    && Application.me.getId().equals(user.getId());
            label.setText(user.getName() + (mine ? " (나)" : ""));
            return label;
        });
        mentionList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                chooseMention();
            }
        });

        mentionScroll = new JScrollPane(mentionList);
        mentionScroll.setPreferredSize(new Dimension(230, 120));
        mentionPopup.setFocusable(false);
        mentionPopup.add(mentionScroll);

        // 문서 변경 알림 중에는 caret 위치가 아직 이전 값일 수 있어
        // 이벤트가 끝난 뒤 후보 목록을 갱신한다.
        msgTextF.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent event) {
                SwingUtilities.invokeLater(
                        ChatPanel.this::updateMentionSuggestions);
            }

            @Override
            public void removeUpdate(DocumentEvent event) {
                SwingUtilities.invokeLater(
                        ChatPanel.this::updateMentionSuggestions);
            }

            @Override
            public void changedUpdate(DocumentEvent event) {
                SwingUtilities.invokeLater(
                        ChatPanel.this::updateMentionSuggestions);
            }
        });
        msgTextF.addCaretListener(event ->
                SwingUtilities.invokeLater(
                        this::updateMentionSuggestions));

        msgTextF.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent event) {
                if (!mentionPopup.isVisible()) return;
                int key = event.getKeyCode();
                if (key == KeyEvent.VK_DOWN || key == KeyEvent.VK_UP) {
                    int direction = key == KeyEvent.VK_DOWN ? 1 : -1;
                    int next = Math.max(0, Math.min(
                            mentionChoices.size() - 1,
                            mentionList.getSelectedIndex() + direction));
                    mentionList.setSelectedIndex(next);
                    mentionList.ensureIndexIsVisible(next);
                    event.consume();
                } else if (key == KeyEvent.VK_ENTER) {
                    chooseMention();
                    event.consume();
                } else if (key == KeyEvent.VK_ESCAPE) {
                    hideMentionSuggestions();
                    event.consume();
                }
            }
        });
    }

    private void updateMentionSuggestions() {
        if (insertingMention || connectionClosed
                || !msgTextF.isShowing() || !msgTextF.isEnabled()) {
            hideMentionSuggestions();
            return;
        }

        String text = msgTextF.getText();
        int caret = msgTextF.getCaretPosition();
        int at = caret > 0 ? text.lastIndexOf('@', caret - 1) : -1;

        // 이메일 주소의 @ 또는 이미 끝난 멘션에는 목록을 띄우지 않는다.
        if (at < 0 || (at > 0 && isMentionNamePart(text.charAt(at - 1)))) {
            hideMentionSuggestions();
            return;
        }
        String typed = text.substring(at + 1, caret);
        if (typed.indexOf('@') >= 0 || typed.length() > 50) {
            hideMentionSuggestions();
            return;
        }

        String filter = typed.toLowerCase(Locale.ROOT);
        mentionChoices.clear();
        for (User user : roomUsers) {
            if (user.getName().toLowerCase(Locale.ROOT).startsWith(filter)
                    || user.getId().toLowerCase(Locale.ROOT)
                            .startsWith(filter)) {
                mentionChoices.addElement(user);
            }
        }
        if (mentionChoices.isEmpty()) {
            hideMentionSuggestions();
            return;
        }

        activeMentionAt = at;
        mentionList.setSelectedIndex(0);
        int height = Math.min(6, mentionChoices.size()) * 26 + 6;
        mentionScroll.setPreferredSize(new Dimension(230, height));
        mentionPopup.pack();
        // 채팅 입력창 위에 사진과 같은 후보 목록을 표시한다.
        mentionPopup.show(msgTextF, 0, -height);
    }

    private static boolean isMentionNamePart(char character) {
        return Character.isLetterOrDigit(character) || character == '_';
    }

    private void chooseMention() {
        User selected = mentionList.getSelectedValue();
        if (selected == null || activeMentionAt < 0) return;

        String text = msgTextF.getText();
        int caret = msgTextF.getCaretPosition();
        if (activeMentionAt >= caret
                || text.charAt(activeMentionAt) != '@') {
            hideMentionSuggestions();
            return;
        }

        // 커서 앞에서 작성 중이던 @검색어만 닉네임으로 교체한다.
        String replacement = "@" + selected.getName() + " ";
        insertingMention = true;
        try {
            msgTextF.setText(text.substring(0, activeMentionAt)
                    + replacement + text.substring(caret));
            msgTextF.setCaretPosition(
                    activeMentionAt + replacement.length());
        } finally {
            insertingMention = false;
        }
        hideMentionSuggestions();
        msgTextF.requestFocusInWindow();
    }

    private void hideMentionSuggestions() {
        mentionPopup.setVisible(false);
        activeMentionAt = -1;
    }

    private void chooseFile() {
        if (!historyLoaded || connectionClosed) {
            return;
        }

        Object[] options = {"파일 보내기", "받은 파일 저장","이미지 목록 확인" ,"취소"};

        int selected = JOptionPane.showOptionDialog(
                frame,
                "어떤 작업을 할까요?",
                "파일",
                JOptionPane.DEFAULT_OPTION,
                JOptionPane.QUESTION_MESSAGE,
                null,
                options,
                options[0]);

        if (selected == 0) {
            JFileChooser chooser = new JFileChooser();
            chooser.setDialogTitle("채팅방에 전송할 파일 선택");

            if (chooser.showOpenDialog(frame)
                    == JFileChooser.APPROVE_OPTION) {
                FileUploadClient.INSTANCE.start(
                        frame,
                        chatRoomName,
                        chooser.getSelectedFile().toPath());
            }
        }  else if(selected == 1) {
        	chooseReceivedFile();
        } else if (selected == 2) {
            requestGalleryList(chatRoomName);
        }
    }
    
    private void requestGalleryList(String roomName) {
        if (!historyLoaded || connectionClosed) {
            return;
        }
        if (galleryRequestedRoom != null) {
            JOptionPane.showMessageDialog(frame, "이미지 목록을 조회 중입니다.");
            return;
        }

        galleryChoices.clear();
        galleryRequestedRoom = roomName;

        try {
            boolean sent = Application.sender.sendMessage(
                    new GalleryListRequest(roomName));

            if (!sent) {
                galleryRequestedRoom = null;
                JOptionPane.showMessageDialog(
                        frame, "이미지 목록 요청을 보내지 못했습니다.");
            }
        } catch (IllegalArgumentException exception) {
            galleryRequestedRoom = null;
            JOptionPane.showMessageDialog(frame, exception.getMessage());
        }
    }

    public void addGalleryItem(
            String roomName,
            long messageId,
            String imageName,
            String description) {

        if (!roomName.equals(galleryRequestedRoom)) {
            return;
        }

        galleryChoices.add(new GalleryChoice(
                messageId, imageName, description));
    }

    public void finishGalleryList(
            String roomName, boolean success, int count) {

        if (!roomName.equals(galleryRequestedRoom)) {
            return;
        }
        galleryRequestedRoom = null;

        if (!success) {
            JOptionPane.showMessageDialog(
                    frame, "이미지 목록을 조회할 수 없습니다."
                            + "\n채팅방 참여 여부를 확인해 주세요.");
            return;
        }

        if (count == 0) {
            JOptionPane.showMessageDialog(
                    frame, "이 채팅방에 저장된 이미지가 없습니다.");
            return;
        }

        GalleryChoice[] choices =
                galleryChoices.toArray(new GalleryChoice[0]);

        GalleryChoice selected = (GalleryChoice)
                JOptionPane.showInputDialog(
                        frame,
                        "미리 볼 이미지를 선택하세요.",
                        "이미지 목록: " + roomName
                                + " (" + count + "건)",
                        JOptionPane.QUESTION_MESSAGE,
                        null,
                        choices,
                        choices[0]);

        if (selected != null) {
            ImageGalleryClient.INSTANCE.request(
                    frame,
                    roomName,
                    selected.messageId(),
                    selected.imageName());
        }
    }

    private void chooseReceivedFile() {
        if (receivedFiles.isEmpty()) {
            JOptionPane.showMessageDialog(
                    frame, "이 채팅방에서 확인한 파일이 없습니다.");
            return;
        }

        ReceivedFile[] choices =
                receivedFiles.values().toArray(new ReceivedFile[0]);

        Object selected = JOptionPane.showInputDialog(
                frame,
                "저장할 파일을 선택하세요.",
                "받은 파일",
                JOptionPane.QUESTION_MESSAGE,
                null,
                choices,
                choices[0]);

        if (selected instanceof ReceivedFile file) {
            FileDownloadClient.INSTANCE.promptSave(
                    frame, file.id(), file.name());
        }
    }
    
    public void showFileNotice(
            long attachmentId,
            String senderName,
            String fileName,
            int fileSizeBytes) {
    	// 지금 저장하지 않아도 파일 버튼에서 다시 선택할 수 있게 보관한다.
    	receivedFiles.put(
    	        attachmentId,
    	        new ReceivedFile(
    	                attachmentId, fileName, fileSizeBytes, senderName));
    	

        // 발신자와 수신자 모두 채팅창에서 파일 전송 사실을 볼 수 있다.
        appendText("[파일 #" + attachmentId + "] "
                + senderName + "님이 " + fileName
                + " (" + fileSizeBytes + "바이트)를 보냈습니다.\n");

        // 자신이 보낸 파일에는 저장 여부를 다시 묻지 않는다.
        if (Application.me != null
                && senderName.equals(Application.me.getName())) {
            return;
        }

        int answer = JOptionPane.showConfirmDialog(
                frame,
                senderName + "님이 보낸 파일을 저장할까요?\n"
                        + fileName + " (" + fileSizeBytes + "바이트)",
                "파일 수신",
                JOptionPane.YES_NO_OPTION);

        if (answer == JOptionPane.YES_OPTION) {
            FileDownloadClient.INSTANCE.promptSave(
                    frame, attachmentId, fileName);
        }
    }

    public void refreshEmoticonMenu() {
        // 서버의 이미지 목록을 받은 뒤 메뉴 아이콘을 다시 만든다.
        emoticonMenu.removeAll();

        for (String id : EmoticonIcons.availableIds()) {
            JMenuItem item = new JMenuItem(
                    EmoticonIcons.labelFor(id),
                    EmoticonIcons.iconFor(id));
            item.addActionListener(event -> sendEmoticon(id));
            emoticonMenu.add(item);
        }
    }

    private void sendEmoticon(String id) {
        if (!historyLoaded || EmoticonIcons.iconFor(id) == null) {
            return;
        }

        // 이미지 바이트 대신 정해진 ID만 전송한다.
        boolean sent = Application.sender.sendMessage(
                new MessageRequest(
                        MessageType.EMOTICON,
                        chatRoomName,
                        Application.me.getName(),
                        id));

        if (sent) {
            appendEmoticon("내가 보낸 이모티콘:", id);
        } else {
            JOptionPane.showMessageDialog(
                    frame, "이모티콘을 전송하지 못했습니다.");
        }
    }

    private void appendEmoticon(String title, String id) {
        ImageIcon icon = EmoticonIcons.iconFor(id);

        if (icon == null) {
            appendText("[이모티콘을 표시하지 못했습니다.]\n");
            return;
        }

        appendText(title + "\n");
        chatPane.setCaretPosition(
                chatPane.getStyledDocument().getLength());
        chatPane.insertIcon(icon);
        appendText("\n");
    }

    public void applyAppearance(ChatAppearance appearance) {
        Color background = appearance.backgroundColor();
        Font font = appearance.toFont();

        // 어두운 배경에서는 흰색 글씨를 사용해 읽기 쉽게 한다.
        int brightness = (background.getRed() * 299
                + background.getGreen() * 587
                + background.getBlue() * 114) / 1000;
        Color textColor = brightness < 128
                ? Color.WHITE
                : Color.BLACK;

        chatPane.setBackground(background);
        chatPane.setForeground(textColor);
        chatPane.setFont(font);

        // 이미 표시된 이전 대화와 실시간 메시지에도 글꼴을 적용한다.
        // 기존 그림 아이콘 속성은 유지하도록 replace=false를 사용한다.
        StyledDocument document = chatPane.getStyledDocument();
        SimpleAttributeSet attributes = new SimpleAttributeSet();
        StyleConstants.setFontFamily(attributes, font.getFamily());
        StyleConstants.setFontSize(attributes, font.getSize());
        StyleConstants.setForeground(attributes, textColor);
        document.setCharacterAttributes(
                0, document.getLength(), attributes, false);

        // 화면 설정을 바꾼 뒤에도 멘션 메시지의 강조색을 유지한다.
        int offset = 0;
        while (offset < document.getLength()) {
            javax.swing.text.Element element =
                    document.getCharacterElement(offset);
            int end = Math.min(element.getEndOffset(), document.getLength());
            if (Boolean.TRUE.equals(
                    element.getAttributes().getAttribute(MENTION_MARKER))) {
                applyMentionHighlight(offset, end - offset);
            }
            offset = end;
        }

        chatPane.repaint();
    }

    public void addMessage(
            MessageType messageType, String userName, String message) {

        // 기록 전송 전에 도착한 실시간 메시지는 DB 기록에 포함된다.
        // 화면에 먼저 붙이면 기록을 표시할 때 중복될 수 있어 건너뛴다.
        if (!historyLoaded
                && (messageType == MessageType.CHAT
                    || messageType == MessageType.IMAGE
                    || messageType == MessageType.WHISPER
                    || messageType == MessageType.EMOTICON)) {
            return;
        }

        switch (messageType) {
            case EMOTICON:
                appendEmoticon(
                        "[" + userName + "] 님이 보낸 이모티콘:",
                        message);
                break;

            case WHISPER:
                appendText("[귓속말] " + userName + ": " + message + "\n");
                break;

            case ENTER:
            case EXIT:
                appendText(message + "\n");
                break;

            case CHAT:
                appendText("[" + userName
                        + "] 님이 보낸 메시지: " + message + "\n");
                break;

            case IMAGE:
                // 서버에서 전달받은 그림판 PNG를 채팅창에 표시한다.
                try {
                    byte[] png = Base64.getDecoder().decode(message);
                    if (png.length > MAX_PNG_BYTES) {
                        throw new IOException("이미지가 너무 큽니다.");
                    }

                    BufferedImage image = ImageIO.read(
                            new ByteArrayInputStream(png));
                    if (image == null
                            || image.getWidth() != 600
                            || image.getHeight() != 350) {
                        throw new IOException("올바른 그림이 아닙니다.");
                    }

                    appendImage("[" + userName + "] 님이 보낸 그림:", image);
                } catch (IllegalArgumentException | IOException exception) {
                    appendText("[그림을 표시하지 못했습니다.]\n");
                }
                break;

            default:
                break;
        }
    }

    private static String oneLine(String text) {
        String line = text.replace('\r', ' ').replace('\n', ' ').trim();
        return line.length() > 55 ? line.substring(0, 55) + "…" : line;
    }

    private void clearReplyTarget() {
        replyTargetId = 0;
        replyPreview.setText("");
        replyPreview.setVisible(false);
        cancelReplyBtn.setVisible(false);
    }

    private SimpleAttributeSet replyAttributes(
            long messageId, String senderName, String originalText) {
        SimpleAttributeSet attributes = new SimpleAttributeSet();
        attributes.addAttribute(REPLY_ID_ATTRIBUTE, messageId);
        attributes.addAttribute(REPLY_SENDER_ATTRIBUTE, senderName);
        attributes.addAttribute(REPLY_TEXT_ATTRIBUTE, originalText);
        StyleConstants.setBold(attributes, true);
        return attributes;
    }

    private void appendReplyArrow(
            long messageId, String senderName, String originalText) {
        try {
            StyledDocument document = chatPane.getStyledDocument();
            document.insertString(document.getLength(), " ↩",
                    replyAttributes(messageId, senderName, originalText));
            document.insertString(document.getLength(), "\n", null);
            chatPane.setCaretPosition(document.getLength());
        } catch (BadLocationException exception) {
            throw new IllegalStateException("답장 화살표 표시 실패", exception);
        }
    }

    // 본인을 멘션한 메시지만 노란 배경과 검은 글씨로 강조한다.
    // 기존 답장 화살표 속성은 replace=false로 보존한다.
    private void applyMentionHighlight(int start, int length) {
        if (length <= 0) return;
        SimpleAttributeSet attributes = new SimpleAttributeSet();
        attributes.addAttribute(MENTION_MARKER, Boolean.TRUE);
        StyleConstants.setBackground(
                attributes, new Color(255, 235, 130));
        StyleConstants.setForeground(attributes, Color.BLACK);
        StyleConstants.setBold(attributes, true);
        chatPane.getStyledDocument().setCharacterAttributes(
                start, length, attributes, false);
    }

    // 발신자도 저장된 ID를 받은 뒤 화면에 한 번만 표시한다.
    public void addStoredChat(
            long messageId, String senderLoginId,
            String senderName, String text, boolean mentionedMe) {
        if (!historyLoaded) return;
        int start = chatPane.getStyledDocument().getLength();
        boolean mine = Application.me != null
                && Application.me.getId().equals(senderLoginId);
        appendText(mine
                ? "내가 보낸 메시지: " + text
                : "[" + senderName + "] 님이 보낸 메시지: " + text);
        appendReplyArrow(messageId, mine ? "나" : senderName, text);
        if (mentionedMe) {
            applyMentionHighlight(start,
                    chatPane.getStyledDocument().getLength() - start);
        }
    }

    public void addReplyNotice(
            long messageId, String senderName,
            String originalSender, String originalPreview,
            String replyText, boolean mentionedMe) {
        if (!historyLoaded) return;
        int start = chatPane.getStyledDocument().getLength();
        boolean mine = Application.me != null
                && Application.me.getName().equals(senderName);
        appendText("↳ " + originalSender + ": "
                + oneLine(originalPreview) + "\n");
        appendText(mine
                ? "내가 보낸 답장: " + replyText
                : "[" + senderName + "] 님의 답장: " + replyText);
        appendReplyArrow(messageId, mine ? "나" : senderName, replyText);
        if (mentionedMe) {
            applyMentionHighlight(start,
                    chatPane.getStyledDocument().getLength() - start);
        }
    }

    public void replySaved() {
        // REPLY_NOTICE가 화면을 갱신하므로 입력 상태만 정리한다.
        msgTextF.setText("");
        clearReplyTarget();
    }

    public void beginHistory() {
        historyItems.clear();
        historyLoaded = false;
        setComposerEnabled(false);
    }

    public void reloadHistory() {
        if (connectionClosed) return;
        chatPane.setText("");
        receivedFiles.clear();
        clearReplyTarget();
        beginHistory();
        if (Application.sender == null || !Application.sender.sendMessage(
                new dto.request.ChatHistoryGetRequest(chatRoomName))) {
            finishHistory(false);
        }
    }

    public void addHistoryItem(ChatHistoryItem item) {
        if (!historyLoaded && historyItems.size() < 30) {
            historyItems.add(item);
        }
    }

    public void finishHistory(boolean success) {
        if (historyLoaded) {
            return;
        }

        if (success) {
            // 새 실시간 메시지는 기존 문서 뒤에 있을 수 있다.
            // 기록을 역순으로 앞에 삽입하면 최종 화면은 시간순이 된다.
            for (int i = historyItems.size() - 1; i >= 0; i--) {
                prependHistoryItem(historyItems.get(i));
            }
        } else {
            appendText("[이전 대화를 불러오지 못했습니다.]\n");
        }

        historyItems.clear();
        historyLoaded = true;
        setComposerEnabled(true);
        chatPane.setCaretPosition(chatPane.getDocument().getLength());
    }

    public void markHistoryReady() {
        // 새 방은 아직 저장된 대화가 없으므로 즉시 입력을 허용한다.
        historyLoaded = true;
        setComposerEnabled(true);
    }

    private void setComposerEnabled(boolean enabled) {
        boolean available = enabled && !connectionClosed;
        msgTextF.setEnabled(available);
        sendBtn.setEnabled(available);
        whisperBtn.setEnabled(available);
        drawingBtn.setEnabled(available);
        searchBtn.setEnabled(available);
        emoticonBtn.setEnabled(available);
        fileBtn.setEnabled(available);
    }

    public void connectionClosed() {
        if (connectionClosed) {
            return;
        }

        connectionClosed = true;
        setComposerEnabled(false);
        appendText("[서버 연결이 종료되었습니다. 프로그램을 다시 실행해 주세요.]\n");
    }

    private void prependHistoryItem(ChatHistoryItem item) {
        String prefix = "["
                + item.sentAt().format(HISTORY_TIME_FORMAT) + "] ";
        boolean mine = Application.me != null
                && Application.me.getId().equals(item.senderLoginId());

        switch (item.messageType()) {
	        case FILE: {
	            // 서버가 파일 기록을 "파일ID|파일명|크기"로 전달한다.
	            String[] values = item.content().split("\\|", 3);
	
	            try {
	                if (values.length != 3) {
	                    throw new IllegalArgumentException("파일 기록 형식 오류");
	                }
	
	                long attachmentId = Long.parseLong(values[0]);
	                String fileName = values[1];
	                int fileSize = Integer.parseInt(values[2]);
	
	                receivedFiles.put(
	                        attachmentId,
	                        new ReceivedFile(
	                                attachmentId,
	                                fileName,
	                                fileSize,
	                                item.senderName()));
	
	                prependText(prefix
	                        + "[파일 #" + attachmentId + "] "
	                        + item.senderName() + "님이 보낸 파일: "
	                        + fileName + " (" + fileSize + "바이트)\n");
	
	            } catch (IllegalArgumentException error) {
	                prependText(prefix
	                        + "[파일 정보를 표시하지 못했습니다.]\n");
	            }
	            
	            break;
	        }
	        
            case EMOTICON:
                prependHistoryEmoticon(
                        prefix
                                + (mine ? "내가 보낸 이모티콘:"
                                        : "[" + item.senderName()
                                          + "] 님이 보낸 이모티콘:"),
                        item.content());
                break;

            case CHAT: {
                int oldLength = chatPane.getStyledDocument().getLength();
                String line = prefix
                        + (mine ? "내가 보낸 메시지: "
                                : "[" + item.senderName()
                                  + "] 님이 보낸 메시지: ")
                        + item.content();
                try {
                    StyledDocument document = chatPane.getStyledDocument();
                    // 이전 기록은 문서 앞에 넣으므로 뒤에서부터 삽입한다.
                    document.insertString(0, "\n", null);
                    document.insertString(0, " ↩",
                            replyAttributes(item.messageId(),
                                    mine ? "나" : item.senderName(),
                                    item.content()));
                    document.insertString(0, line, null);
                } catch (BadLocationException exception) {
                    throw new IllegalStateException(
                            "답장 화살표 표시 실패", exception);
                }

                // 기록을 앞에 쌓으므로 답장 본문 뒤에 원문을 삽입하면
                // 화면에서는 원문이 답장 바로 위에 보인다.
                if (item.replyToMessageId() != null) {
                    String original = item.originalSenderName().isBlank()
                            ? "원문" : item.originalSenderName();
                    String preview = item.originalPreview().isBlank()
                            ? "원문을 찾을 수 없습니다."
                            : oneLine(item.originalPreview());
                    prependText("↳ " + original + ": " + preview + "\n");
                }
                if (item.mentionedMe()) {
                    applyMentionHighlight(0,
                            chatPane.getStyledDocument().getLength()
                                    - oldLength);
                }
                break;
            }

            case WHISPER:
                prependText(prefix
                        + (mine ? "[내 귓속말] "
                                : "[귓속말] "
                                  + item.senderName() + ": ")
                        + item.content() + "\n");
                break;

            case IMAGE:
                prependHistoryImage(
                        prefix
                        + (mine ? "내가 보낸 그림:"
                                : "[" + item.senderName()
                                  + "] 님이 보낸 그림:"),
                        item.content());
                break;

            default:
                break;
        }
    }

    private void prependHistoryEmoticon(String title, String id) {
        ImageIcon icon = EmoticonIcons.iconFor(id);

        if (icon == null) {
            prependText(title
                    + "\n[이모티콘을 표시하지 못했습니다.]\n");
            return;
        }

        StyledDocument document = chatPane.getStyledDocument();
        SimpleAttributeSet attributes = new SimpleAttributeSet();
        StyleConstants.setIcon(attributes, icon);

        try {
            // 이전 기록은 문서 앞에 넣으므로 역순으로 삽입한다.
            document.insertString(0, "\n", null);
            document.insertString(0, " ", attributes);
            document.insertString(0, title + "\n", null);
        } catch (BadLocationException exception) {
            throw new IllegalStateException(
                    "이모티콘 기록을 표시하지 못했습니다.",
                    exception);
        }
    }

    private void prependHistoryImage(
            String title, String encodedPng) {

        try {
            byte[] png = Base64.getDecoder().decode(encodedPng);
            if (png.length > MAX_PNG_BYTES) {
                throw new IOException("그림 크기 초과");
            }

            BufferedImage image = ImageIO.read(
                    new ByteArrayInputStream(png));
            if (image == null
                    || image.getWidth() != 600
                    || image.getHeight() != 350) {
                throw new IOException("잘못된 그림 형식");
            }

            Image preview = image.getScaledInstance(
                    360, 210, Image.SCALE_SMOOTH);
            SimpleAttributeSet attributes =
                    new SimpleAttributeSet();
            StyleConstants.setIcon(
                    attributes, new ImageIcon(preview));

            StyledDocument document =
                    chatPane.getStyledDocument();
            // 앞에서부터 제목, 그림, 줄바꿈 순서로 보이게 삽입한다.
            document.insertString(0, "\n", null);
            document.insertString(0, " ", attributes);
            document.insertString(0, title + "\n", null);

        } catch (IllegalArgumentException
                | IOException
                | BadLocationException exception) {
            prependText(title
                    + "\n[그림을 표시하지 못했습니다.]\n");
        }
    }

    private void prependText(String text) {
        try {
            chatPane.getStyledDocument().insertString(
                    0, text, null);
        } catch (BadLocationException exception) {
            throw new IllegalStateException(
                    "이전 대화를 표시하지 못했습니다.",
                    exception);
        }
    }

    public void setRoomUsers(List<User> users) {
        // 화면의 대상 선택에 사용할 목록을 복사해 보관한다.
        roomUsers = new ArrayList<>(users);
        // 사용자가 입장하거나 퇴장하면 열린 후보 목록도 다시 계산한다.
        if (mentionPopup.isVisible()) {
            SwingUtilities.invokeLater(this::updateMentionSuggestions);
        }
    }

    public List<User> getRoomUsers() {
        // 초대 대상 목록에서 현재 방 참여자를 제외할 때 사용한다.
        return new ArrayList<>(roomUsers);
    }

    private void sendWhisper() {
        if (!historyLoaded) {
            return;
        }

        String message = msgTextF.getText();

        if (message.isBlank() || message.length() > 2000) {
            JOptionPane.showMessageDialog(
                    frame, "귓속말은 1~2000자로 입력해주세요.");
            return;
        }

        // 자신을 제외하고 현재 방에 있는 사용자만 선택지로 보여준다.
        List<User> recipients = new ArrayList<>();
        for (User user : roomUsers) {
            if (!user.getId().equals(Application.me.getId())) {
                recipients.add(user);
            }
        }

        if (recipients.isEmpty()) {
            JOptionPane.showMessageDialog(
                    frame, "귓속말을 보낼 다른 참여자가 없습니다.");
            return;
        }

        // 닉네임이 같아도 구분할 수 있도록 ID를 함께 표시한다.
        String[] choices = new String[recipients.size()];
        for (int i = 0; i < recipients.size(); i++) {
            User user = recipients.get(i);
            choices[i] = user.getName() + " (" + user.getId() + ")";
        }

        Object selected = JOptionPane.showInputDialog(
                frame,
                "귓속말을 받을 사람을 선택하세요.",
                "귓속말",
                JOptionPane.QUESTION_MESSAGE,
                null,
                choices,
                choices[0]);

        if (selected == null) {
            return; // 사용자가 선택 창을 취소했다.
        }

        for (int i = 0; i < choices.length; i++) {
            if (!choices[i].equals(selected)) {
                continue;
            }

            User recipient = recipients.get(i);

            // 서버가 해석하는 형식: 수신자ID|Base64(메시지)
            String encodedMessage = Base64.getEncoder().encodeToString(
                    message.getBytes(StandardCharsets.UTF_8));
            String payload = recipient.getId() + "|" + encodedMessage;

            boolean sent = Application.sender.sendMessage(
                    new MessageRequest(
                            MessageType.WHISPER,
                            chatRoomName,
                            Application.me.getName(),
                            payload));

            if (sent) {
                msgTextF.setText("");
            } else {
                JOptionPane.showMessageDialog(
                        frame, "귓속말을 전송하지 못했습니다.");
            }
            return;
        }
    }

    public void showSentWhisper(String recipientName, String filteredText) {
        if (historyLoaded) {
            appendText("[내 귓속말 → " + recipientName + "] "
                    + filteredText + "\n");
        }
    }

    @Override
    public void actionPerformed(ActionEvent event) {
        if (!historyLoaded) {
            return;
        }

        String message = msgTextF.getText();

        if (!message.isEmpty()) {
            boolean sent;
            if (replyTargetId > 0) {
                // 선택한 원문 ID를 서버에 전달해 답장으로 저장한다.
                sent = Application.sender.sendMessage(
                        new ReplyMessageRequest(
                                chatRoomName, replyTargetId, message));
            } else {
                sent = Application.sender.sendMessage(
                        new MessageRequest(
                                MessageType.CHAT,
                                chatRoomName,
                                Application.me.getName(),
                                message));
            }

            if (!sent) {
                JOptionPane.showMessageDialog(
                        frame, "메시지를 전송하지 못했습니다.");
            } else if (replyTargetId == 0) {
                // 일반 채팅은 STORED_CHAT을 받은 뒤 한 번만 표시한다.
                msgTextF.setText("");
            }
            // 답장은 REPLY_RESULT:OK를 받은 뒤 입력창을 비운다.
        }
    }

    private void sendDrawing(BufferedImage drawing) {
        if (!historyLoaded) {
            return;
        }

        try {
            // 그림판에서 받은 그림을 PNG 바이트로 변환한다.
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            if (!ImageIO.write(drawing, "png", output)) {
                throw new IOException("PNG 변환에 실패했습니다.");
            }

            byte[] png = output.toByteArray();
            if (png.length > MAX_PNG_BYTES) {
                JOptionPane.showMessageDialog(
                        frame, "그림이 너무 복잡합니다. 조금 단순하게 그려주세요.");
                return;
            }

            // 기존 줄 단위 채팅 프로토콜로 보내기 위해 Base64로 인코딩한다.
            String encoded = Base64.getEncoder().encodeToString(png);
            boolean sent = Application.sender.sendMessage(
                    new MessageRequest(
                            MessageType.IMAGE,
                            chatRoomName,
                            Application.me.getName(),
                            encoded));

            if (sent) {
                appendImage("내가 보낸 그림:", drawing);
            } else {
                JOptionPane.showMessageDialog(
                        frame, "그림을 전송하지 못했습니다.");
            }
        } catch (IOException exception) {
            JOptionPane.showMessageDialog(
                    frame, "그림을 PNG로 변환하지 못했습니다.");
        }
    }

    private void appendText(String text) {
        StyledDocument document = chatPane.getStyledDocument();

        try {
            document.insertString(document.getLength(), text, null);
            chatPane.setCaretPosition(document.getLength());
        } catch (BadLocationException exception) {
            throw new IllegalStateException(
                    "채팅 문구를 표시하지 못했습니다.", exception);
        }
    }

    private void appendImage(String title, BufferedImage drawing) {
        appendText(title + "\n");

        // 원본 600×350 그림을 채팅창 너비에 맞춰 축소해 보여준다.
        Image preview = drawing.getScaledInstance(
                360, 210, Image.SCALE_SMOOTH);

        StyledDocument document = chatPane.getStyledDocument();
        chatPane.setCaretPosition(document.getLength());
        chatPane.insertIcon(new ImageIcon(preview));
        appendText("\n");
    }
    
    public JFrame getFrame() {
        return frame;
    }
    
    private void openSearchDialog() {
        // 같은 방의 검색 창은 하나만 열고 재사용한다.
        if (searchDialog == null || !searchDialog.isDisplayable()) {
            searchDialog = new ChatSearchDialog(frame, chatRoomName);
        } else {
            searchDialog.setVisible(true);
            searchDialog.toFront();
        }
    }

    public void addSearchResult(ChatSearchItem item) {
        if (searchDialog != null && searchDialog.isDisplayable()) {
            searchDialog.addResult(item);
        }
    }

    public void finishSearch(boolean success, int resultCount) {
        if (searchDialog != null && searchDialog.isDisplayable()) {
            searchDialog.finishSearch(success, resultCount);
        }
    }
}
