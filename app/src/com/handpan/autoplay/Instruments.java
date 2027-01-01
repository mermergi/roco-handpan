package com.handpan.autoplay;

/**
 * Instrument templates: each one owns its own pad layout AND its own parsing rules.
 *
 * <p>The two instruments are not the same mapping with a different pad count. 手碟 is a diatonic
 * instrument whose tab is written in scale degrees: a song is parsed into a key and a register, and
 * notes are snapped onto degrees with an explicit substitution policy. 天钿变声器 is a fixed-pitch
 * 15-key instrument: a note is matched directly against the absolute pitch of a key, no key
 * detection, no degree substitution, and octave marks in numbered notation matter.
 *
 * <p>Everything that differs lives in this one table, so supplying the exact 15-key tuning and its
 * notation rules is a data change, not another rewrite of the mapper.
 */
public final class Instruments {

    /** Template ids persisted in {@link AppPrefs}; never renumber. */
    public static final int HAND_PAN_9 = 0;
    public static final int HAND_PAN_15 = 1;

    /** Semitone offsets of a major scale, the scale 手碟 is tuned to. */
    private static final int[] MAJOR = {0, 2, 4, 5, 7, 9, 11};

    /** One instrument: pad layout, pitch table and parsing policy. */
    public static final class Spec {
        public final int id;
        public final String name;
        public final int slots;
        /** Scale degree of each pad, 1..scale.length. Layout rule, also used by the degree-mode mapper. */
        public final int[] degree;
        /** Octave offset of each pad from the pad that carries do. Layout rule. */
        public final int[] octave;
        /** Absolute pitch offset of each pad from the reference tonic. Derived from degree/octave in degree mode. */
        public final int[] semitone;
        public final String[] label;
        public final String[] shortLabel;

        /** True = degree/key parsing (手碟); false = direct fixed-pitch parsing (天钿变声器). */
        public final boolean degreeMode;
        /** Semitone offsets of the scale's degrees, used only in degree mode. */
        public final int[] scale;
        /** Semitone charge for using a pad of the wrong degree; degree mode only. */
        public final int substitutionCost;
        /** Whether import detects a key. A fixed-pitch instrument has nothing to detect. */
        public final boolean detectKey;
        /** Key written into settings for a fixed-pitch instrument, as a pitch class. */
        public final int fixedRootPc;
        /** Whether the "every pitch is a pad pitch" tablature shortcut applies. */
        public final boolean detectTablature;
        public final int tabRootPc;
        public final int tabTonicMidi;
        /** Whether octave marks in 简谱 text change the pitch. Degree mode folds octaves away. */
        public final boolean jianpuOctaveMarks;
        /** MIDI pitch of degree 1 in 简谱 text, before octave marks. */
        public final int jianpuBaseMidi;
        /** Maximum keys struck at once for this instrument. */
        public final int maxChord;

        Spec(int id, String name, boolean degreeMode, int[] scale, int substitutionCost,
             boolean detectKey, int fixedRootPc, boolean detectTablature,
             int tabRootPc, int tabTonicMidi, boolean jianpuOctaveMarks, int jianpuBaseMidi,
             int maxChord, int[] degree, int[] octave, int[] semitone,
             String[] label, String[] shortLabel) {
            this.id = id;
            this.name = name;
            this.degreeMode = degreeMode;
            this.scale = scale;
            this.substitutionCost = substitutionCost;
            this.detectKey = detectKey;
            this.fixedRootPc = fixedRootPc;
            this.detectTablature = detectTablature;
            this.tabRootPc = tabRootPc;
            this.tabTonicMidi = tabTonicMidi;
            this.jianpuOctaveMarks = jianpuOctaveMarks;
            this.jianpuBaseMidi = jianpuBaseMidi;
            this.maxChord = maxChord;
            this.degree = degree;
            this.octave = octave;
            this.semitone = semitone;
            this.slots = semitone.length;
            this.label = label;
            this.shortLabel = shortLabel;
        }

        /** Pitch of a pad given a tonic, shared by both parsing modes. */
        public int padMidi(int slot, int tonicMidi) {
            return tonicMidi + semitone[slot];
        }

        /** Tonic values that keep every pad inside MIDI 0..127. */
        public int tonicMin() {
            int min = Integer.MAX_VALUE;
            for (int i = 0; i < semitone.length; i++) min = Math.min(min, semitone[i]);
            return -min;
        }

        public int tonicMax() {
            int max = Integer.MIN_VALUE;
            for (int i = 0; i < semitone.length; i++) max = Math.max(max, semitone[i]);
            return 127 - max;
        }
    }

    // ------------------------------------------------------------------ 手碟, 9 keys

    private static final int[] DEGREE_9 = {1, 2, 3, 3, 4, 5, 6, 7, 6};
    private static final int[] OCTAVE_9 = {0, 0, 0, -1, -1, -1, -1, -1, -2};
    /** C4 D4 E4 / E3 F3 G3 A3 B3 / A2, relative to C4 = the game's shipped tuning. */
    private static final int[] PITCH_9 = {0, 2, 4, -8, -7, -5, -3, -1, -15};
    private static final String[] LABEL_9 = {
            "高音 1", "高音 2", "高音 3",
            "中音 3", "中音 4", "中音 5", "中音 6", "中音 7",
            "低音 6",
    };
    private static final String[] SHORT_9 = {"①", "②", "③", "3", "4", "5", "6", "7", "⑥"};

    // ------------------------------------------------------------------ 天钿变声器, 15 keys

    /**
     * Real tuning, measured from the game's 15-key sound video: the keys sound in on-screen order,
     * left to right and top to bottom (3 rows x 5 columns). Absolute semitone offsets from the
     * reference tonic C4 = 中音 1 = MIDI 60, NOT scale degrees - that is the difference between
     * the two parsing rules.
     *
     * <pre>
     *   高音 1  2  3  4  5      C5 D5 E5 F5 G5   = 72 74 76 77 79
     *   中音 1  2  3  4  5      C4 D4 E4 F4 G4   = 60 62 64 65 67
     *   中音 6  7 / 低音 5 6 7  A4 B4 G3 A3 B3   = 69 71 55 57 59
     * </pre>
     *
     * Slot order is the on-screen order, so calibration prompts and playback taps agree with the
     * game's own note labels. Each pitch was read from the fundamental plus its harmonic series
     * (e.g. 523.9 / 1051.4 / 1570.2 Hz = C5), cross-checked against the digits and octave dots
     * printed on the keys.
     */
    private static final int[] PITCH_15 = {
            12, 14, 16, 17, 19,          // 高音 1 2 3 4 5
            0, 2, 4, 5, 7,              // 中音 1 2 3 4 5
            9, 11, -5, -3, -1,          // 中音 6 7, 低音 5 6 7
    };
    private static final int[] DEGREE_15 = {1, 2, 3, 4, 5, 1, 2, 3, 4, 5, 6, 7, 5, 6, 7};
    private static final int[] OCTAVE_15 = {1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, -1, -1, -1};
    private static final String[] LABEL_15 = {
            "高音 1", "高音 2", "高音 3", "高音 4", "高音 5",
            "中音 1", "中音 2", "中音 3", "中音 4", "中音 5",
            "中音 6", "中音 7", "低音 5", "低音 6", "低音 7",
    };
    private static final String[] SHORT_15 = {
            "①", "②", "③", "④", "⑤",
            "1", "2", "3", "4", "5", "6", "7",
            "⑤", "⑥", "⑦",
    };

    public static final Spec[] ALL = {
            new Spec(HAND_PAN_9, "手碟", true, MAJOR, 9,
                    true, 0, true, 0, 60, false, 60, 9,
                    DEGREE_9, OCTAVE_9, PITCH_9, LABEL_9, SHORT_9),
            new Spec(HAND_PAN_15, "天钿变声器", false, MAJOR, -1,
                    false, 0, false, 0, 60, true, 60, 5,
                    DEGREE_15, OCTAVE_15, PITCH_15, LABEL_15, SHORT_15),
    };

    private Instruments() {}

    public static Spec forId(int id) {
        for (int i = 0; i < ALL.length; i++) {
            if (ALL[i].id == id) return ALL[i];
        }
        return ALL[0];
    }

    public static String[] names() {
        String[] out = new String[ALL.length];
        for (int i = 0; i < ALL.length; i++) out[i] = ALL[i].name;
        return out;
    }

    /** Semitone offset of a diatonic step, for deriving degree-mode pitch tables. */
    static int scaleMidi(int tonicMidi, int n) {
        int octave = Math.floorDiv(n, 7);
        int index = n - octave * 7;
        return tonicMidi + 12 * octave + MAJOR[index];
    }
}
