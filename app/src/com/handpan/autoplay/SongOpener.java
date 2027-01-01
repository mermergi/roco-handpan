package com.handpan.autoplay;

import android.content.Context;
import android.net.Uri;

import java.util.ArrayList;
import java.util.List;

/**
 * Loads one library entry into {@link Session}: recording, then snapshot, then a fresh parse.
 *
 * <p>One place decides what "selecting a song" means. The library screen, chained playback and
 * switching a group all need the same order of preference and the same snapshot-side settings
 * restore; duplicating that chain is how a group switch used to leave the play screen with no song.
 */
public final class SongOpener {

    public interface Callback {
        /** Optional progress text; the caller may show it or ignore it. */
        void onStatus(String message);

        /** {@link Session} already holds the song when this runs. */
        void onOpened(SongLibrary.Entry entry);

        void onError(String message);
    }

    private SongOpener() {}

    public static void open(final Context c, final SongLibrary.Entry entry, final Callback cb) {
        if (entry == null || cb == null) return;

        if (RecordingStore.isRecording(entry.uri)) {
            RecordingCodec.Data data = RecordingStore.load(c, RecordingStore.idOf(entry.uri));
            if (data == null) {
                cb.onError("这条录音读不出来了。");
                return;
            }
            Session.set(entry.uri, displaySong(c, data));
            cb.onOpened(entry);
            return;
        }

        SongCache.Snapshot snapshot = SongCache.load(c, entry.uri);
        if (snapshot != null) {
            Session.set(entry.uri, snapshot.song);
            AppPrefs.setKey(c, snapshot.key);
            if (snapshot.bpm > 0) AppPrefs.setBpm(c, snapshot.bpm);
            AppPrefs.setUseZeroPad(c, snapshot.octaveAware);
            AppPrefs.setChordLimit(c, snapshot.maxChord);
            cb.onStatus("已从存档载入 " + snapshot.song.name);
            cb.onOpened(entry);
            return;
        }

        cb.onStatus("正在解析 " + entry.name + " …（这首还没存档）");
        Loader.load(c, Uri.parse(entry.uri), new Loader.Callback() {
            @Override
            public void onLoaded(Uri loaded, SongLoader.Song song) {
                Session.set(loaded.toString(), song);
                cb.onOpened(entry);
            }

            @Override
            public void onError(Uri failed, Throwable error) {
                cb.onError("载入失败：" + entry.name + " —— " + Loader.describe(error)
                        + "\n（文件可能已被移动或删除；已存档的曲目不依赖原文件。）");
            }
        });
    }

    /**
     * A recording has no notes of its own, but the play screen wants a Song for its title and
     * counters. This builds one purely for display; playback reads the stored presses directly.
     */
    private static SongLoader.Song displaySong(Context c, RecordingCodec.Data data) {
        int root = AppPrefs.getRootPitchClass(c);
        List<RawNote> notes = new ArrayList<RawNote>();
        for (int i = 0; i < data.hits.size(); i++) {
            RecordingCodec.Hit hit = data.hits.get(i);
            notes.add(new RawNote(PadMapper.midiForSlot(hit.slot, root, 60), hit.atMs, 200));
        }
        return new SongLoader.Song("录音", data.name, notes, data.lengthMs(), "录音回放（不经过解析）");
    }
}
