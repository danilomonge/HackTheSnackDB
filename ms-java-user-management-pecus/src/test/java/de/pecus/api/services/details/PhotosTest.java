package de.pecus.api.services.details;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Uploaded photos become small, upright JPEGs without metadata. */
class PhotosTest {

    /** 400 x 200, red in the top left corner, green in the top right one, otherwise blue. */
    private static byte[] file(String format) throws Exception {
        BufferedImage image = new BufferedImage(400, 200, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 400; x++) {
            for (int y = 0; y < 200; y++) {
                image.setRGB(x, y, (y >= 100 ? Color.BLUE : x < 200 ? Color.RED : Color.GREEN).getRGB());
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, format, out);
        return out.toByteArray();
    }

    private static byte[] withExif(byte[] jpeg, int orientation) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2);
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xE1, 0, 34});
        out.writeBytes("Exif\0\0MM".getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(new byte[] {0, 42, 0, 0, 0, 8, 0, 1, 1, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) orientation, 0, 0,
                0, 0, 0, 0});
        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }

    private static char colour(BufferedImage image, double x, double y) {
        Color c = new Color(image.getRGB((int) (x * image.getWidth()), (int) (y * image.getHeight())));
        return c.getRed() > 150 ? 'R' : c.getGreen() > 150 ? 'G' : 'B';
    }

    /** Expected colours of the corners: top left, top right, bottom left, bottom right. */
    @ParameterizedTest
    @CsvSource({"1,RGBB", "2,GRBB", "3,BBGR", "4,BBRG", "5,RBGB", "6,BRBG", "7,BGBR", "8,GBRB"})
    void photosAreTurnedUpright(int orientation, String corners) throws Exception {
        byte[] result = Photos.shrink(withExif(file("jpeg"), orientation));

        BufferedImage image = ImageIO.read(new ByteArrayInputStream(result));
        assertEquals(orientation >= 5 ? 200 : 400, image.getWidth());
        assertEquals(corners, "" + colour(image, .2, .2) + colour(image, .8, .2)
                + colour(image, .2, .8) + colour(image, .8, .8));
        assertFalse(new String(result, StandardCharsets.ISO_8859_1).contains("Exif"));
    }

    @Test
    void largePhotosAreScaledDown() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3000, 6000, BufferedImage.TYPE_INT_RGB), "jpeg", out);
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(Photos.shrink(out.toByteArray())));
        assertEquals(450, image.getWidth());
        assertEquals(900, image.getHeight());
    }

    @Test
    void otherFilesAreRefused() throws Exception {
        assertTrue(Photos.shrink(file("png")).length > 0);
        assertNull(Photos.shrink(file("gif")));
        assertNull(Photos.shrink("<svg/>".getBytes(StandardCharsets.UTF_8)));
        assertNull(Photos.shrink(new byte[0]));
        byte[] cut = java.util.Arrays.copyOf(file("png"), 60);
        assertNull(Photos.shrink(cut));
    }
}
