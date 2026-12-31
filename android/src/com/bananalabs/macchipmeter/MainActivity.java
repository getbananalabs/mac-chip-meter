package com.bananalabs.macchipmeter;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONException;
import org.json.JSONObject;

/** Full-screen panel. Polls the agent on the Mac through the USB tunnel once a second. */
public final class MainActivity extends Activity {
    private static final String ENDPOINT = "http://127.0.0.1:8765/data";
    private static final int POLL_INTERVAL_MS = 1000;
    /** Dark enough for the night, still readable. */
    private static final float MIN_BRIGHTNESS = 0.04f;
    /** Largest change per second, so the light never jumps. */
    private static final float BRIGHTNESS_STEP = 0.05f;

    private PanelView panel;
    private Thread poller;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        panel = new PanelView(this);
        setContentView(panel);
    }

    @Override
    protected void onResume() {
        super.onResume();
        poller = new Thread(this::poll, "poller");
        poller.start();
    }

    @Override
    protected void onPause() {
        poller.interrupt();
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        // The panel is the home screen; there is nowhere to go back to.
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) return;
        panel.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    private void poll() {
        while (!Thread.currentThread().isInterrupted()) {
            Snapshot snapshot = null;
            try {
                snapshot = new Snapshot(new JSONObject(fetch()));
            } catch (IOException | JSONException e) {
                // Unplugged cable or a stopped agent: the panel shows it after a few misses.
            }
            final Snapshot result = snapshot;
            runOnUiThread(() -> {
                panel.show(result);
                if (result != null) followBrightness(result.brightness);
            });
            try {
                Thread.sleep(POLL_INTERVAL_MS);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** Moves the screen toward the brightness of the Mac's display, or hands it back to the phone. */
    private void followBrightness(double target) {
        WindowManager.LayoutParams window = getWindow().getAttributes();
        float current = window.screenBrightness;
        float next = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        if (!Double.isNaN(target)) {
            next = Math.max(MIN_BRIGHTNESS, Math.min(1, (float) target));
            if (current >= 0) next = current + Math.max(-BRIGHTNESS_STEP, Math.min(BRIGHTNESS_STEP, next - current));
        }
        if (next == current) return;
        window.screenBrightness = next;
        getWindow().setAttributes(window);
    }

    private static String fetch() throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(ENDPOINT).openConnection();
        connection.setConnectTimeout(2000);
        connection.setReadTimeout(3000);
        try (InputStream in = connection.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
            byte[] buffer = new byte[4096];
            for (int count; (count = in.read(buffer)) > 0; ) out.write(buffer, 0, count);
            return out.toString("UTF-8");
        }
    }
}
