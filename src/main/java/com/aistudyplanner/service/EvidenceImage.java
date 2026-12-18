package com.aistudyplanner.service;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;

/** Bound the decoded size and strip camera metadata before sending a page to the examiner. */
final class EvidenceImage {
    private EvidenceImage() {}

    static String toJpeg(byte[] bytes) {
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                if (!Set.of("jpeg", "png").contains(reader.getFormatName().toLowerCase(Locale.ROOT))) return null;
                reader.setInput(stream, true, true);
                int w = reader.getWidth(0);
                int h = reader.getHeight(0);
                if (Math.min(w, h) < 64 || Math.max(w, h) > 12000 || (long) w * h > 50_000_000L) return null;
                int step = (Math.max(w, h) + 2047) / 2048;
                var params = reader.getDefaultReadParam();
                params.setSourceSubsampling(step, step, 0, 0);
                var input = reader.read(0, params);
                var page = new BufferedImage(input.getWidth(), input.getHeight(), BufferedImage.TYPE_INT_RGB);
                var graphics = page.createGraphics();
                try {
                    graphics.drawImage(input, 0, 0, Color.WHITE, null);
                } finally {
                    graphics.dispose();
                }
                var out = new ByteArrayOutputStream();
                if (!ImageIO.write(page, "jpeg", out)) return null;
                return Base64.getEncoder().encodeToString(out.toByteArray());
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }
}
