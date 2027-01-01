package com.handpan.autoplay;

import java.util.List;

/**
 * The active instrument's pad layout, and the mapping from a parsed pitch onto a pad. 手碟 uses the
 * nine-pad layout below; 天钿变声器 is a fixed-pitch 3x5 board whose tuning lives in Instruments.
 *
 * <p>Layout confirmed against the in-game instrument:
 * <pre>
 *   top row    (3 pads) : 1 2 3   with a dot ABOVE  -> upper octave
 *   middle row (5 pads) : 3 4 5 6 7 with no dot     -> base octave
 *   bottom     (1 pad)  : 6 with a dot BELOW        -> lower octave
 * </pre>
 *
 * <p>The nine pads are <em>not</em> one ascending scale. Their real pitches are
 * A2 E3 F3 G3 A3 B3 C4 D4 E4, so with do on 高音1 = C4 the three high pads sit at octave 0, the five
 * middle pads an octave <em>below</em> that, and 低音6 two octaves below. Two consequences drive this
 * class:
 * <ul>
 *   <li>The octave where do lives has no degrees 1 or 2 except on the high pads, and no fa/sol/la/ti
 *       at all - those live an octave down. A one-octave do-to-ti tune therefore cannot avoid being
 *       folded, whatever transposition is chosen.</li>
 *   <li>Picking a pad needs the note's <em>octave</em>, not just its scale degree - a pitch-class-only
 *       mapping would put every "do" on the same pad and destroy the contour.</li>
 * </ul>
 */
public final class PadMapper {

    /** Default pad count; the active template can expose more pads. */
    public static final int SLOTS = 9;

    /** Template currently in use. Updated by {@link #setInstrument}; static because the mapper is pure Java. */
    private static int sInstrumentId = Instruments.HAND_PAN_9;

    /** The active instrument owns both the pad layout and the parsing rules. */
    private static Instruments.Spec SPEC = Instruments.forId(Instruments.HAND_PAN_9);
    private static int[] SCALE = SPEC.scale;
    private static int STEPS = SCALE.length;
    private static int sSubstitutionCost = SPEC.substitutionCost;
    private static boolean sDirectMode = !SPEC.degreeMode;
    private static int sTonicMin = SPEC.tonicMin();
    private static int sTonicMax = SPEC.tonicMax();

    /** Slot order follows the on-screen layout, top row first, so calibration reads naturally. */
    private static int[] DEGREE = Instruments.forId(Instruments.HAND_PAN_9).degree;

    /**
     * Octave offset per slot, measured from the pad that carries do (高音1).
     *
     * <p>An earlier version had this one octave out - 高音1 at +1 and the middle row at 0 - which is
     * the same nine pads shifted up an octave. That is not a harmless relabelling: the mapper picks a
     * pad by comparing this offset against the note's octave, so the whole arrangement came out an
     * octave above where the instrument actually plays, and the octave-folding that follows landed
     * almost every note on the three high pads.
     */
    private static int[] OCTAVE = Instruments.forId(Instruments.HAND_PAN_9).octave;

    /** Human readable name shown during calibration. */
    public static String[] LABEL = Instruments.forId(Instruments.HAND_PAN_9).label;

    /**
     * Compact display form, used in previews and the practice note list.
     *
     * <p>Circled digits mark the pads that sit outside the middle octave (high 1/2/3 and the low 6);
     * the middle octave stays plain. That matches how the game labels them - a dot above or below
     * the numeral - while staying readable in one character.
     */
    public static String[] SHORT = Instruments.forId(Instruments.HAND_PAN_9).shortLabel;

    /**
     * Scale steps searched above and below the tonic when snapping a pitch.
     *
     * <p>Wide on purpose: the placement search below deliberately puts the tonic far from some notes,
     * and a narrow window would then snap a note to the wrong degree instead of folding it.
     */
    private static final int MIN_STEP = -84;
    private static final int MAX_STEP = 84;

    /**
     * Semitone distance of each pad from the reference do. In degree mode it is derived from
     * degree/octave; in fixed-pitch mode it is the measured absolute tuning (relative to C4 = 60),
     * so a key or register choice can never transpose the instrument.
     */
    private static int[] OFFSET = new int[SLOTS];

    /**
     * What playing the wrong scale degree costs, in semitones of pitch error.
     *
     * <p>Nine - a major sixth - is where the published notation for a real score puts the line. It
     * writes a low A# as 低音6 (G#, two semitones away) instead of its own degree 中音7 (A#4, twelve
     * away), yet keeps a low B on 高音1 (twelve away) instead of 低音6 three semitones away. Those two
     * decisions differ by exactly one semitone of advantage, so the threshold sits between them.
     */
    private static final int SUBSTITUTION_COST = 9; // 手碟's value; see sSubstitutionCost

    static {
        setInstrumentId(Instruments.HAND_PAN_9);
    }

    /** Switches the active mapping template and rebuilds its derived offsets. */
    public static void setInstrument(int id) {
        setInstrumentId(id);
    }

    private static void setInstrumentId(int id) {
        Instruments.Spec spec = Instruments.forId(id);
        sInstrumentId = spec.id;
        SPEC = spec;
        DEGREE = spec.degree;
        OCTAVE = spec.octave;
        LABEL = spec.label;
        SHORT = spec.shortLabel;
        SCALE = spec.scale;
        STEPS = SCALE.length;
        sSubstitutionCost = spec.substitutionCost;
        sDirectMode = !spec.degreeMode;
        sTonicMin = spec.tonicMin();
        sTonicMax = spec.tonicMax();
        OFFSET = new int[spec.slots];
        for (int slot = 0; slot < spec.slots; slot++) {
            OFFSET[slot] = spec.degreeMode
                    ? scaleMidi(0, (DEGREE[slot] - 1) + STEPS * OCTAVE[slot])
                    : spec.semitone[slot];
        }
    }

    /** Active instrument's layout and parsing rules. */
    public static Instruments.Spec spec() {
        return SPEC;
    }

    public static int instrumentId() {
        return sInstrumentId;
    }

    public static int slotCount() {
        return DEGREE.length;
    }

    private PadMapper() {}

    public static String labelOf(int slot) {
        return slot >= 0 && slot < LABEL.length ? LABEL[slot] : "?";
    }

    public static String shortOf(int slot) {
        return slot >= 0 && slot < SHORT.length ? SHORT[slot] : "?";
    }

    /** Pitch of diatonic step {@code n}: 0 is the tonic, 7 the tonic an octave up, -1 the leading tone below. */
    private static int scaleMidi(int tonicMidi, int n) {
        int octave = Math.floorDiv(n, STEPS);
        int index = n - octave * STEPS;
        return tonicMidi + 12 * octave + SCALE[index];
    }

    /** The diatonic step nearest a pitch; ties go to the lower step, as before. */
    static int nearestStep(int midi, int tonicMidi) {
        // A major scale repeats every 12 semitones / 7 steps, so the nearest step is within one
        // octave of the step sitting in the note's own octave. Fifteen candidates is then exact.
        int rough = Math.floorDiv(midi - tonicMidi, 12) * STEPS;
        int bestStep = rough;
        int bestDist = Integer.MAX_VALUE;
        for (int n = rough - STEPS; n <= rough + STEPS; n++) {
            int dist = Math.abs(scaleMidi(tonicMidi, n) - midi);
            if (dist < bestDist) {
                bestDist = dist;
                bestStep = n;
            }
        }
        return bestStep;
    }

    /** Brute-force search over the full window, used by tests to check {@link #nearestStep}. */
    static int nearestStepByScan(int midi, int tonicMidi) {
        int bestStep = 0;
        int bestDist = Integer.MAX_VALUE;
        for (int n = MIN_STEP; n <= MAX_STEP; n++) {
            int dist = Math.abs(scaleMidi(tonicMidi, n) - midi);
            if (dist < bestDist) {
                bestDist = dist;
                bestStep = n;
            }
        }
        return bestStep;
    }

    /** The pad that carries one degree at one octave, or -1 when no pad does. */
    private static int slotForDegree(int degree, int octave) {
        int bestSlot = -1;
        int bestCost = Integer.MAX_VALUE;
        for (int slot = 0; slot < slotCount(); slot++) {
            if (DEGREE[slot] != degree) continue;
            int cost = Math.abs(OCTAVE[slot] - octave);
            if (cost < bestCost) {
                bestCost = cost;
                bestSlot = slot;
            }
        }
        return bestSlot;
    }

    /** The scale degree a pitch belongs to, snapped to the nearest degree of the key. */
    private static int degreeAt(int midi, int tonicMidi) {
        int step = nearestStep(midi, tonicMidi);
        return step - Math.floorDiv(step, STEPS) * STEPS + 1;
    }

    /** The pad the note's <em>own</em> degree would use, ignoring any substitution. */
    private static int degreeSlot(int midi, int tonicMidi) {
        if (sDirectMode) return directSlot(midi, tonicMidi);
        int step = nearestStep(midi, tonicMidi);
        int octave = Math.floorDiv(step, STEPS);
        return slotForDegree(step - octave * STEPS + 1, octave);
    }

    /**
     * Fixed-pitch rule: a note goes to the key whose absolute pitch is nearest. The tonic argument
     * is deliberately ignored - 天钿变声器 has one fixed tuning, so transposing the song's key
     * must not move its pads.
     */
    private static int directSlot(int midi, int ignoredTonic) {
        int tonicMidi = SPEC.tabTonicMidi;
        int bestSlot = -1;
        int bestDist = Integer.MAX_VALUE;
        for (int slot = 0; slot < slotCount(); slot++) {
            int dist = Math.abs(tonicMidi + OFFSET[slot] - midi);
            if (dist < bestDist) {
                bestDist = dist;
                bestSlot = slot;
            }
        }
        return bestSlot;
    }

    /**
     * Picks the pad that will sound closest to a pitch, allowing the degree to change.
     *
     * <p>Preserving the degree is the right instinct - it keeps the tune's intervals - but the
     * instrument cannot play every degree in every octave. It has one do, on 高音1; a melody that
     * dips below it, or that was written for piano across three octaves, soon runs out of pads of
     * its own degree and gets dragged a whole octave to a note it is not. Every handpan arrangement
     * substitutes in that situation, and the published notation for a real score does exactly that.
     *
     * <p>Both options are costed in the same unit - semitones of pitch error - with a wrong degree
     * charged {@link #SUBSTITUTION_COST}. Equal costs keep the note's own degree. A note the
     * instrument plays exactly always wins at cost zero, so nothing already right is disturbed.
     *
     * <p>Measured on a real score, first 16 bars, against its published notation:
     * <pre>
     *   own degree only   低音6 x4    average 2.63 semitones off
     *   with substitution 低音6 x14   average 1.49 semitones off
     * </pre>
     */
    private static int chooseSlot(int midi, int tonicMidi) {
        if (sDirectMode) return directSlot(midi, tonicMidi);
        int ownDegree = degreeAt(midi, tonicMidi);
        int bestSlot = -1;
        int bestCost = Integer.MAX_VALUE;
        for (int slot = 0; slot < slotCount(); slot++) {
            int cost = Math.abs(tonicMidi + OFFSET[slot] - midi)
                    + (DEGREE[slot] == ownDegree ? 0 : sSubstitutionCost);
            // Strictly better wins; a tie keeps whichever candidate came first, and the loop runs in
            // slot order, so an equal-cost substitute must be rejected explicitly to protect the
            // note's own degree.
            if (cost < bestCost
                    || (cost == bestCost && bestSlot >= 0 && DEGREE[slot] == ownDegree
                    && DEGREE[bestSlot] != ownDegree)) {
                bestCost = cost;
                bestSlot = slot;
            }
        }
        return bestSlot;
    }

    /**
     * Reference tonic used to break ties: the degree-1 pitch at or immediately below the melody's
     * lowest note.
     *
     * <p>On its own this is a poor placement for anything wider than an octave - see
     * {@link #tonicFor(List, int)} - but it is the placement a plain one-octave tune has always used,
     * so it stays as the tie-break that keeps those tunes unchanged.
     */
    public static int anchorTonicFor(int lowestMidi, int rootPc) {
        int above = ((lowestMidi - rootPc) % 12 + 12) % 12;
        return lowestMidi - above;
    }

    /**
     * Chooses the octave the instrument plays a melody in, by moving as few notes as possible.
     *
     * <p>Anchoring do at the melody's lowest note seems natural and is wrong for real material. The
     * instrument covers about an octave and a half; a MIDI written for piano commonly spans three, so
     * under that anchor nearly the whole tune sits above the instrument and gets folded back down -
     * and because the folding is uniform, it collapses onto the three high pads.
     *
     * <p>Measured on a real three-octave handpan score (715 notes, B major, C3-B5):
     * <pre>
     *   anchor on lowest note   average 21.45 semitones off   8.5% of notes at pitch   低音6 0%
     *   best octave             average  3.30 semitones off  73.4% of notes at pitch   低音6 1%
     * </pre>
     * The second row places do on B4, where the nine pads spell the tune's own scale exactly
     * (G#3 D#4 E4 F#4 G#4 A#4 B4 C#5 D#5) instead of an arbitrary octave of it.
     *
     * <p>Ties keep {@link #anchorTonicFor}, so tunes narrow enough not to care are placed where they
     * have always been.
     *
     * @param melody the notes defining the register - the melody line, not the whole arrangement
     */
    public static int tonicFor(List<RawNote> melody, int rootPc) {
        if (sDirectMode) return SPEC.tabTonicMidi;
        if (melody == null || melody.isEmpty()) return 60;

        int lowest = 127;
        for (int i = 0; i < melody.size(); i++) lowest = Math.min(lowest, melody.get(i).midi);
        int anchor = anchorTonicFor(lowest, rootPc);

        int best = anchor;
        long bestCost = Long.MAX_VALUE;
        for (int tonic = sTonicMin; tonic <= sTonicMax; tonic++) {
            if (((tonic - rootPc) % 12 + 12) % 12 != 0) continue;
            long cost = displacement(melody, tonic);
            if (cost < bestCost
                    || (cost == bestCost && Math.abs(tonic - anchor) < Math.abs(best - anchor))) {
                bestCost = cost;
                best = tonic;
            }
        }
        return best;
    }

    /**
     * Total distance, in semitones, between the melody's pitches and the pitches the pads of the
     * note's <em>own</em> degree would sound. Lower is better; zero means every note is playable at
     * its written pitch.
     *
     * <p>Deliberately measures the no-substitution mapping even though {@link #slotFor} substitutes.
     * Register and degree are separate decisions and mixing them is what makes a placement search go
     * wrong: once substitution is allowed, an octave where the melody is far from its own degrees
     * starts to score well, because every note can be answered by some nearby pad of some other
     * degree. On a C major scale that search happily picks the octave whose answer to do is 低音6 -
     * pitching the whole tune wrong. So the register is chosen with degrees held, and substitution
     * happens afterwards, per note, inside that register.
     */
    static long displacement(List<RawNote> notes, int tonicMidi) {
        long total = 0;
        for (int i = 0; i < notes.size(); i++) {
            int midi = notes.get(i).midi;
            if (midi < 0 || midi > 127) continue;
            int slot = sDirectMode ? directSlot(midi, tonicMidi) : degreeSlot(midi, tonicMidi);
            if (slot >= 0) total += Math.abs(tonicMidi + OFFSET[slot] - midi);
        }
        return total;
    }

    /**
     * The pitch a pad stands for, in the octave layout relative to {@code tonicMidi}.
     *
     * <p>Inverse of {@link #slotFor}: used when a performance recorded on the pad board has to be
     * stored as an ordinary note list, so playback, saving and the song library all keep working
     * without a second code path.
     */
    public static int midiForSlot(int slot, int rootPc, int tonicMidi) {
        if (slot < 0 || slot >= DEGREE.length) return -1;
        if (sDirectMode) return SPEC.tabTonicMidi + OFFSET[slot];
        return scaleMidi(tonicMidi, (DEGREE[slot] - 1) + STEPS * OCTAVE[slot]);
    }

    /**
     * Key and do of the reference tuning: the instrument as the game ships it, and the tuning score
     * sites write their handpan tablature in.
     */
    public static final int TAB_ROOT_PC = 0;
    public static final int TAB_TONIC_MIDI = 60;

    /**
     * True when a song is already written <em>for this instrument</em>, one note per pad.
     *
     * <p>Score sites publish handpan arrangements as ordinary MIDI whose pitches happen to be the
     * nine pad pitches - A2 E3 F3 G3 A3 B3 C4 D4 E4 - and display them as a numeric tab where a
     * stacked column means several pads struck together. Importing one through key detection is a
     * gamble: it happens to land on C and C4, and then every note maps to the pad it was written for,
     * but nothing guarantees that, and a wrong guess transposes the whole arrangement.
     *
     * <p>When every pitch is a pad pitch there is nothing to detect - the tab is the source. Requiring
     * <em>all</em> of them keeps the rule from firing on ordinary music that merely stays in C major:
     * an ordinary melody also uses F4, G4 and A4, none of which are pads.
     */
    public static boolean looksLikeTablature(List<RawNote> notes) {
        if (!SPEC.detectTablature) return false;
        if (notes == null || notes.isEmpty()) return false;
        for (int i = 0; i < notes.size(); i++) {
            if (!isPadPitch(notes.get(i).midi)) return false;
        }
        return true;
    }

    /** True when a pitch is one of the nine pads in the reference tuning. */
    public static boolean isPadPitch(int midi) {
        for (int slot = 0; slot < slotCount(); slot++) {
            if (midiForSlot(slot, SPEC.tabRootPc, SPEC.tabTonicMidi) == midi) return true;
        }
        return false;
    }

    /**
     * Chooses a pad for one pitch.
     *
     * @param octaveAware true to let the degree change when that clearly plays closer to the written
     *                    pitch (see {@link #chooseSlot}); false to keep every note on its own degree
     *                    and only choose which octave of it to use.
     * @return pad slot 0..{@code slotCount()}-1, or -1 when the pitch cannot be placed.
     */
    public static int slotFor(int midi, int rootPc, int tonicMidi, boolean octaveAware) {
        if (midi < 0 || midi > 127) return -1;
        if (sDirectMode) return directSlot(midi, tonicMidi);
        if (octaveAware) return chooseSlot(midi, tonicMidi);
        return degreeSlot(midi, tonicMidi);
    }
}
