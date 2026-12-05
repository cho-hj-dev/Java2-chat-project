package view.frame;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JSlider;

import util.ProfileImages;

/** Drag to position the photo and zoom before saving the 200×200 image. */
final class ProfilePhotoEditorDialog extends JDialog {
    private final BufferedImage source;
    private final JSlider zoomSlider = new JSlider(100, 300, 100);
    private final JPanel preview;
    private double zoom = 1.0;
    private double left;
    private double top;
    private Point dragStart;
    private ProfileImages.PreparedPhoto result;

    static ProfileImages.PreparedPhoto edit(JFrame owner, BufferedImage source) {
        ProfilePhotoEditorDialog dialog = new ProfilePhotoEditorDialog(owner, source);
        dialog.setVisible(true);
        return dialog.result;
    }

    private ProfilePhotoEditorDialog(JFrame owner, BufferedImage source) {
        super(owner, "프로필 사진 크기·위치 조정", true);
        this.source = source;
        resetPosition();
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(440, 390);
        setResizable(false);
        setLocationRelativeTo(owner);
        setLayout(new BorderLayout(10, 10));

        JLabel guide = new JLabel("사진을 끌어 위치를 바꾸고, 슬라이더로 확대하세요.", JLabel.CENTER);
        guide.setBorder(BorderFactory.createEmptyBorder(12, 8, 0, 8));
        add(guide, BorderLayout.NORTH);

        preview = new JPanel() {
            @Override protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                Graphics2D copy = (Graphics2D) graphics.create();
                try {
                    ProfileImages.draw(copy, source, zoom, left, top);
                } finally {
                    copy.dispose();
                }
            }
        };
        preview.setPreferredSize(new Dimension(ProfileImages.PHOTO_SIZE, ProfileImages.PHOTO_SIZE));
        preview.setBackground(Color.WHITE);
        preview.setBorder(BorderFactory.createLineBorder(Color.GRAY));
        preview.setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
        MouseAdapter dragging = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent event) {
                dragStart = event.getPoint();
            }

            @Override public void mouseDragged(MouseEvent event) {
                if (dragStart == null) return;
                left += event.getX() - dragStart.x;
                top += event.getY() - dragStart.y;
                dragStart = event.getPoint();
                clampPosition();
                preview.repaint();
            }

            @Override public void mouseReleased(MouseEvent event) {
                dragStart = null;
            }
        };
        preview.addMouseListener(dragging);
        preview.addMouseMotionListener(dragging);
        preview.addMouseWheelListener(event ->
                zoomSlider.setValue(zoomSlider.getValue() - event.getWheelRotation() * 10));
        JPanel previewWrapper = new JPanel(new FlowLayout(FlowLayout.CENTER));
        previewWrapper.add(preview);
        add(previewWrapper, BorderLayout.CENTER);

        zoomSlider.addChangeListener(event -> changeZoom(zoomSlider.getValue() / 100.0));
        JPanel controls = new JPanel(new BorderLayout(4, 4));
        controls.setBorder(BorderFactory.createEmptyBorder(0, 18, 12, 18));
        controls.add(new JLabel("확대"), BorderLayout.WEST);
        controls.add(zoomSlider, BorderLayout.CENTER);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton reset = new JButton("처음으로");
        reset.addActionListener(event -> {
            zoomSlider.setValue(100);
            resetPosition();
            preview.repaint();
        });
        actions.add(reset);
        JButton cancel = new JButton("취소");
        cancel.addActionListener(event -> dispose());
        actions.add(cancel);
        JButton apply = new JButton("사진 적용");
        apply.addActionListener(event -> applyPhoto());
        actions.add(apply);
        controls.add(actions, BorderLayout.SOUTH);
        add(controls, BorderLayout.SOUTH);
        getRootPane().setDefaultButton(apply);
    }

    private void changeZoom(double nextZoom) {
        double oldScale = ProfileImages.scale(source, zoom);
        double newScale = ProfileImages.scale(source, nextZoom);
        left = 100 - (100 - left) / oldScale * newScale;
        top = 100 - (100 - top) / oldScale * newScale;
        zoom = nextZoom;
        clampPosition();
        preview.repaint();
    }

    private void resetPosition() {
        zoom = 1.0;
        left = (ProfileImages.PHOTO_SIZE - ProfileImages.scaledWidth(source, zoom)) / 2.0;
        top = (ProfileImages.PHOTO_SIZE - ProfileImages.scaledHeight(source, zoom)) / 2.0;
    }

    private void clampPosition() {
        left = Math.min(0, Math.max(ProfileImages.PHOTO_SIZE
                - ProfileImages.scaledWidth(source, zoom), left));
        top = Math.min(0, Math.max(ProfileImages.PHOTO_SIZE
                - ProfileImages.scaledHeight(source, zoom), top));
    }

    private void applyPhoto() {
        try {
            result = ProfileImages.prepare(source, zoom, left, top);
            dispose();
        } catch (IOException | IllegalArgumentException error) {
            JOptionPane.showMessageDialog(this,
                    "사진을 적용하지 못했습니다. 다른 이미지를 선택해 주세요.",
                    "사진 처리 오류", JOptionPane.ERROR_MESSAGE);
        }
    }
}
