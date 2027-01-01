package com.handpan.autoplay;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persisted settings: the nine calibrated pad positions, the key, playback speed and BPM.
 *
 * <p>Pads are addressed by {@code slot} 0..8, in the instrument's on-screen order
 * (see {@link PadMapper}).
 */
public final class AppPrefs {

    private static final String FILE = "handpan_prefs";
    /** Kept for callers that allocate fixed default arrays; use {@link #slotCount} for live access. */
    public static final int SLOTS = PadMapper.SLOTS;

    public static int slotCount() {
        return PadMapper.slotCount();
    }

    private static final String K_X = "pad_x_";
    private static final String K_Y = "pad_y_";
    /**
     * Calibration is shared by every instrument: slot N is the Nth key on screen, no matter which
     * template is active. Calibrating once is enough; switching templates never wipes it.
     */
    private static String padKey(String stem, int slot) {
        return stem + slot;
    }
    private static final String K_CAL_W = "cal_display_w";
    private static final String K_CAL_H = "cal_display_h";
    private static final String K_KEY = "key_name";
    private static final String K_SPEED = "speed";
    private static final String K_BPM = "bpm";
    private static final String K_USE_ZERO = "use_zero";
    private static final String K_LAYOUT = "layout_version";
    private static final String K_MODE = "play_mode";
    private static final String K_ACTIVE_GROUP = "active_group";
    private static final String K_IMPORT_GROUP = "import_group";
    private static final String K_CHORD = "chord_limit";
    /** One-time repair for the spinner rebuild that used to overwrite the limit with 1. */
    private static final String K_CHORD_RECOVERED = "chord_recovered_v1";
    private static final String K_INSTRUMENT = "instrument_id";
    private static final String K_A11Y_PREF = "accessibility_preferred";
    private static final String K_A11Y_SEEN = "accessibility_last_seen";

    /** How many pads may be pressed together. The instrument has nine; more than that is moot. */
    public static final int[] MAX_CHORD_OPTIONS = {1, 2, 3, 4, 5, 6, 9};

    public static final int DEFAULT_CHORD = 4;

    /**
     * Bumped whenever the meaning of a calibration slot changes. The 9-pad octave layout replaced
     * the earlier 8-pad digits 1-7+0 layout, so slot 7 no longer means the same key; a stored
     * calibration from the old layout must be discarded instead of silently mis-tapped.
     */
    public static final int LAYOUT_VERSION = 2;

    private AppPrefs() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** Name of a slot as shown to the user, e.g. slot 0 -> "高音 1". */
    public static String digitOf(int slot) {
        return PadMapper.labelOf(slot);
    }

    /** Human name of the active instrument template. */
    public static String instrumentName(Context c) {
        int id = getInstrumentId(c);
        for (int i = 0; i < Instruments.ALL.length; i++) {
            if (Instruments.ALL[i].id == id) return Instruments.names()[i];
        }
        return Instruments.names()[0];
    }

    public static void setPad(Context c, int slot, float x, float y) {
        sp(c).edit()
                .putFloat(padKey(K_X, slot), x)
                .putFloat(padKey(K_Y, slot), y)
                .apply();
    }

    /** @return {x, y} or null when this slot has not been calibrated. */
    public static float[] getPad(Context c, int slot) {
        SharedPreferences p = sp(c);
        if (!p.contains(padKey(K_X, slot))) return null;
        return new float[]{p.getFloat(padKey(K_X, slot), 0f),
                p.getFloat(padKey(K_Y, slot), 0f)};
    }

    /** One-time copy of the old per-template calibration into the shared keys. */
    private static void migrateCalibration(Context c) {
        SharedPreferences p = sp(c);
        SharedPreferences.Editor e = null;
        for (int inst = 0; inst < Instruments.ALL.length; inst++) {
            int id = Instruments.ALL[inst].id;
            for (int s = 0; s < Instruments.ALL[inst].slots; s++) {
                String scopedX = K_X + "i" + id + "_" + s;
                String scopedY = K_Y + "i" + id + "_" + s;
                if (p.contains(scopedX) && !p.contains(padKey(K_X, s))) {
                    if (e == null) e = p.edit();
                    e.putFloat(padKey(K_X, s), p.getFloat(scopedX, 0f));
                    e.putFloat(padKey(K_Y, s), p.getFloat(scopedY, 0f));
                }
            }
        }
        if (e != null) e.apply();
    }

    public static boolean hasCalibration(Context c) {
        for (int i = 0; i < slotCount(); i++) {
            if (getPad(c, i) == null) return false;
        }
        return true;
    }

    public static int calibratedCount(Context c) {
        int n = 0;
        for (int i = 0; i < slotCount(); i++) {
            if (getPad(c, i) != null) n++;
        }
        return n;
    }

    public static void clearCalibration(Context c) {
        SharedPreferences.Editor e = sp(c).edit();
        // Clean legacy unscoped slots too; old installs used them before templates existed.
        for (int i = 0; i < 32; i++) {
            e.remove(K_X + i);
            e.remove(K_Y + i);
        }
        // Templates share the same preference file, so wipe every template's scoped keys too.
        for (int inst = 0; inst < Instruments.ALL.length; inst++) {
            int id = Instruments.ALL[inst].id;
            for (int i = 0; i < Instruments.ALL[inst].slots; i++) {
                e.remove(K_X + "i" + id + "_" + i);
                e.remove(K_Y + "i" + id + "_" + i);
            }
        }
        e.apply();
    }

    public static void setCalibrationDisplay(Context c, int w, int h) {
        sp(c).edit().putInt(K_CAL_W, w).putInt(K_CAL_H, h).apply();
    }

    public static int calWidth(Context c) {
        return sp(c).getInt(K_CAL_W, 0);
    }

    public static int calHeight(Context c) {
        return sp(c).getInt(K_CAL_H, 0);
    }

    public static String getKey(Context c) {
        return sp(c).getString(K_KEY, "C");
    }

    public static void setKey(Context c, String key) {
        sp(c).edit().putString(K_KEY, key).apply();
    }

    public static int getRootPitchClass(Context c) {
        int pc = ScaleMapper.rootPitchClass(getKey(c));
        return pc < 0 ? 0 : pc;
    }

    /** Playback speed multiplier. 1.0 = original tempo. */
    public static float getSpeed(Context c) {
        return sp(c).getFloat(K_SPEED, 1.0f);
    }

    public static void setSpeed(Context c, float v) {
        sp(c).edit().putFloat(K_SPEED, v).apply();
    }

    /** Beats per minute used by the numbered-notation text parser. */
    public static int getBpm(Context c) {
        return sp(c).getInt(K_BPM, 90);
    }

    public static void setBpm(Context c, int v) {
        sp(c).edit().putInt(K_BPM, v).apply();
    }

    public static boolean getUseZeroPad(Context c) {
        return sp(c).getBoolean(K_USE_ZERO, false);
    }

    public static void setUseZeroPad(Context c, boolean v) {
        sp(c).edit().putBoolean(K_USE_ZERO, v).apply();
    }

    public static int getLayoutVersion(Context c) {
        return sp(c).getInt(K_LAYOUT, 0);
    }

    public static void setLayoutVersion(Context c, int v) {
        sp(c).edit().putInt(K_LAYOUT, v).apply();
    }

    /**
     * Drops a calibration recorded under an older pad layout.
     *
     * @return true when a stale calibration was discarded and the user must recalibrate.
     */
    public static boolean discardStaleCalibration(Context c) {
        if (getLayoutVersion(c) == LAYOUT_VERSION) return false;
        boolean had = calibratedCount(c) > 0;
        clearCalibration(c);
        setLayoutVersion(c, LAYOUT_VERSION);
        return had;
    }

    // ---------------------------------------------------------------- play modes

    /** Play just the selected song, then stop. */
    public static final int MODE_SINGLE = 0;
    /** After each song, continue with the next entry of the active group, wrapping inside it. */
    public static final int MODE_SEQUENCE = 1;
    /** After each song, continue with a random other entry of the active group. */
    public static final int MODE_RANDOM = 2;

    /** Labels for the mode spinner, indexed by the MODE_* constants. */
    public static final String[] MODE_LABELS = {"单曲循环", "组内循环（接下一首）", "组内随机演奏"};

    public static int getPlayMode(Context c) {
        return sp(c).getInt(K_MODE, MODE_SINGLE);
    }

    public static void setPlayMode(Context c, int mode) {
        sp(c).edit().putInt(K_MODE, mode).apply();
    }

    // ---------------------------------------------------------------- active group

    /** Group used for chained playback and the floating next/previous controls. */
    public static String getActiveGroup(Context c) {
        String g = sp(c).getString(K_ACTIVE_GROUP, SongLibrary.DEFAULT_GROUP);
        // Old installs used "" for 未分组, "*" for 全部曲目, and 默认分组 for the built-in 手碟 group.
        return g == null || g.length() == 0 || SongLibrary.GROUP_ALL.equals(g)
                || SongLibrary.LEGACY_DEFAULT_GROUP.equals(g)
                ? SongLibrary.DEFAULT_GROUP : g;
    }

    public static void setActiveGroup(Context c, String group) {
        sp(c).edit().putString(K_ACTIVE_GROUP,
                group == null || SongLibrary.LEGACY_DEFAULT_GROUP.equals(group)
                        ? SongLibrary.DEFAULT_GROUP : group).apply();
    }

    /** Last group picked in the import dialog, pre-selected next time. */
    public static String getImportGroup(Context c) {
        String g = sp(c).getString(K_IMPORT_GROUP, SongLibrary.DEFAULT_GROUP);
        return g == null || g.length() == 0 || SongLibrary.LEGACY_DEFAULT_GROUP.equals(g)
                ? SongLibrary.DEFAULT_GROUP : g;
    }

    public static void setImportGroup(Context c, String group) {
        sp(c).edit().putString(K_IMPORT_GROUP,
                group == null || SongLibrary.LEGACY_DEFAULT_GROUP.equals(group)
                        ? SongLibrary.DEFAULT_GROUP : group).apply();
    }

    /**
     * Most pads pressed in one chord.
     *
     * <p>Raising this lets more of a chord through, at the cost of muddiness and of leaning on the
     * gesture stroke limit. Bounded by {@link #MAX_CHORD_OPTIONS} and, at dispatch time, by
     * {@code GestureDescription.getMaxStrokeCount()}.
     */
    public static int getChordLimit(Context c) {
        SharedPreferences p = sp(c);
        if (!p.getBoolean(K_CHORD_RECOVERED, false)) {
            // Rebuilding the chord spinner after an instrument switch fired its own selection
            // callback and wrote option 0 (1 个键) over the saved value. Undo that once, then a
            // deliberate choice of 1 is respected from here on.
            SharedPreferences.Editor e = p.edit().putBoolean(K_CHORD_RECOVERED, true);
            if (p.getInt(K_CHORD, DEFAULT_CHORD) == 1) e.putInt(K_CHORD, DEFAULT_CHORD);
            e.apply();
        }
        return Math.min(p.getInt(K_CHORD, DEFAULT_CHORD), PadMapper.spec().maxChord);
    }

    /** Chord limits offered by the active instrument's rules. */
    public static int[] maxChordOptions() {
        int max = PadMapper.spec().maxChord;
        int[] fixed = {1, 2, 3, 4, 5, 6};
        if (max <= 6) {
            int[] out = new int[max];
            for (int i = 0; i < max; i++) out[i] = i + 1;
            return out;
        }
        int[] out = new int[fixed.length + 1];
        System.arraycopy(fixed, 0, out, 0, fixed.length);
        out[fixed.length] = max;
        return out;
    }

    public static void setChordLimit(Context c, int v) {
        sp(c).edit().putInt(K_CHORD, v).putBoolean(K_CHORD_RECOVERED, true).apply();
    }

    // ---------------------------------------------------------------- instrument

    /** Active instrument template; applying it also switches {@link PadMapper}. */
    public static int getInstrumentId(Context c) {
        return sp(c).getInt(K_INSTRUMENT, Instruments.HAND_PAN_9);
    }

    public static void setInstrumentId(Context c, int id) {
        sp(c).edit().putInt(K_INSTRUMENT, id).apply();
        PadMapper.setInstrument(id);
        migrateCalibration(c);
    }

    /** Restores the saved template into the pure mapper; call from Activity/Service entry points. */
    public static void restoreInstrument(Context c) {
        PadMapper.setInstrument(getInstrumentId(c));
        migrateCalibration(c);
    }

    // ---------------------------------------------------------------- accessibility persistence

    /**
     * Remembers that the user wants the accessibility service kept on.
     *
     * <p>ROMs kill accessibility services when a process is reclaimed. A sticky preference lets the
     * app notice a missing service instead of silently acting as though the feature was never set.
     */
    public static void setAccessibilityWanted(Context c, boolean wanted) {
        sp(c).edit().putBoolean(K_A11Y_PREF, wanted).apply();
    }

    public static boolean accessibilityWanted(Context c) {
        return sp(c).getBoolean(K_A11Y_PREF, false);
    }

    public static void markAccessibilitySeen(Context c) {
        sp(c).edit().putLong(K_A11Y_SEEN, System.currentTimeMillis()).apply();
    }

    public static long accessibilityLastSeen(Context c) {
        return sp(c).getLong(K_A11Y_SEEN, 0L);
    }
}
