package com.handpan.autoplay;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.Intent;
import android.graphics.Path;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * Injects taps into whatever is on screen, using the accessibility gesture API.
 *
 * <p>This is the only way to synthesise touches into another app (here: a game) without root or adb.
 * The service deliberately requests almost no accessibility events - it does not read the screen at
 * all, it only dispatches gestures at coordinates the user calibrated.
 */
public class HandpanAccessibilityService extends AccessibilityService {

    private static volatile HandpanAccessibilityService sInstance;

    /** Duration of one pad tap. Long enough to register, short enough to feel instant. */
    private static final long TAP_MS = 24L;

    /** End time of the gesture in flight, and a coordinate to end it early on stop/pause. */
    private volatile long sHoldUntil;
    private volatile float sLastX;
    private volatile float sLastY;

    /** Listeners notified when the binding appears or disappears. */
    public interface Listener {
        void onServiceStateChanged(boolean ready);
    }

    private static final List<Listener> sListeners = new ArrayList<Listener>();

    /** @return the connected service, or null when the user has not enabled it. */
    public static HandpanAccessibilityService get() {
        return sInstance;
    }

    public static boolean isReady() {
        return sInstance != null;
    }

    /** Registers a state listener; it is called immediately with the current state. */
    public static void addListener(Listener listener) {
        if (listener == null) return;
        synchronized (sListeners) {
            if (!sListeners.contains(listener)) sListeners.add(listener);
        }
        listener.onServiceStateChanged(isReady());
    }

    public static void removeListener(Listener listener) {
        if (listener == null) return;
        synchronized (sListeners) {
            sListeners.remove(listener);
        }
    }

    private static void notifyListeners(boolean ready) {
        List<Listener> copy;
        synchronized (sListeners) {
            copy = new ArrayList<Listener>(sListeners);
        }
        for (int i = 0; i < copy.size(); i++) {
            final Listener listener = copy.get(i);
            // Binding can happen on a binder thread; UI listeners must be called on the main thread.
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                try {
                    listener.onServiceStateChanged(ready);
                } catch (RuntimeException ignored) {
                }
            } else {
                new android.os.Handler(android.os.Looper.getMainLooper()).post(
                        new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    listener.onServiceStateChanged(ready);
                                } catch (RuntimeException ignored) {
                                }
                            }
                        });
            }
        }
    }

    /**
     * True when the system lists this service as switched on, whether or not it has bound yet.
     *
     * <p>{@link #isReady()} only knows about the binding, and on several ROMs the switch is on while
     * the binding is still on its way - or never arrives until the service is toggled again. Telling
     * those two states apart is the difference between "wait a moment" and "go toggle it", so the
     * app no longer treats one as the other.
     */
    public static boolean isEnabled(Context context) {
        String flat = null;
        try {
            flat = Settings.Secure.getString(context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        } catch (RuntimeException e) {
            return false;
        }
        if (flat == null || flat.length() == 0) return false;

        String full = context.getPackageName() + "/" + HandpanAccessibilityService.class.getName();
        String shortForm = context.getPackageName() + "/.HandpanAccessibilityService";
        for (String entry : flat.split(":")) {
            String value = entry.trim();
            if (value.equalsIgnoreCase(full) || value.equalsIgnoreCase(shortForm)) return true;
        }
        return false;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        sInstance = this;
        keepAliveForeground();
        AppPrefs.setAccessibilityWanted(this, true);
        AppPrefs.markAccessibilitySeen(this);
        notifyListeners(true);
    }

    /**
     * Raises the service as a low-visibility foreground service.
     *
     * <p>An accessibility service that only waits for gestures is a prime target for idle-time
     * process trimming: the binding disappears after a spell unused, and the next attempt says the
     * switch is on while nothing is listening. A foreground notification is the one supported way
     * to keep that process from being treated as idle.
     */
    private void keepAliveForeground() {
        try {
            android.app.Notification.Builder builder = android.os.Build.VERSION.SDK_INT
                    >= android.os.Build.VERSION_CODES.O
                    ? new android.app.Notification.Builder(this, "handpan")
                    : new android.app.Notification.Builder(this);
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                android.app.NotificationChannel channel = new android.app.NotificationChannel(
                        "handpan", "洛克乐器大师", android.app.NotificationManager.IMPORTANCE_LOW);
                channel.setDescription("自动演奏时保持无障碍服务在线");
                android.app.NotificationManager nm =
                        (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) nm.createNotificationChannel(channel);
                builder.setChannelId("handpan");
            }
            builder.setSmallIcon(R.drawable.ic_launcher)
                    .setContentTitle("洛克乐器大师")
                    .setContentText("无障碍服务在线")
                    .setOngoing(true);
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                builder.setForegroundServiceBehavior(
                        android.app.Notification.FOREGROUND_SERVICE_IMMEDIATE);
            }
            startForeground(1001, builder.build());
        } catch (RuntimeException ignored) {
            // Some ROMs refuse foreground promotion from a bound service; the gesture binding still
            // works while the process lives, this is only the best-effort keep-alive.
        }
    }

    @Override
    public boolean onUnbind(Intent intent) {
        boolean wasReady = sInstance != null;
        sInstance = null;
        AppPrefs.markAccessibilitySeen(this);
        if (wasReady) notifyListeners(false);
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        boolean wasReady = sInstance != null;
        sInstance = null;
        if (wasReady) notifyListeners(false);
        super.onDestroy();
    }

    /** The user explicitly asked for the service in Settings; remember it across process death. */
    public static void rememberWanted(Context context) {
        AppPrefs.setAccessibilityWanted(context, true);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Intentionally unused: we never inspect other apps' content.
    }

    @Override
    public void onInterrupt() {
        // Nothing to interrupt: gestures are one-shot and playback is driven by Playback.
    }

    /**
     * Synthesises a single tap at screen coordinates.
     *
     * @return true when the gesture was accepted by the system.
     */
    public boolean tap(float x, float y) {
        return tapAll(new float[]{x}, new float[]{y});
    }

    /**
     * Presses several pads at the same instant.
     *
     * <p>A {@link GestureDescription} may carry multiple strokes, and they run concurrently, so one
     * dispatch is a genuine multi-finger chord rather than a fast sequence. That matters for a
     * handpan: harmony and bass notes belong on top of the melody, not after it.
     *
     * @return true when the gesture was accepted by the system.
     */
    public boolean tapAll(float[] xs, float[] ys) {
        return tapAll(xs, ys, null);
    }

    /**
     * Presses several pads at the same instant, holding each for its own duration.
     *
     * <p>A held key sings a continuous 啊. Strokes share the same start time but may have different
     * durations, which is exactly what a chord with one long melody note and short accompaniment
     * needs: multiple keys long-pressed together, not a sequence of gestures.
     *
     * @param holdMs duration per stroke, parallel to {@code xs}/{@code ys}; null or short values
     *               mean an ordinary click
     * @return true when the gesture was accepted by the system.
     */
    public boolean tapAll(float[] xs, float[] ys, long[] holdMs) {
        if (xs == null || ys == null) return false;
        int count = Math.min(xs.length, ys.length);
        int limit = GestureDescription.getMaxStrokeCount();
        if (count > limit) count = limit;
        long maxHold = GestureDescription.getMaxGestureDuration();

        GestureDescription.Builder builder = new GestureDescription.Builder();
        int added = 0;
        long longest = 0L;
        for (int i = 0; i < count; i++) {
            if (xs[i] <= 0f || ys[i] <= 0f) continue; // uncalibrated pad
            long duration = holdMs != null && i < holdMs.length ? holdMs[i] : TAP_MS;
            if (duration < 1L) duration = TAP_MS;
            if (duration > maxHold) duration = maxHold;
            if (added == 0) {
                sLastX = xs[i];
                sLastY = ys[i];
            }
            longest = Math.max(longest, duration);
            Path path = new Path();
            path.moveTo(xs[i], ys[i]);
            builder.addStroke(new GestureDescription.StrokeDescription(path, 0L, duration));
            added++;
        }
        if (added == 0) return false; // a gesture with no strokes is rejected by the platform
        try {
            boolean accepted = dispatchGesture(builder.build(), null, null);
            if (accepted) sHoldUntil = SystemClock.uptimeMillis() + longest;
            return accepted;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Ends a held key early when playback is paused or stopped.
     *
     * <p>Android has no gesture-cancel call; dispatching any gesture cancels the one in flight. A
     * short click on the same pad lifts the finger, so the continuous 啊 stops instead of ringing
     * on for the rest of a long note after the user pressed 停止.
     */
    public void cancelHold() {
        if (SystemClock.uptimeMillis() >= sHoldUntil) return;
        sHoldUntil = 0L;
        float x = sLastX;
        float y = sLastY;
        if (x <= 0f || y <= 0f) return;
        try {
            Path path = new Path();
            path.moveTo(x, y);
            dispatchGesture(new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0L, TAP_MS))
                    .build(), null, null);
        } catch (RuntimeException ignored) {
        }
    }
}
