package project.dev.common;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;

public abstract class PlaceholderImages {


    public static byte[] png(String label, int width, int height, int seed) {
        try {
            BufferedImage image = new BufferedImage(
                width,
                height,
                BufferedImage.TYPE_INT_RGB
            );
            Graphics2D g = image.createGraphics();
            Color base = Color.getHSBColor(
                (((seed % 360) + 360) % 360) / 360.0f,
                0.55f,
                0.72f
            );
            g.setColor(base);
            g.fillRect(0, 0, width, height);
            g.setColor(base.darker());
            g.fillRect(0, height / 3, width, height / 3);
            g.setColor(Color.WHITE);
            g.setFont(new Font("SansSerif", Font.BOLD, 20));
            String text = label;
            if (text.length() > 22) {
                text = text.substring(0, 22);
            }
            FontMetrics fm = g.getFontMetrics();
            int x = (width - fm.stringWidth(text)) / 2;
            int y =
                height / 3 + (height / 3 - fm.getHeight()) / 2 + fm.getAscent();
            g.drawString(text, x, y);
            g.dispose();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(
                "Could not generate placeholder image",
                e
            );
        }
    }
}
