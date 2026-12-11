package com.tahanerino.sculpt3d;

import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.image.WritablePixelFormat;
import javafx.scene.paint.Color;

import java.nio.IntBuffer;

public class PaintTool {

    public enum Brush { SOFT_ROUND, HARD_ROUND, SQUARE }

    public double sizePixels = 24;
    public double opacity = 0.85;
    public Brush brush = Brush.SOFT_ROUND;
    public Color color = Color.web("#d1495b");

    private int[] region = new int[0];

    public void paintAt(EditableMesh mesh, double u, double v) {
        WritableImage img = mesh.getTexture();
        int size = mesh.getTextureSize();
        int cx = (int) Math.round(u * size);
        int cy = (int) Math.round(v * size);
        int r = (int) Math.ceil(sizePixels);

        int x0 = Math.max(0, cx - r), x1 = Math.min(size - 1, cx + r);
        int y0 = Math.max(0, cy - r), y1 = Math.min(size - 1, cy + r);
        if (x0 > x1 || y0 > y1) return;
        int w = x1 - x0 + 1;
        int h = y1 - y0 + 1;
        if (region.length < w * h) region = new int[w * h];

        WritablePixelFormat<IntBuffer> format = PixelFormat.getIntArgbInstance();
        img.getPixelReader().getPixels(x0, y0, w, h, format, region, 0, w);

        double ca = color.getOpacity() * 255;
        double cr = color.getRed() * 255;
        double cg = color.getGreen() * 255;
        double cb = color.getBlue() * 255;

        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                double dx = x - cx, dy = y - cy;
                double alpha;
                switch (brush) {
                    case HARD_ROUND -> alpha = (dx * dx + dy * dy <= sizePixels * sizePixels) ? opacity : 0;
                    case SQUARE -> alpha = (Math.abs(dx) <= sizePixels && Math.abs(dy) <= sizePixels) ? opacity : 0;
                    default -> {
                        double dist = Math.sqrt(dx * dx + dy * dy);
                        double t = 1.0 - Math.min(1.0, dist / sizePixels);
                        alpha = opacity * (t * t * (3 - 2 * t));
                    }
                }
                if (alpha <= 0) continue;
                if (alpha > 1) alpha = 1;

                int idx = (y - y0) * w + (x - x0);
                int argb = region[idx];
                double ea = (argb >>> 24) & 0xff;
                double er = (argb >>> 16) & 0xff;
                double eg = (argb >>> 8) & 0xff;
                double eb = argb & 0xff;
                int na = (int) Math.round(ea + (ca - ea) * alpha);
                int nr = (int) Math.round(er + (cr - er) * alpha);
                int ng = (int) Math.round(eg + (cg - eg) * alpha);
                int nb = (int) Math.round(eb + (cb - eb) * alpha);
                region[idx] = (na << 24) | (nr << 16) | (ng << 8) | nb;
            }
        }

        img.getPixelWriter().setPixels(x0, y0, w, h, format, region, 0, w);
    }

    public void fillAll(EditableMesh mesh) {
        mesh.fillTexture(color);
    }
}
