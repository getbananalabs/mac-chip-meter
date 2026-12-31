package com.bananalabs.macchipmeter;

import android.graphics.Bitmap;
import android.graphics.RectF;
import java.util.List;

/**
 * Renders glass cards with colored light behind them, pixel by pixel.
 *
 * The result is two layers: the glass itself, and the gold light alone. Adding the second layer at
 * any strength gives the same picture as rendering the glass with that much light, so the panel can
 * brighten with the load without rendering anything again.
 */
final class GlassRenderer {
    static final class Layers {
        final Bitmap glass;
        final Bitmap light;

        Layers(Bitmap glass, Bitmap light) {
            this.glass = glass;
            this.light = light;
        }
    }

    /** A band of light across the screen with a soft upper side and a crisp lower one. */
    private static final class Ribbon {
        private static final int STEPS = 1024;
        private static final float REACH = 3.2f;
        private final float[] falloff = new float[STEPS + 1];
        private final float[] center;
        private final float above;
        private final float below;

        Ribbon(float width, float y, float wave, float phase, float above, float below) {
            this.above = above;
            this.below = below;
            center = new float[(int) Math.ceil(width) + 2 * OVERSCAN + 1];
            for (int i = 0; i < center.length; i++) {
                float x = i - OVERSCAN;
                center[i] = y + wave * (float) Math.sin(x / width * 3.4 + phase) - (x / width - 0.5f) * 224;
            }
            for (int i = 0; i < STEPS; i++) {
                float d = i * REACH / STEPS;
                falloff[i] = (float) Math.exp(-d * d);
            }
        }

        float at(float x, float y) {
            float position = Math.max(0, Math.min(center.length - 1.001f, x + OVERSCAN));
            int index = (int) position;
            float middle = center[index] + (center[index + 1] - center[index]) * (position - index);
            float distance = y < middle ? (middle - y) / above : (y - middle) / below;
            return distance >= REACH ? 0 : falloff[(int) (distance * STEPS / REACH)];
        }
    }

    /** How far outside the screen the bent edges can look. */
    private static final int OVERSCAN = 80;
    private static final float[] GOLD_LIGHT = {225, 146, 62};
    private static final float[] BLUE_LIGHT = {16, 55, 108};
    private static final float[] NIGHT = {6, 6, 9};
    private static final float[] TINT = {17, 16, 23};
    private static final float OPEN_BRIGHTNESS = 0.42f;
    private static final float CENTER_BRIGHTNESS = 0.32f;
    private static final float EDGE_BRIGHTNESS = 0.95f;
    /** Width of the rounded edge that bends the light, and how far it bends it. */
    private static final float EDGE = 17;
    private static final float BEND = 69;
    private static final float SHADOW = 8;
    /** Direction towards the lamp at the top left. */
    private static final float LAMP_X = -0.55f;
    private static final float LAMP_Y = -0.835f;

    private final Ribbon gold;
    private final Ribbon blue;
    private final float[] base = new float[3];
    private int noise = 1;
    /** Distance to the edge of the last measured card, negative inside, and the direction out of it. */
    private float distance;
    private float normalX;
    private float normalY;
    private float goldAmount;

    private GlassRenderer(float width) {
        gold = new Ribbon(width, 190, 80, 0.3f, 150, 24);
        blue = new Ribbon(width, 455, 46, 2.3f, 105, 20);
    }

    /** Takes a moment on a slow phone, so call it off the main thread. Cards are in units of 1/scale pixels. */
    static Layers render(int pixelWidth, int pixelHeight, float scale, List<RectF> cards, float radius) {
        GlassRenderer renderer = new GlassRenderer(pixelWidth / scale);
        Bitmap glass = Bitmap.createBitmap(pixelWidth, pixelHeight, Bitmap.Config.ARGB_8888);
        Bitmap light = Bitmap.createBitmap(pixelWidth, pixelHeight, Bitmap.Config.ARGB_8888);
        int[] glassRow = new int[pixelWidth];
        int[] lightRow = new int[pixelWidth];
        for (int row = 0; row < pixelHeight; row++) {
            float y = (row + 0.5f) / scale;
            for (int column = 0; column < pixelWidth; column++) {
                renderer.shade((column + 0.5f) / scale, y, scale, cards, radius);
                float amount = renderer.goldAmount;
                glassRow[column] = renderer.pack(renderer.base[0], renderer.base[1], renderer.base[2]);
                lightRow[column] = renderer.pack(GOLD_LIGHT[0] * amount, GOLD_LIGHT[1] * amount, GOLD_LIGHT[2] * amount);
            }
            glass.setPixels(glassRow, 0, pixelWidth, 0, row, pixelWidth, 1);
            light.setPixels(lightRow, 0, pixelWidth, 0, row, pixelWidth, 1);
        }
        return new Layers(glass, light);
    }

    /** Computes one point: the light in the open, or what the nearest card makes of it. */
    private void shade(float x, float y, float scale, List<RectF> cards, float radius) {
        float shadow = 1;
        float cover = 0;
        RectF card = null;
        for (RectF candidate : cards) {
            if (x < candidate.left - SHADOW || x > candidate.right + SHADOW
                    || y < candidate.top - SHADOW || y > candidate.bottom + SHADOW) continue;
            // A low card becomes a pill.
            measure(x, y, candidate, Math.min(radius, candidate.height() / 2));
            if (distance > 0) shadow *= 1 - 0.35f * (float) Math.exp(-distance / 4);
            cover = Math.max(0, Math.min(1, 0.5f - distance * scale));
            if (cover > 0) {
                card = candidate;
                break;
            }
        }
        float open = OPEN_BRIGHTNESS * shadow;
        float blueAmount = cover < 1 ? blue.at(x, y) * open : 0;
        goldAmount = cover < 1 ? gold.at(x, y) * open : 0;
        for (int i = 0; i < 3; i++) base[i] = NIGHT[i] * open + BLUE_LIGHT[i] * blueAmount;
        if (card != null) shadeGlass(x, y, card, cover);
    }

    private void shadeGlass(float x, float y, RectF card, float cover) {
        float depth = Math.max(0, -distance);
        float slope = Math.max(0, 1 - depth / EDGE);
        slope *= slope;
        float lookX = x - normalX * slope * BEND;
        float lookY = y - normalY * slope * BEND;
        float brightness = CENTER_BRIGHTNESS + (EDGE_BRIGHTNESS - CENTER_BRIGHTNESS) * slope;
        float blueAmount = blue.at(lookX, lookY) * brightness;
        float shine = sheen(x, y, card) + (depth < EDGE ? highlight(depth) : 0);
        for (int i = 0; i < 3; i++) {
            float inside = NIGHT[i] * brightness + BLUE_LIGHT[i] * blueAmount + TINT[i] * (1 - slope / 2) + shine;
            base[i] += (inside - base[i]) * cover;
        }
        goldAmount += (gold.at(lookX, lookY) * brightness - goldAmount) * cover;
    }

    /** A bright line along the edge, strongest where it faces the lamp and again on the opposite side. */
    private float highlight(float depth) {
        float facing = normalX * LAMP_X + normalY * LAMP_Y;
        float towards = facing > 0 ? (float) Math.pow(facing, 1.6) : 0;
        float away = facing < 0 ? (float) Math.pow(-facing, 2.2) : 0;
        return bell((depth - 0.8f) / 0.75f) * (38 + 200 * towards + 105 * away)
                + bell((depth - 4.2f) / 2.6f) * (34 * towards + 16 * away);
    }

    private static float bell(float x) {
        return x * x > 12 ? 0 : (float) Math.exp(-x * x);
    }

    /** A faint reflection that fades from the top left corner. */
    private static float sheen(float x, float y, RectF card) {
        float position = ((y - card.top) / card.height() + (x - card.left) / card.width() * 0.35f) / 0.42f;
        if (position >= 1) return 0;
        position = Math.max(0, position);
        return 13 * (1 - position * position * (3 - 2 * position));
    }

    private void measure(float x, float y, RectF card, float radius) {
        float fromCenterX = x - card.centerX();
        float fromCenterY = y - card.centerY();
        float cornerX = Math.abs(fromCenterX) - card.width() / 2 + radius;
        float cornerY = Math.abs(fromCenterY) - card.height() / 2 + radius;
        normalX = 0;
        normalY = 0;
        if (cornerX > 0 && cornerY > 0) {
            float length = (float) Math.sqrt(cornerX * cornerX + cornerY * cornerY);
            distance = length - radius;
            normalX = Math.signum(fromCenterX) * cornerX / length;
            normalY = Math.signum(fromCenterY) * cornerY / length;
        } else if (cornerX > cornerY) {
            distance = cornerX - radius;
            normalX = Math.signum(fromCenterX);
        } else {
            distance = cornerY - radius;
            normalY = Math.signum(fromCenterY);
        }
    }

    /** Rounds up or down at random, which hides the steps in dark gradients. */
    private int pack(float red, float green, float blue) {
        noise = noise * 1664525 + 1013904223;
        float dither = (noise >>> 8) / (float) (1 << 24);
        return 0xFF000000 | channel(red + dither) << 16 | channel(green + dither) << 8 | channel(blue + dither);
    }

    private static int channel(float value) {
        return value >= 255 ? 255 : (int) value;
    }
}
