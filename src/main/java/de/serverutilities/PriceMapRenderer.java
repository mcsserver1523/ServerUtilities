package de.serverutilities;

import java.util.List;
import org.bukkit.entity.Player;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;

public final class PriceMapRenderer extends MapRenderer {
    private static final int SIZE = 128;
    private static final int LEFT = 8, RIGHT = 119, TOP = 12, BOTTOM = 115;
    // Minecraft map palette indices, including the brightest shade of lime, red and white.
    private static final byte BACKGROUND = 117, GRID = 86, UP = 78, DOWN = 18, NEUTRAL = 34;
    private final byte[] pixels = new byte[SIZE * SIZE];

    public PriceMapRenderer(List<PricePoint> points) {
        super(false);
        java.util.Arrays.fill(pixels, BACKGROUND);
        for (int x = LEFT; x <= RIGHT; x += 22) {
            for (int y = TOP; y <= BOTTOM; y += 3) {
                pixel(x, y, GRID);
            }
        }
        for (int y = TOP; y <= BOTTOM; y += 26) {
            for (int x = LEFT; x <= RIGHT; x += 3) {
                pixel(x, y, GRID);
            }
        }
        if (points.isEmpty()) {
            return;
        }

        double low = points.stream().mapToDouble(PricePoint::price).min().orElseThrow();
        double high = points.stream().mapToDouble(PricePoint::price).max().orElseThrow();
        double change = points.getLast().price() - points.getFirst().price();
        byte color = change == 0 ? NEUTRAL : change > 0 ? UP : DOWN;
        int previousX = LEFT;
        int previousY = (TOP + BOTTOM) / 2;
        // Space updates evenly so simultaneous trades and bursts after inactivity stay visible.
        for (int i = 0; i < points.size(); i++) {
            int x = points.size() == 1 ? RIGHT : LEFT + Math.round((RIGHT - LEFT) * (float) i / (points.size() - 1));
            int y = high == low ? (TOP + BOTTOM) / 2
                : BOTTOM - (int) Math.round((BOTTOM - TOP) * ((points.get(i).price() - low) / (high - low)));
            if (i > 0 || points.size() == 1) {
                line(previousX, previousY, x, y, color);
            }
            previousX = x;
            previousY = y;
        }
        dot(RIGHT, previousY, 4, BACKGROUND);
        dot(RIGHT, previousY, 3, NEUTRAL);
    }

    @Override
    public void render(MapView view, MapCanvas canvas, Player player) {
        // Paper can supply a fresh canvas when a viewer changes ranges.
        for (int i = 0; i < pixels.length; i++) {
            canvas.setPixel(i % SIZE, i / SIZE, pixels[i]);
        }
    }

    private void line(int x, int y, int endX, int endY, byte color) {
        int dx = endX - x;
        int dy = endY - y;
        int steps = Math.max(1, Math.max(dx, Math.abs(dy)));
        for (int i = 0; i <= steps; i++) {
            dot(x + Math.round((float) dx * i / steps), y + Math.round((float) dy * i / steps), 1, color);
        }
    }

    private void dot(int x, int y, int radius, byte color) {
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                if (dx * dx + dy * dy <= radius * radius) {
                    pixel(x + dx, y + dy, color);
                }
            }
        }
    }

    private void pixel(int x, int y, byte color) {
        pixels[y * SIZE + x] = color;
    }
}
