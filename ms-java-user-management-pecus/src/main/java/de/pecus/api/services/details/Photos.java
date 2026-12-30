package de.pecus.api.services.details;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Set;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/**
 * Turns an uploaded JPEG or PNG into a small JPEG. Nothing of the original file is kept,
 * so its metadata (such as the place a phone photo was taken) is gone as well.
 */
public final class Photos {

    /** Longest side of a stored photo in pixels. */
    static final int MAX_SIDE = 900;
    /** Refused before decoding: more pixels than any phone photo. */
    static final long MAX_PIXELS = 120_000_000L;
    private static final Set<String> FORMATS = Set.of("jpeg", "png");

    private Photos() {
    }

    /** The photo as a JPEG of at most {@link #MAX_SIDE} pixels, or null if this is no usable JPEG or PNG. */
    public static byte[] shrink(byte[] upload) {
        try {
            BufferedImage image = read(upload);
            return image == null ? null : jpeg(image, orientation(upload));
        } catch (IOException | RuntimeException e) {
            return null; // damaged or disguised file
        }
    }

    private static BufferedImage read(byte[] upload) throws IOException {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(upload))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                if (!FORMATS.contains(reader.getFormatName().toLowerCase(java.util.Locale.ROOT))) {
                    return null;
                }
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if ((long) width * height > MAX_PIXELS) {
                    return null;
                }
                // Skips pixels while decoding, so a large photo never fills the memory.
                ImageReadParam param = reader.getDefaultReadParam();
                int step = Math.max(1, Math.max(width, height) / (2 * MAX_SIDE));
                param.setSourceSubsampling(step, step, 0, 0);
                return reader.read(0, param);
            } finally {
                reader.dispose();
            }
        }
    }

    private static byte[] jpeg(BufferedImage image, int orientation) throws IOException {
        int width = image.getWidth();
        int height = image.getHeight();
        double scale = Math.min(1.0, (double) MAX_SIDE / Math.max(width, height));
        int w = Math.max(1, (int) Math.round(width * scale));
        int h = Math.max(1, (int) Math.round(height * scale));
        boolean sideways = orientation >= 5;
        BufferedImage result = new BufferedImage(sideways ? h : w, sideways ? w : h, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = result.createGraphics();
        graphics.setColor(Color.WHITE); // behind transparent PNGs
        graphics.fillRect(0, 0, result.getWidth(), result.getHeight());
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        graphics.transform(upright(orientation, w, h));
        graphics.drawImage(image, 0, 0, w, h, null);
        graphics.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(result, "jpeg", out);
        return out.toByteArray();
    }

    /** Undoes the rotation or mirroring that EXIF orientations 2 to 8 describe. */
    private static AffineTransform upright(int orientation, int w, int h) {
        return switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
            case 8 -> new AffineTransform(0, -1, 1, 0, 0, w);
            default -> new AffineTransform();
        };
    }

    /** The EXIF orientation of a JPEG (1 = upright, also if there is none). */
    static int orientation(byte[] file) {
        int at = 2;
        while (at + 4 < file.length && (file[at] & 0xFF) == 0xFF && (file[at + 1] & 0xFF) != 0xDA) {
            int length = number(file, at + 2, 2, false);
            if ((file[at + 1] & 0xFF) == 0xE1 && at + 18 < file.length && file[at + 4] == 'E' && file[at + 5] == 'x') {
                int tiff = at + 10;
                boolean little = file[tiff] == 'I';
                int entries = tiff + number(file, tiff + 4, 4, little);
                if (entries < tiff || entries + 2 > file.length) {
                    return 1;
                }
                int count = number(file, entries, 2, little);
                for (int entry = entries + 2; count > 0 && entry + 12 <= file.length; entry += 12, count--) {
                    if (number(file, entry, 2, little) == 0x0112) {
                        int value = number(file, entry + 8, 2, little);
                        return value >= 1 && value <= 8 ? value : 1;
                    }
                }
                return 1;
            }
            if (length < 2) {
                return 1;
            }
            at += 2 + length;
        }
        return 1;
    }

    private static int number(byte[] file, int at, int bytes, boolean little) {
        int value = 0;
        for (int i = 0; i < bytes; i++) {
            value = value << 8 | file[little ? at + bytes - 1 - i : at + i] & 0xFF;
        }
        return value;
    }
}
