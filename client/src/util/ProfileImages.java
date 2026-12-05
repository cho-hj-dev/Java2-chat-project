package util;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

public final class ProfileImages {
    public static final int PHOTO_SIZE = 200;
    public record PreparedPhoto(BufferedImage preview, String encoded) {}
    private ProfileImages() {}

    public static BufferedImage read(Path file) throws IOException {
        if (!Files.isRegularFile(file) || Files.size(file) > 5L * 1024 * 1024) {
            throw new IOException("5MB 이하의 PNG 또는 JPG 파일을 선택하세요.");
        }
        BufferedImage source;
        try (ImageInputStream input = ImageIO.createImageInputStream(file.toFile())) {
            if (input == null) throw new IOException("이미지를 열 수 없습니다.");
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("지원하지 않는 이미지입니다.");
            ImageReader reader = readers.next();
            try {
                String format = reader.getFormatName();
                if (!format.equalsIgnoreCase("png") && !format.equalsIgnoreCase("jpeg")) {
                    throw new IOException("PNG 또는 JPG 파일만 사용할 수 있습니다.");
                }
                reader.setInput(input, true, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                if (w < 1 || h < 1 || (long) w * h > 20_000_000L) {
                    throw new IOException("이미지는 2천만 화소 이하여야 합니다.");
                }
                source = reader.read(0);
            } finally {
                reader.dispose();
            }
        }
        if (source == null) throw new IOException("이미지를 읽을 수 없습니다.");
        return source;
    }

    public static double scale(BufferedImage source, double zoom) {
        return Math.max((double) PHOTO_SIZE / source.getWidth(),
                (double) PHOTO_SIZE / source.getHeight()) * zoom;
    }

    public static int scaledWidth(BufferedImage source, double zoom) {
        return (int) Math.ceil(source.getWidth() * scale(source, zoom));
    }

    public static int scaledHeight(BufferedImage source, double zoom) {
        return (int) Math.ceil(source.getHeight() * scale(source, zoom));
    }

    public static void draw(Graphics2D g, BufferedImage source,
            double zoom, double left, double top) {
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(source, (int) Math.round(left), (int) Math.round(top),
                scaledWidth(source, zoom), scaledHeight(source, zoom), null);
    }

    public static PreparedPhoto prepare(BufferedImage source,
            double zoom, double left, double top) throws IOException {
        if (source == null || !Double.isFinite(zoom) || zoom < 1 || zoom > 3
                || !Double.isFinite(left) || !Double.isFinite(top)) {
            throw new IllegalArgumentException("사진 조정값이 올바르지 않습니다.");
        }
        left = Math.min(0, Math.max(PHOTO_SIZE - scaledWidth(source, zoom), left));
        top = Math.min(0, Math.max(PHOTO_SIZE - scaledHeight(source, zoom), top));
        BufferedImage result = new BufferedImage(
                PHOTO_SIZE, PHOTO_SIZE, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = result.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, PHOTO_SIZE, PHOTO_SIZE);
            draw(g, source, zoom, left, top);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        if (!ImageIO.write(result, "png", output)) throw new IOException("PNG 변환 실패");
        return new PreparedPhoto(result, Base64.getEncoder().encodeToString(output.toByteArray()));
    }

    public static PreparedPhoto prepare(Path file) throws IOException {
        BufferedImage source = read(file);
        try {
            return prepare(source, 1,
                    (PHOTO_SIZE - scaledWidth(source, 1)) / 2.0,
                    (PHOTO_SIZE - scaledHeight(source, 1)) / 2.0);
        } finally {
            source.flush();
        }
    }
}
