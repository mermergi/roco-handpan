package com.handpan.autoplay;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Turns notes into the pad hits to perform, grouping notes that sound together into one chord.
 *
 * <p>The instrument is polyphonic - the game accepts several pads pressed at once - so collapsing
 * everything to a single melodic line throws away most of the arrangement and leaves pads unused.
 * Notes whose onsets fall inside {@link #CHORD_WINDOW_MS} become one {@link Hit} carrying several
 * pads, which the service then presses together in a single multi-stroke gesture.
 *
 * <p>Extracted from the Activity so it can be tested. That matters: the previous version kept this
 * loop inside {@code MainActivity} where no unit test could reach it, and it shipped with an
 * integer-overflow bug ({@code long lastAt = Long.MIN_VALUE} plus {@code at - lastAt < MIN_GAP_MS})
 * that made the tap list empty for every input.
 */
public final class TapPlanner {

    /** Hits closer together than this are dropped; gesture dispatch cannot resolve them. */
    public static final long MIN_GAP_MS = 60L;

    /** Notes starting within this window are treated as one simultaneous chord. */
    public static final long CHORD_WINDOW_MS = 50L;

    /** Delay before the first hit, giving the user time to switch to the game. */
    public static final long LEAD_IN_MS = 600L;

    /** Duration of a plain click. */
    public static final long TAP_MS = 24L;

    /** A note at least this long earns a hold: a continuous 啊 instead of a click. */
    public static final long LONG_PRESS_MIN_MS = 180L;

    /** Upper bound on one hold, comfortably inside the platform's maximum gesture duration. */
    public static final long MAX_HOLD_MS = 4000L;

    /** Gap left after a hold so the next gesture does not cancel it. */
    private static final long HOLD_TAIL_MS = 40L;

    /** One scheduled hit: one or more pads pressed at the same instant. */
    public static final class Hit {
        /** Pad slots, in priority order (melody first). Never empty. */
        public final int[] slots;
        public final long atMs;
        /** Hold duration of each stroke, parallel to {@link #slots}; all strokes start together. */
        public final long[] holdMs;

        public Hit(int[] slots, long atMs) {
            this(slots, atMs, null);
        }

        public Hit(int[] slots, long atMs, long[] holdMs) {
            this.slots = slots;
            this.atMs = atMs;
            this.holdMs = new long[slots.length];
            for (int i = 0; i < slots.length; i++) {
                long h = holdMs != null && i < holdMs.length ? holdMs[i] : TAP_MS;
                this.holdMs[i] = h > 0 ? h : TAP_MS;
            }
        }

        public int voices() {
            return slots.length;
        }

        /** True when at least one pad is held rather than clicked. */
        public boolean hasHold() {
            for (int i = 0; i < holdMs.length; i++) {
                if (holdMs[i] > TAP_MS) return true;
            }
            return false;
        }
    }

    private TapPlanner() {}

    /**
     * @param maxChord    maximum pads pressed together, capped again by the gesture stroke limit.
     * @param speed       playback speed multiplier; 1.0 keeps the original tempo.
     * @param octaveAware when false every degree uses its base-octave pad.
     * @return hits in ascending time order, possibly empty when there is nothing playable.
     */
    public static List<Hit> plan(List<RawNote> notes, int rootPc, int tonicMidi,
                                 boolean octaveAware, float speed, int maxChord) {
        List<Hit> out = new ArrayList<Hit>();
        if (notes == null || notes.isEmpty()) return out;
        float tempo = speed <= 0f ? 1.0f : speed;
        int cap = Math.min(maxChord < 1 ? 1 : maxChord, PadMapper.spec().maxChord);

        List<RawNote> sorted = new ArrayList<RawNote>(notes);
        Collections.sort(sorted, new Comparator<RawNote>() {
            @Override
            public int compare(RawNote a, RawNote b) {
                if (a.startMs != b.startMs) return a.startMs < b.startMs ? -1 : 1;
                if (a.midi != b.midi) return a.midi > b.midi ? -1 : 1;
                return 0;
            }
        });

        // Guards against the "no previous hit" sentinel overflowing the gap comparison below.
        boolean hasLast = false;
        long lastAt = 0L;

        int index = 0;
        while (index < sorted.size()) {
            long onset = sorted.get(index).startMs;

            List<RawNote> group = new ArrayList<RawNote>();
            while (index < sorted.size() && sorted.get(index).startMs - onset <= CHORD_WINDOW_MS) {
                group.add(sorted.get(index));
                index++;
            }
            if (group.isEmpty()) continue;

            long at = LEAD_IN_MS + Math.round(onset / tempo);
            if (hasLast && at - lastAt < MIN_GAP_MS) continue;
            Hit hit = buildHit(group, at, rootPc, tonicMidi, octaveAware, cap, tempo);
            if (hit.slots.length == 0) continue;
            out.add(hit);
            hasLast = true;
            lastAt = at;
        }
        applyHoldLimits(out);
        return out;
    }

    /**
     * Chooses which pads one chord presses.
     *
     * <p>Order of preference: the highest note (the melody carries the tune), then the lowest (bass
     * supplies the root), then the remaining voices from the top down. Duplicates are folded, since
     * two notes an octave apart still share a single pad on this instrument.
     *
     * <p>Each chosen pad keeps the duration of the note that picked it, so one gesture can hold some
     * pads longer than others - a genuine simultaneous multi-key long press.
     */
    private static Hit buildHit(List<RawNote> group, long at, int rootPc, int tonicMidi,
                                boolean octaveAware, int cap, float tempo) {
        List<RawNote> byPitch = new ArrayList<RawNote>(group);
        Collections.sort(byPitch, new Comparator<RawNote>() {
            @Override
            public int compare(RawNote a, RawNote b) {
                if (a.midi != b.midi) return a.midi > b.midi ? -1 : 1;
                return 0;
            }
        });

        List<Integer> chosen = new ArrayList<Integer>();
        List<Long> holds = new ArrayList<Long>();
        addSlot(chosen, holds, byPitch.get(0), rootPc, tonicMidi, octaveAware, cap, tempo);
        if (byPitch.size() > 1) {
            addSlot(chosen, holds, byPitch.get(byPitch.size() - 1),
                    rootPc, tonicMidi, octaveAware, cap, tempo);
        }
        for (int i = 0; i < byPitch.size() && chosen.size() < cap; i++) {
            addSlot(chosen, holds, byPitch.get(i), rootPc, tonicMidi, octaveAware, cap, tempo);
        }

        int[] slots = new int[chosen.size()];
        long[] durations = new long[chosen.size()];
        for (int i = 0; i < slots.length; i++) {
            slots[i] = chosen.get(i);
            durations[i] = holds.get(i);
        }
        return new Hit(slots, at, durations);
    }

    private static void addSlot(List<Integer> chosen, List<Long> holds, RawNote note,
                                int rootPc, int tonicMidi, boolean octaveAware, int cap,
                                float tempo) {
        if (chosen.size() >= cap) return;
        int slot = PadMapper.slotFor(note.midi, rootPc, tonicMidi, octaveAware);
        if (slot < 0) return;
        if (chosen.contains(slot)) return;
        chosen.add(slot);
        holds.add(Math.max(1L, Math.round(note.durMs / tempo)));
    }

    /**
     * Converts desired note durations into safe hold durations.
     *
     * <p>{@code dispatchGesture} cancels the gesture already in flight, so a hold may never reach
     * into the next hit: it is clipped to the gap (minus a tail), to {@link #MAX_HOLD_MS}, and
     * short notes stay plain clicks. Everything inside one hit still starts at the same instant.
     */
    private static void applyHoldLimits(List<Hit> hits) {
        for (int i = 0; i < hits.size(); i++) {
            Hit hit = hits.get(i);
            long window = i + 1 < hits.size()
                    ? hits.get(i + 1).atMs - hit.atMs - HOLD_TAIL_MS
                    : MAX_HOLD_MS;
            long cap = Math.min(window, MAX_HOLD_MS);
            for (int s = 0; s < hit.holdMs.length; s++) {
                long want = hit.holdMs[s];
                hit.holdMs[s] = want >= LONG_PRESS_MIN_MS && cap >= LONG_PRESS_MIN_MS
                        ? Math.min(want, cap) : TAP_MS;
            }
        }
    }
}
