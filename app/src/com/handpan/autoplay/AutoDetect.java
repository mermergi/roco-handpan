package com.handpan.autoplay;

import android.content.Context;

import java.util.List;

/**
 * The "auto mode" half of parsing: detect the key and tempo and write them into the settings.
 *
 * <p>Used by both automatic entry points - importing a file, and the 自动解析 button - so the two can
 * never drift apart. 手动解析 deliberately does <em>not</em> call this: its whole point is to keep the
 * parameters the user set instead of overwriting them with detection results.
 */
public final class AutoDetect {

    private AutoDetect() {}

    /** @return true when detection produced something and the settings were updated. */
    public static boolean apply(Context c, List<RawNote> notes) {
        if (notes == null || notes.isEmpty()) return false;
        Instruments.Spec spec = PadMapper.spec();

        // A handpan tab is not something to guess a key for: every note already names a pad, and the
        // reference tuning is what makes that reading exact. See PadMapper.looksLikeTablature.
        if (spec.detectTablature && PadMapper.looksLikeTablature(notes)) {
            AppPrefs.setKey(c, KeyDetector.KEYS[spec.tabRootPc]);
            int tabBpm = TempoEstimator.estimate(SongLoader.monophonic(notes));
            if (tabBpm > 0) AppPrefs.setBpm(c, tabBpm);
            return true;
        }

        // Key comes from every note: the accompaniment carries the harmony that disambiguates the
        // key, and a melody-only list often fits two major keys at once (see
        // KeyDetector.bestKeyIndexForSong). Tempo stays on the melody line, where the note onsets
        // are the tune's rhythm rather than the accompaniment's.
        // A fixed-pitch instrument has no key to detect; its rule table supplies the key instead.
        AppPrefs.setKey(c, spec.detectKey
                ? KeyDetector.bestKeyNameForSong(notes)
                : KeyDetector.KEYS[spec.fixedRootPc]);
        int bpm = TempoEstimator.estimate(SongLoader.monophonic(notes));
        if (bpm > 0) AppPrefs.setBpm(c, bpm);
        return true;
    }
}
