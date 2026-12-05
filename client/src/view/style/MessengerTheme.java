package view.style;

import java.awt.Color;
import java.awt.Font;
import java.awt.Insets;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.plaf.basic.BasicButtonUI;

/** Shared colors and component styling for the main messenger windows. */
public final class MessengerTheme {
    public static final Color BACKGROUND = new Color(246, 248, 252);
    public static final Color SURFACE = Color.WHITE;
    public static final Color PRIMARY = new Color(65, 100, 220);
    public static final Color PRIMARY_HOVER = new Color(51, 85, 201);
    public static final Color TEXT = new Color(32, 43, 64);
    public static final Color MUTED = new Color(103, 115, 137);
    public static final Color BORDER = new Color(219, 226, 239);
    public static final Color SOFT = new Color(236, 241, 252);
    public static final Color SOFT_HOVER = new Color(221, 230, 249);
    public static final Font BODY_FONT = new Font("맑은 고딕", Font.PLAIN, 13);
    public static final Font TITLE_FONT = new Font("맑은 고딕", Font.BOLD, 13);

    private MessengerTheme() {}

    public static void panel(JPanel panel) {
        panel.setBackground(BACKGROUND);
    }

    public static void title(JLabel label) {
        label.setFont(TITLE_FONT);
        label.setForeground(TEXT);
    }

    public static void secondary(JLabel label) {
        label.setFont(BODY_FONT);
        label.setForeground(MUTED);
    }

    public static void scroll(JScrollPane scroll) {
        scroll.setBorder(BorderFactory.createLineBorder(BORDER));
        scroll.getViewport().setBackground(SURFACE);
    }

    public static void input(JTextField field) {
        field.setFont(BODY_FONT);
        field.setForeground(TEXT);
        field.setBackground(SURFACE);
        field.setCaretColor(PRIMARY);
        field.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER),
                BorderFactory.createEmptyBorder(4, 9, 4, 9)));
    }

    public static void button(JButton button, boolean primary) {
        Color normal = primary ? PRIMARY : SOFT;
        Color hover = primary ? PRIMARY_HOVER : SOFT_HOVER;
        button.setUI(new BasicButtonUI());
        button.setFont(TITLE_FONT);
        button.setForeground(primary ? SURFACE : TEXT);
        button.setBackground(normal);
        button.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(primary ? PRIMARY : BORDER),
                BorderFactory.createEmptyBorder(5, 8, 5, 8)));
        button.setMargin(new Insets(0, 0, 0, 0));
        button.setFocusPainted(false);
        button.setOpaque(true);
        button.setContentAreaFilled(true);
        button.addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent event) {
                if (button.isEnabled()) button.setBackground(hover);
            }
            @Override public void mouseExited(MouseEvent event) {
                button.setBackground(normal);
            }
        });
    }
}
