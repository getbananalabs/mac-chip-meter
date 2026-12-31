package com.bananalabs.macchipmeter;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.format.DateFormat;
import android.view.View;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * Draws the panel straight onto a canvas, which keeps it smooth on phones with very little memory.
 * All coordinates are in a 480-unit-high space that is scaled to the screen.
 */
final class PanelView extends View {
    private static final float HEIGHT = 480;
    private static final float MIN_WIDTH = 600;
    private static final float MARGIN = 14;
    private static final float GAP = 12;
    private static final float PADDING = 16;
    private static final float CARDS_TOP = 52;
    private static final float CARDS_BOTTOM = 466;
    private static final float SIDE_WIDTH = 254;
    private static final float METRIC_HEIGHT = 72;
    private static final float FOOTER_HEIGHT = 66;

    private static final int GOLD = 0xFFFFC86E;
    private static final int LOAD_LOW = 0xFF8A5420;
    private static final int LOAD_HIGH = 0xFFFFF8EA;
    private static final int CELL_EMPTY = 0xFF2A2628;
    private static final int TEXT = 0xFFFFFFFF;
    private static final int TEXT_DIM = 0xFFC6C2CC;
    private static final int LINE = 0x1FFFFFFF;
    private static final int OFFLINE_ALPHA = 90;

    private static final int MISSES_UNTIL_OFFLINE = 4;
    private static final int ANIMATION_FRAMES = 6;
    private static final int FRAME_MS = 50;
    private static final double GPU_BUSY_PERCENT = 10;
    private static final int CHART_SECONDS = 60;
    private static final int TRAIL_SECONDS = 30;
    private static final float CORE_DOT_PITCH = 5.5f;

    private static final class Font {
        final Typeface latin;
        final Typeface latinExt;

        Font(Context context, int weight) {
            latin = load(context, "Geist-latin.ttf", weight);
            latinExt = load(context, "Geist-latin-ext.ttf", weight);
        }

        private static Typeface load(Context context, String file, int weight) {
            return new Typeface.Builder(context.getAssets(), file).setFontVariationSettings("'wght' " + weight).build();
        }

        /** The font ships as two subsets; accented letters live in the second one. */
        Typeface forChar(char c) {
            return c >= 0x100 && c < 0x2000 ? latinExt : latin;
        }
    }

    private final Font light;
    private final Font regular;
    private final Font medium;
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shape = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final DotBatch dots = new DotBatch();

    private Snapshot data;
    /** The last seconds of every core, oldest first. The newest value eases towards the current reading. */
    private double[][] coreTrails = new double[0][];
    private double shownCpu;
    private double shownGpu;
    private int framesLeft;
    private int misses;
    private float width;
    private Bitmap background;
    private String backgroundKey = "";

    PanelView(Context context) {
        super(context);
        light = new Font(context, 300);
        regular = new Font(context, 400);
        medium = new Font(context, 500);
    }

    /** Shows a new reading, or counts a miss when it is null. */
    void show(Snapshot snapshot) {
        if (snapshot == null) {
            misses++;
        } else {
            misses = 0;
            data = snapshot;
            advanceTrails();
            framesLeft = ANIMATION_FRAMES;
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        boolean online = misses < MISSES_UNTIL_OFFLINE;
        advanceAnimation(online);
        canvas.drawColor(0xFF000000);
        float scale = getHeight() / HEIGHT;
        width = getWidth() / scale;
        // While the app starts, Android can briefly lay it out in portrait.
        if (width < MIN_WIDTH) return;
        if (data == null) {
            canvas.scale(scale, scale);
            drawHeader(canvas, online);
            return;
        }
        float sideLeft = width - MARGIN - SIDE_WIDTH;
        int metrics = data.showGpu() ? 3 : 2;
        float metricsBottom = data.showApps ? CARDS_TOP + metrics * METRIC_HEIGHT + 18 : CARDS_BOTTOM;
        prepareBackground(sideLeft, metricsBottom);
        canvas.drawBitmap(background, 0, 0, null);
        canvas.scale(scale, scale);
        drawHeader(canvas, online);
        if (!online) canvas.saveLayerAlpha(0, CARDS_TOP, width, CARDS_BOTTOM, OFFLINE_ALPHA);
        drawChipCard(canvas, MARGIN + PADDING, sideLeft - GAP - PADDING);
        drawMetrics(canvas, sideLeft + PADDING, metricsBottom, metrics);
        if (data.showApps) drawApps(canvas, sideLeft + PADDING, metricsBottom + GAP);
        if (!online) canvas.restore();
    }

    private void advanceTrails() {
        if (coreTrails.length != data.cores.length) coreTrails = new double[data.cores.length][TRAIL_SECONDS];
        for (double[] trail : coreTrails) {
            System.arraycopy(trail, 1, trail, 0, TRAIL_SECONDS - 1);
        }
    }

    private void advanceAnimation(boolean online) {
        if (!online || framesLeft == 0 || data == null) return;
        for (int i = 0; i < coreTrails.length; i++) {
            coreTrails[i][TRAIL_SECONDS - 1] += (data.cores[i] - coreTrails[i][TRAIL_SECONDS - 1]) / framesLeft;
        }
        shownCpu += (data.cpu - shownCpu) / framesLeft;
        if (!Double.isNaN(data.gpu)) shownGpu += (data.gpu - shownGpu) / framesLeft;
        if (--framesLeft > 0) postInvalidateDelayed(FRAME_MS);
    }

    // --- Background -------------------------------------------------------------------------

    /** The glass cards are rendered once per layout, so they cost nothing while the panel runs. */
    private void prepareBackground(float sideLeft, float metricsBottom) {
        String key = getWidth() + "x" + getHeight() + ":" + metricsBottom;
        if (key.equals(backgroundKey)) return;
        backgroundKey = key;
        background = Bitmap.createBitmap(getWidth(), getHeight(), Bitmap.Config.RGB_565);
        Canvas canvas = new Canvas(background);
        canvas.scale(getHeight() / HEIGHT, getHeight() / HEIGHT);
        drawGlass(canvas, MARGIN, CARDS_TOP, sideLeft - GAP, CARDS_BOTTOM);
        drawGlass(canvas, sideLeft, CARDS_TOP, width - MARGIN, metricsBottom);
        if (data.showApps) drawGlass(canvas, sideLeft, metricsBottom + GAP, width - MARGIN, CARDS_BOTTOM);
    }

    private static void drawGlass(Canvas canvas, float left, float top, float right, float bottom) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        RectF bounds = new RectF(left, top, right, bottom);
        float slant = (right - left) * 0.4f;
        paint.setShader(new LinearGradient(left, top, left + slant, bottom, 0xFF24222B, 0xFF121116, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(bounds, 22, 22, paint);
        bounds.inset(0.6f, 0.6f);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.2f);
        paint.setShader(new LinearGradient(left, top, left + slant, bottom, 0x70FFFFFF, 0x14FFFFFF, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(bounds, 22, 22, paint);
    }

    // --- Header and side cards --------------------------------------------------------------

    private void drawHeader(Canvas canvas, boolean online) {
        drawText(canvas, data == null ? "Mac" : data.chip, MARGIN + 6, 35, 20, TEXT, medium);
        String status;
        if (!online) {
            status = string(R.string.offline);
        } else if (data == null) {
            status = string(R.string.connecting);
        } else {
            Calendar now = Calendar.getInstance();
            status = DateFormat.getTimeFormat(getContext()).format(now.getTime());
        }
        drawTextRight(canvas, status, width - MARGIN - 6, 35, 20, online ? TEXT_DIM : GOLD, regular);
    }

    private void drawMetrics(Canvas canvas, float left, float bottom, int count) {
        float step = (bottom - CARDS_TOP - 18) / count;
        float top = CARDS_TOP + (step - METRIC_HEIGHT) / 2;
        drawMetric(canvas, left, top, "CPU", number(shownCpu, 0), "%", shownCpu / 100);
        if (data.showGpu()) {
            top += step;
            drawMetric(canvas, left, top, "GPU", number(Double.isNaN(data.gpu) ? data.gpu : shownGpu, 0), "%", shownGpu / 100);
        }
        top += step;
        drawMetric(canvas, left, top, "RAM", number(data.memoryUsed, 0), "GB", data.memoryUsed / data.memoryTotal);
    }

    private void drawMetric(Canvas canvas, float left, float top, String name, String value, String unit, double fraction) {
        float right = left + SIDE_WIDTH - 2 * PADDING;
        drawText(canvas, name, left, top + 50, 20, TEXT, medium);
        float unitWidth = drawTextRight(canvas, unit, right, top + 54, 19, TEXT_DIM, regular);
        drawTextRight(canvas, value, right - unitWidth - 3, top + 54, 46, TEXT, light);
        drawBar(canvas, left, top + 66, right - left, 1, LINE);
        if (fraction > 0) drawBar(canvas, left, top + 66, right - left, (float) Math.min(1, fraction), GOLD);
    }

    private void drawBar(Canvas canvas, float left, float top, float length, float fraction, int color) {
        shape.setStyle(Paint.Style.FILL);
        shape.setColor(color);
        rect.set(left, top, left + length * fraction, top + 4);
        canvas.drawRoundRect(rect, 2, 2, shape);
    }

    private void drawApps(Canvas canvas, float left, float top) {
        float right = left + SIDE_WIDTH - 2 * PADDING;
        drawText(canvas, string(R.string.busiest), left, top + 30, 16, TEXT_DIM, regular);
        drawTextRight(canvas, string(R.string.cores), right, top + 30, 16, TEXT_DIM, regular);
        float baseline = top + 64;
        for (Snapshot.App app : data.apps) {
            if (baseline > CARDS_BOTTOM - 14) break;
            float valueWidth = drawTextRight(canvas, number(app.cores, 1), right, baseline, 18, TEXT_DIM, regular);
            drawText(canvas, ellipsize(app.name, right - left - valueWidth - 12, 18), left, baseline, 18, TEXT, regular);
            baseline += 34;
        }
    }

    // --- Chip card --------------------------------------------------------------------------

    private void drawChipCard(Canvas canvas, float left, float right) {
        float bottom = CARDS_BOTTOM - PADDING;
        if (drawFooter(canvas, left, right)) bottom -= FOOTER_HEIGHT;
        float top = CARDS_TOP + PADDING;
        if (data.showHistory) {
            float chart = !data.showGpu() ? 71 : data.gpuSize.equals("large") ? 47 : 55;
            drawText(canvas, string(R.string.cpu_history), left, bottom - chart - 8, 13, TEXT_DIM, regular);
            drawMeter(canvas, data.cpuHistory, CHART_SECONDS, left, bottom - chart, right, bottom);
            bottom -= chart + 30;
        }
        if (data.showGpu()) {
            boolean large = data.gpuSize.equals("large");
            float height = large ? 47 : 18;
            drawText(canvas, string(R.string.gpu_history), left, bottom - height - 8, 13, TEXT_DIM, regular);
            if (large) drawMeter(canvas, data.gpuHistory, CHART_SECONDS, left, bottom - height, right, bottom);
            else drawStrip(canvas, data.gpuHistory, left, bottom - height, right, bottom);
            bottom -= height + 30;
        }
        int dies = data.dies.size();
        float dieWidth = (right - left - (dies - 1) * 8) / dies;
        for (int i = 0; i < dies; i++) {
            float x = left + i * (dieWidth + 8);
            drawDie(canvas, data.dies.get(i), x, top, x + dieWidth, bottom);
        }
    }

    private void drawDie(Canvas canvas, List<Snapshot.Cluster> clusters, float left, float top, float right, float bottom) {
        rect.set(left, top, right, bottom);
        shape.setStyle(Paint.Style.FILL);
        shape.setColor(0xFF0B0A0F);
        canvas.drawRoundRect(rect, 14, 14, shape);
        drawGlow(canvas, clusters);
        shape.setStyle(Paint.Style.STROKE);
        shape.setStrokeWidth(1);
        shape.setColor(0x2EFFFFFF);
        canvas.drawRoundRect(rect, 14, 14, shape);

        float label = 24;
        float rowGap = 7;
        int labels = 0;
        for (int i = 0; i < clusters.size(); i++) if (startsLevel(clusters, i)) labels++;
        float free = bottom - top - 8 - labels * label - clusters.size() * rowGap;
        float rowHeight = free / clusters.size();

        float x = left + 12;
        float innerWidth = right - left - 24;
        float y = top + 2;
        for (int i = 0; i < clusters.size(); i++) {
            Snapshot.Cluster cluster = clusters.get(i);
            if (startsLevel(clusters, i)) {
                drawText(canvas, cluster.name, x, y + 17, 13, TEXT_DIM, regular);
                y += label;
            }
            float step = (innerWidth + 7) / cluster.cores.length;
            // Wider cells show a longer history, so the dots keep their size on every chip.
            int seconds = Math.max(4, Math.min(TRAIL_SECONDS, Math.round((step - 7) / CORE_DOT_PITCH)));
            for (int k = 0; k < cluster.cores.length; k++) {
                drawMeter(canvas, coreTrails[cluster.cores[k]], seconds, x + k * step, y, x + k * step + step - 7, y + rowHeight);
            }
            y += rowHeight + rowGap;
        }
    }

    private static boolean startsLevel(List<Snapshot.Cluster> clusters, int index) {
        return index == 0 || clusters.get(index).level != clusters.get(index - 1).level;
    }

    /** Warms up the die in the current rect with the average load of its cores. */
    private void drawGlow(Canvas canvas, List<Snapshot.Cluster> clusters) {
        double sum = 0;
        int count = 0;
        for (Snapshot.Cluster cluster : clusters) {
            for (int core : cluster.cores) sum += coreTrails[core][TRAIL_SECONDS - 1];
            count += cluster.cores.length;
        }
        int strength = (int) Math.min(120, 1.2 * sum / Math.max(1, count));
        if (strength < 2) return;
        shape.setShader(new RadialGradient(rect.centerX(), rect.top, rect.width() * 0.75f,
                Color.argb(strength, 255, 170, 70), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(rect, 14, 14, shape);
        shape.setShader(null);
    }

    /** A level meter made of dots: every column is one second, newest on the right, height is the load. */
    private void drawMeter(Canvas canvas, double[] values, int columns, float left, float top, float right, float bottom) {
        float pitch = (right - left) / (columns - 0.25f);
        float dot = pitch * 0.75f;
        int rows = Math.max(2, (int) ((bottom - top + pitch * 0.25f) / pitch));
        float rowPitch = (bottom - top - dot) / (rows - 1);
        dots.begin();
        for (int column = 0; column < columns; column++) {
            int index = values.length - columns + column;
            double load = index < 0 ? 0 : values[index];
            int lit = load < 1 ? 0 : (int) Math.ceil(Math.min(100, load) / 100 * rows);
            for (int row = 0; row < rows; row++) {
                float level = row < lit ? (row + 1f) / rows : 0;
                dots.add(left + column * pitch + dot / 2, bottom - row * rowPitch - dot / 2, level);
            }
        }
        dots.draw(canvas, dot);
    }

    /** One row of blocks for tight layouts: brightness is the load. */
    private void drawStrip(Canvas canvas, double[] values, float left, float top, float right, float bottom) {
        float pitch = (right - left) / (CHART_SECONDS - 0.25f);
        shape.setStyle(Paint.Style.FILL);
        for (int column = 0; column < CHART_SECONDS; column++) {
            int index = values.length - CHART_SECONDS + column;
            double load = index < 0 ? 0 : values[index];
            shape.setColor(load < 1 ? CELL_EMPTY : loadColor((float) load / 100));
            rect.set(left + column * pitch, top, left + (column + 0.75f) * pitch, bottom);
            canvas.drawRoundRect(rect, 2, 2, shape);
        }
    }

    /** Collects dots by color and draws each color in one call, which a slow GPU handles far better. */
    private static final class DotBatch {
        private static final int COLORS = 12;
        private final float[][] points = new float[COLORS + 1][256];
        private final int[] sizes = new int[COLORS + 1];
        private final Paint paint = new Paint();

        DotBatch() {
            paint.setStrokeCap(Paint.Cap.SQUARE);
        }

        void begin() {
            Arrays.fill(sizes, 0);
        }

        /** Level 0 is an unlit dot, anything up to 1 picks the brightness. */
        void add(float x, float y, float level) {
            int color = level <= 0 ? 0 : Math.max(1, Math.round(level * COLORS));
            if (sizes[color] == points[color].length) points[color] = Arrays.copyOf(points[color], sizes[color] * 2);
            points[color][sizes[color]++] = x;
            points[color][sizes[color]++] = y;
        }

        void draw(Canvas canvas, float dot) {
            paint.setStrokeWidth(dot);
            for (int i = 0; i <= COLORS; i++) {
                if (sizes[i] == 0) continue;
                paint.setColor(i == 0 ? CELL_EMPTY : loadColor((float) i / COLORS));
                canvas.drawPoints(points[i], 0, sizes[i], paint);
            }
        }
    }

    /** Dark gold when idle, gold at medium load, almost white at full load. */
    private static int loadColor(float level) {
        return level < 0.6f ? blend(LOAD_LOW, GOLD, level / 0.6f) : blend(GOLD, LOAD_HIGH, (level - 0.6f) / 0.4f);
    }

    private static int blend(int from, int to, float fraction) {
        int red = Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * fraction);
        int green = Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * fraction);
        int blue = Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * fraction);
        return Color.rgb(red, green, blue);
    }

    /** Returns false when every value is switched off or unavailable. */
    private boolean drawFooter(Canvas canvas, float left, float right) {
        List<String[]> stats = new ArrayList<>();
        if (data.showTemperature && !Double.isNaN(data.temperature)) {
            stats.add(new String[] {number(data.temperature, 0) + "°C", string(R.string.temperature)});
        }
        if (data.showPressure) {
            int label = pressureLabel(data.memoryPressure);
            if (label != 0) stats.add(new String[] {string(label), string(R.string.memory_pressure)});
        }
        if (data.showFans && data.fanRpm > 0) {
            stats.add(new String[] {number(Math.round(data.fanRpm / 10) * 10, 0) + " rpm", string(R.string.fans)});
        }
        if (data.showGpu() && data.gpu >= GPU_BUSY_PERCENT && !Double.isNaN(data.gpuWatts)) {
            stats.add(new String[] {number(data.gpuWatts, 0) + " W", string(R.string.gpu_power)});
        }
        if (stats.isEmpty()) return false;
        boolean crowded = stats.size() > 3;
        float valueSize = crowded ? 23 : 26;
        float labelSize = crowded ? 13 : 15;
        float free = right - left;
        float[] widths = new float[stats.size()];
        for (int i = 0; i < widths.length; i++) {
            widths[i] = Math.max(layoutText(null, stats.get(i)[0], 0, 0, valueSize, TEXT, regular),
                    layoutText(null, stats.get(i)[1], 0, 0, labelSize, TEXT_DIM, regular));
            free -= widths[i];
        }
        float x = left;
        for (int i = 0; i < widths.length; i++) {
            drawText(canvas, stats.get(i)[0], x, CARDS_BOTTOM - 40, valueSize, TEXT, regular);
            drawText(canvas, stats.get(i)[1], x, CARDS_BOTTOM - 18, labelSize, TEXT_DIM, regular);
            x += widths[i] + free / Math.max(2, widths.length - 1);
        }
        return true;
    }

    private static int pressureLabel(String pressure) {
        switch (pressure) {
            case "normal": return R.string.pressure_normal;
            case "elevated": return R.string.pressure_elevated;
            case "critical": return R.string.pressure_critical;
            default: return 0;
        }
    }

    // --- Text -------------------------------------------------------------------------------

    private String string(int id) {
        return getResources().getString(id);
    }

    private static String number(double value, int decimals) {
        return Double.isNaN(value) ? "–" : String.format(Locale.US, "%." + decimals + "f", value);
    }

    private String ellipsize(String value, float maxWidth, float size) {
        if (layoutText(null, value, 0, 0, size, TEXT, regular) <= maxWidth) return value;
        int end = value.length();
        while (end > 1 && layoutText(null, value.substring(0, end) + "…", 0, 0, size, TEXT, regular) > maxWidth) end--;
        return value.substring(0, end) + "…";
    }

    private float drawText(Canvas canvas, String value, float x, float baseline, float size, int color, Font font) {
        return layoutText(canvas, value, x, baseline, size, color, font);
    }

    private float drawTextRight(Canvas canvas, String value, float right, float baseline, float size, int color, Font font) {
        float textWidth = layoutText(null, value, 0, 0, size, color, font);
        layoutText(canvas, value, right - textWidth, baseline, size, color, font);
        return textWidth;
    }

    /** Draws runs of characters that share a font file and returns the width; a null canvas only measures. */
    private float layoutText(Canvas canvas, String value, float x, float baseline, float size, int color, Font font) {
        text.setTextSize(size);
        text.setColor(color);
        float cursor = x;
        for (int start = 0, end; start < value.length(); start = end) {
            Typeface typeface = font.forChar(value.charAt(start));
            end = start + 1;
            while (end < value.length() && font.forChar(value.charAt(end)) == typeface) end++;
            text.setTypeface(typeface);
            if (canvas != null) canvas.drawText(value, start, end, cursor, baseline, text);
            cursor += text.measureText(value, start, end);
        }
        return cursor - x;
    }
}
