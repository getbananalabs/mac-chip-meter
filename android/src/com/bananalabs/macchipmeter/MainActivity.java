package com.bananalabs.macchipmeter;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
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

    private static final String USB_STATE = "android.hardware.usb.action.USB_STATE";
    /** Some phones cover the panel with a question about the USB mode whenever the cable is connected. */
    private static final long USB_QUESTION_MS = 10_000;
    private static final long STARTUP_MS = 180_000;
    private static final int RETURN_DELAY_MS = 700;

    private final Handler handler = new Handler();
    private final Runnable returnToFront = this::returnToFront;
    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            boolean connected = intent.getBooleanExtra("configured", false);
            boolean isNew = !isInitialStickyBroadcast() || SystemClock.elapsedRealtime() < STARTUP_MS;
            if (connected && !usbConnected && isNew) {
                usbConnectedAt = SystemClock.elapsedRealtime();
                if (!resumed) handler.postDelayed(returnToFront, RETURN_DELAY_MS);
            }
            usbConnected = connected;
        }
    };

    private boolean resumed;
    private boolean usbConnected;
    private long usbConnectedAt = -USB_QUESTION_MS;
    private PanelView panel;
    private Thread poller;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        panel = new PanelView(this);
        setContentView(panel);
        registerReceiver(usbReceiver, new IntentFilter(USB_STATE));
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        poller = new Thread(this::poll, "poller");
        poller.start();
    }

    @Override
    protected void onPause() {
        poller.interrupt();
        resumed = false;
        boolean justConnected = SystemClock.elapsedRealtime() - usbConnectedAt < USB_QUESTION_MS;
        if (justConnected && !isFinishing()) handler.postDelayed(returnToFront, RETURN_DELAY_MS);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(returnToFront);
        unregisterReceiver(usbReceiver);
        super.onDestroy();
    }

    private void returnToFront() {
        if (!resumed) getSystemService(ActivityManager.class).moveTaskToFront(getTaskId(), 0);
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
