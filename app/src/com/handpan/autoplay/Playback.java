package com.handpan.autoplay;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.List;

/**
 * Schedules pad taps in real time and hands each one to the accessibility service.
 *
 * <p>Playback runs on the process main looper. That process is kept alive by the accessibility
 * service, so the user is free to switch into the game once the countdown ends.
 */
public final class Playback {

    /** One scheduled pad hit. */
    /** One scheduled hit: one pad, or several pads pressed together as a chord. */
    public static final class Tap {
        public final float[] xs;
        public final float[] ys;
        public final long atMs;
        /** Hold duration per stroke, parallel to {@link #xs}; null = ordinary clicks. */
        public final long[] holdMs;

        public Tap(float[] xs, float[] ys, long atMs) {
            this(xs, ys, atMs, null);
        }

        public Tap(float[] xs, float[] ys, long atMs, long[] holdMs) {
            this.xs = xs;
            this.ys = ys;
            this.atMs = atMs;
            this.holdMs = holdMs;
        }

        public int voices() {
            return xs == null ? 0 : xs.length;
        }
    }

    public interface Listener {
        void onProgress(int done, int total);

        void onFinish(boolean completed);
    }

    private static final Handler HANDLER = new Handler(Looper.getMainLooper());

    /** How often the scheduler wakes up. Small enough for musical timing, cheap while idle. */
    private static final long TICK_MS = 4L;

    /** Upper bound on taps dispatched in one tick, so a huge backlog cannot stall the UI thread. */
    private static final int MAX_TAPS_PER_TICK = 32;

    /**
     * Minimum spacing between two dispatches to the system, in milliseconds.
     *
     * <p>{@code dispatchGesture} cancels whatever gesture is already running, so firing the next tap
     * while the previous one (a click or a hold) is still in flight throws that note away.
     * {@link TapPlanner} clips every hold to leave this much room before the next hit.
     */
    private static final long MIN_DISPATCH_GAP_MS = 40L;

    /**
     * How many times a refused tap is retried before it is given up on.
     *
     * <p>Retrying matters because a refusal is not rare - the platform rejects a dispatch while
     * another gesture is in progress, and it does so under exactly the load this app runs in, with a
     * game in the foreground. Dropping the tap on the floor is what makes a song sound like it is
     * missing notes. The cap stops a dead service from stalling playback forever.
     */
    private static final int MAX_DISPATCH_ATTEMPTS = 3;

    private static List<Tap> sTaps;
    private static int sIndex;
    private static Listener sListener;

    /** Taps the system refused outright, after every retry. Reported, so silence is never the answer. */
    private static int sDropped;

    /** When the last gesture was handed to the system, and how often the current tap has failed. */
    private static long sLastDispatchAt;
    private static int sAttempts;

    /** Waiting for the accessibility binder to come back; the schedule holds its place. */
    private static boolean sWaitingForService;
    private static int sServiceWaitAttempts;
    private static final long SERVICE_RETRY_MS = 250L;
    private static final int SERVICE_WAIT_LIMIT = 40; // 10 seconds
    private static final HandpanAccessibilityService.Listener SERVICE_LISTENER =
            new HandpanAccessibilityService.Listener() {
                @Override
                public void onServiceStateChanged(boolean ready) {
                    if (ready && sWaitingForService) {
                        HANDLER.removeCallbacks(TICK);
                        HANDLER.post(TICK);
                    }
                }
            };

    /** Elapsed-time bookkeeping, including pauses. Pure logic so it can be unit tested. */
    private static final ScheduleClock CLOCK = new ScheduleClock();

    private Playback() {}

    public static boolean isPlaying() {
        return CLOCK.isRunning();
    }

    /** True while playback is held: the schedule stops advancing until {@link #resume()}. */
    public static synchronized boolean isPaused() {
        return CLOCK.isPaused();
    }

    /** Freezes playback, remembering how far it had got. */
    public static synchronized void pause() {
        if (!CLOCK.isRunning() || CLOCK.isPaused()) return;
        CLOCK.pause(SystemClock.uptimeMillis());
        HANDLER.removeCallbacks(TICK);
        HandpanAccessibilityService service = HandpanAccessibilityService.get();
        if (service != null) service.cancelHold();
    }

    public static synchronized void resume() {
        if (!CLOCK.isPaused()) return;
        CLOCK.resume(SystemClock.uptimeMillis());
        HANDLER.postDelayed(TICK, TICK_MS);
    }

    public static int progressIndex() {
        return sIndex;
    }

    public static int total() {
        return sTaps == null ? 0 : sTaps.size();
    }

    private static final Runnable TICK = new Runnable() {
        @Override
        public void run() {
            if (!CLOCK.isRunning()) return;
            if (CLOCK.isPaused()) return; // paused: do not reschedule

            HandpanAccessibilityService service = HandpanAccessibilityService.get();
            if (service == null) {
                // Android can unbind an accessibility service when the process is reclaimed. That is
                // not a reason to abandon a run that is already on schedule: hold position and wait
                // for the binder, rather than returning to the game with a silent, "finished" run.
                sWaitingForService = true;
                if (sServiceWaitAttempts < SERVICE_WAIT_LIMIT) {
                    sServiceWaitAttempts++;
                    HANDLER.postDelayed(this, SERVICE_RETRY_MS);
                    return;
                }
                finish(false);
                return;
            }
            if (sWaitingForService) {
                sWaitingForService = false;
                sServiceWaitAttempts = 0;
            }

            long elapsed = CLOCK.elapsed(SystemClock.uptimeMillis());
            int dispatched = 0;
            while (sIndex < sTaps.size()
                    && sTaps.get(sIndex).atMs <= elapsed
                    && dispatched < MAX_TAPS_PER_TICK) {
                if (SystemClock.uptimeMillis() - sLastDispatchAt < MIN_DISPATCH_GAP_MS) break;

                Tap tap = sTaps.get(sIndex);
                if (service.tapAll(tap.xs, tap.ys, tap.holdMs)) {
                    sLastDispatchAt = SystemClock.uptimeMillis();
                    sAttempts = 0;
                    sIndex++;
                    dispatched++;
                } else {
                    // Refused: the system already had a gesture in flight, or would not take this
                    // one at all. Try the same note again next tick rather than skipping it.
                    sAttempts++;
                    if (sAttempts < MAX_DISPATCH_ATTEMPTS) break;
                    sAttempts = 0;
                    sDropped++;
                    sIndex++;
                }
            }

            if (sIndex >= sTaps.size()) {
                finish(true);
                return;
            }
            if (sListener != null) sListener.onProgress(sIndex, sTaps.size());
            HANDLER.postDelayed(this, TICK_MS);
        }
    };

    /** Starts playback of a pre-sorted tap list whose {@code atMs} are relative to start. */
    public static synchronized void start(List<Tap> taps, Listener listener) {
        stop();
        sTaps = taps;
        sIndex = 0;
        sAttempts = 0;
        sDropped = 0;
        sWaitingForService = false;
        sServiceWaitAttempts = 0;
        sLastDispatchAt = 0L;
        sListener = listener;
        HandpanAccessibilityService.addListener(SERVICE_LISTENER);
        CLOCK.start(SystemClock.uptimeMillis());
        if (sListener != null) sListener.onProgress(0, taps.size());
        HANDLER.postDelayed(TICK, TICK_MS);
    }

    /**
     * How many taps the system refused in the run just finished.
     *
     * <p>Non-zero means the notes were scheduled but the device would not take the gestures - the one
     * failure that used to be completely silent, and therefore indistinguishable from "the game
     * ignored me".
     */
    public static int dropped() {
        return sDropped;
    }

    public static synchronized void stop() {
        if (!CLOCK.isRunning()) return;
        HandpanAccessibilityService service = HandpanAccessibilityService.get();
        if (service != null) service.cancelHold();
        finish(false);
    }

    private static void finish(boolean completed) {
        CLOCK.reset();
        HANDLER.removeCallbacks(TICK);
        HandpanAccessibilityService.removeListener(SERVICE_LISTENER);
        Listener l = sListener;
        sListener = null;
        if (l != null) l.onFinish(completed);
    }
}
