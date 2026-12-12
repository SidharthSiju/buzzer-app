package com.buzzer.account;

import com.buzzer.service.GameException;
import org.springframework.http.HttpStatus;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Iterator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns an uploaded profile photo into a small, safe JPEG.
 *
 * The page already shrinks the photo before uploading, but the server never trusts that: it checks the
 * data really is a JPEG or PNG image of sane dimensions, crops it to a centred square, scales it to
 * {@value #SIZE} x {@value #SIZE} and re-encodes it. Re-encoding also drops any hidden metadata
 * (such as the GPS location phones put in photos).
 */
public final class AvatarImages {

    public static final int SIZE = 256;
    /** Longest accepted upload, as base64 text (about 2 MB of image data). */
    private static final int MAX_BASE64_CHARS = 3_000_000;
    /** Refuse absurd dimensions before decoding, so a tiny file can't claim to be a gigantic image. */
    private static final int MAX_SOURCE_PIXELS = 40_000_000;
    private static final float JPEG_QUALITY = 0.85f;
    private static final Pattern DATA_URL = Pattern.compile("^data:(image/(?:jpeg|jpg|png));base64,(.+)$", Pattern.DOTALL);

    private AvatarImages() {
    }

    /**
     * @param dataUrl the photo as a data URL ({@code data:image/jpeg;base64,...} or PNG)
     * @return the processed {@value #SIZE}px JPEG
     */
    public static byte[] fromDataUrl(String dataUrl) {
        if (dataUrl == null || dataUrl.isBlank()) throw bad("No photo was sent.");
        if (dataUrl.length() > MAX_BASE64_CHARS) throw bad("That photo is too large. Pick one under 2 MB.");
        Matcher m = DATA_URL.matcher(dataUrl.trim());
        if (!m.matches()) throw bad("The photo must be a JPEG or PNG image.");
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(m.group(2).replaceAll("\\s", ""));
        } catch (IllegalArgumentException e) {
            throw bad("The photo couldn't be read.");
        }
        return process(raw);
    }

    static byte[] process(byte[] raw) {
        BufferedImage source = read(raw);
        // centred square crop, then scale down; drawn on white so transparent PNGs don't turn black
        int side = Math.min(source.getWidth(), source.getHeight());
        int x = (source.getWidth() - side) / 2;
        int y = (source.getHeight() - side) / 2;
        BufferedImage out = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, SIZE, SIZE);
            g.drawImage(source, 0, 0, SIZE, SIZE, x, y, x + side, y + side, null);
        } finally {
            g.dispose();
        }
        return writeJpeg(out);
    }

    private static BufferedImage read(byte[] raw) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(raw))) {
            if (in == null) throw bad("The photo couldn't be read.");
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) throw bad("The photo must be a JPEG or PNG image.");
            ImageReader reader = readers.next();
            try {
                String format = reader.getFormatName().toLowerCase(java.util.Locale.ROOT);
                if (!format.equals("jpeg") && !format.equals("png")) throw bad("The photo must be a JPEG or PNG image.");
                reader.setInput(in, true, true);
                long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
                if (pixels <= 0 || pixels > MAX_SOURCE_PIXELS) throw bad("That photo's dimensions are too large.");
                BufferedImage img = reader.read(0);
                if (img == null || img.getWidth() < 1 || img.getHeight() < 1) throw bad("The photo couldn't be read.");
                return img;
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof GameException ge) throw ge;
            throw bad("The photo couldn't be read.");
        }
    }

    private static byte[] writeJpeg(BufferedImage img) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(32 * 1024);
        try (ImageOutputStream out = ImageIO.createImageOutputStream(bytes)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(JPEG_QUALITY);
            writer.setOutput(out);
            writer.write(null, new IIOImage(img, null, null), param);
        } catch (IOException e) {
            throw new IllegalStateException("Could not encode the profile photo", e);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }

    private static GameException bad(String message) {
        return new GameException(HttpStatus.BAD_REQUEST, message);
    }
}
