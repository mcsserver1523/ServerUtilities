package de.serverutilities;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Proxy;
import java.util.List;
import org.bukkit.map.MapCanvas;
import org.junit.jupiter.api.Test;

class PriceChartTest {
    @Test
    void rangeCarriesForwardLastKnownPriceAndIncludesCurrentPrice() {
        long now = TimeRange.DAY.millis() + 100;
        var raw = List.of("103:3", "99:2", "42:1", "102:2.5", "invalid", "106:NaN",
            "107:Infinity", "108:-1", (now + 1) + ":500");
        assertEquals(List.of(new PricePoint(100, 2), new PricePoint(102, 2.5),
            new PricePoint(103, 3), new PricePoint(now, 4)),
            MarketManager.priceHistory(raw, TimeRange.DAY, now, 4));
        assertEquals(List.of(new PricePoint(now, 4)), MarketManager.priceHistory(List.of(), TimeRange.ALL, now, 4));
    }

    @Test
    void simultaneousChangesSpanMapAndRedrawOnNewCanvas() {
        var renderer = new PriceMapRenderer(List.of(new PricePoint(5, 0.05),
            new PricePoint(5, 0.05000001), new PricePoint(5, 0.04999999)));
        byte[] image = render(renderer);
        assertArrayEquals(image, render(renderer));
        byte line = image[64 * 128 + 8];
        assertNotEquals(image[0], line);
        assertEquals(line, image[12 * 128 + 64]);
        assertEquals(line, image[110 * 128 + 116]);
        // A falling curve must remain distinguishable from the area below it.
        assertNotEquals(line, image[100 * 128 + 64]);
    }

    @Test
    void flatChartIsNeutralAndVisibleAcrossTheMap() {
        byte[] flat = render(new PriceMapRenderer(List.of(new PricePoint(1, 2))));
        byte[] same = render(new PriceMapRenderer(List.of(new PricePoint(1, 2), new PricePoint(2, 2))));
        assertArrayEquals(flat, same);
        assertNotEquals(flat[0], flat[63 * 128 + 64]);
        for (int x = 8; x < 115; x++) {
            assertEquals(flat[63 * 128 + 64], flat[63 * 128 + x]);
        }
    }

    private byte[] render(PriceMapRenderer renderer) {
        byte[] image = new byte[128 * 128];
        MapCanvas canvas = (MapCanvas) Proxy.newProxyInstance(MapCanvas.class.getClassLoader(),
            new Class<?>[]{MapCanvas.class}, (proxy, method, args) -> {
                assertEquals("setPixel", method.getName());
                image[(int) args[1] * 128 + (int) args[0]] = (byte) args[2];
                return null;
            });
        renderer.render(null, canvas, null);
        return image;
    }
}
