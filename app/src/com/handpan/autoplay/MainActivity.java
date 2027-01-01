package com.handpan.autoplay;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Play screen: what will be played, how, and the start/stop controls.
 *
 * <p>Deliberately small. Importing, saving and the song list live in {@link SongsActivity};
 * permissions, calibration and playback parameters live in {@link SettingsActivity}. This screen
 * reads {@link Session} for the loaded song and {@link AppPrefs} for the parameters, so the three
 * screens share state without holding references to each other.
 */
public class MainActivity extends Activity {

    /** Countdown before the first tap, giving the user time to switch into the game. */
    private static final int COUNTDOWN_SEC = 5;

    private TextView tvSong;
    private TextView tvStatus;
    private TextView tvPreview;
    private Spinner spMode;
    private TextView tvInstrument;
    private Spinner spKey;
    private Spinner spChord;
    private EditText etBpm;
    private EditText etSpeed;
    private CheckBox cbZero;
    private Button btnPlay;
    private Button btnGroup;
    /** Guards the chord spinner while it is rebuilt, so its own callback cannot overwrite the value. */
    private boolean chordSyncing;
    /** URI of the first-song load in flight, plus a generation so a stale load cannot clobber UI. */
    private String openingFirstUri;
    private int firstSongGeneration;

    private final AdapterView.OnItemSelectedListener chordListener =
            new AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                    if (chordSyncing) return;
                    int[] options = AppPrefs.maxChordOptions();
                    if (position < options.length) {
                        AppPrefs.setChordLimit(MainActivity.this, options[position]);
                    }
                    onParamsChanged();
                }

                @Override
                public void onNothingSelected(AdapterView<?> parent) {
                }
            };

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Random random = new Random();

    /** Session version this screen is showing, so onResume can notice changes made elsewhere. */
    private long shownVersion = -1;
    private int countdownLeft;

    /**
     * True while switching songs from the floating bar.
     *
     * <p>{@code Playback.stop()} reports a non-completed finish, and the listener's normal reaction to
     * that is to tear the bar down and write "已停止。". During a switch that is wrong on both counts,
     * so the callback is suppressed and the switch path owns the UI state.
     */
    private boolean switching;

    /**
     * True only while the user's own 停止 is tearing playback down.
     *
     * <p>A finished-but-not-completed run reaches the listener from every {@code Playback.stop()},
     * including the internal one inside {@code Playback.start()}. Without this flag there is no way
     * to tell "the user asked to stop" from "the run was interrupted", and treating both the same is
     * what made the floating bar disappear on its own.
     */
    private boolean userStopped;

    /** Progress of the wait for the accessibility service to bind, in {@link #SERVICE_WAIT_MS} steps. */
    private int serviceWait;

    /** 200 ms for up to 3 s: long enough for a slow ROM to finish binding the service. */
    private static final long SERVICE_WAIT_MS = 200L;
    private static final int SERVICE_WAIT_TRIES = 15;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        setTitle("洛克乐器大师");
        AppPrefs.restoreInstrument(this);

        tvSong = (TextView) findViewById(R.id.tv_song);
        tvStatus = (TextView) findViewById(R.id.tv_status);
        tvPreview = (TextView) findViewById(R.id.tv_preview);
        spMode = (Spinner) findViewById(R.id.sp_mode);
        btnPlay = (Button) findViewById(R.id.btn_play);
        tvInstrument = (TextView) findViewById(R.id.tv_instrument);

        ArrayAdapter<String> modes = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, AppPrefs.MODE_LABELS);
        modes.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spMode.setAdapter(modes);
        spMode.setSelection(AppPrefs.getPlayMode(this));
        spMode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                AppPrefs.setPlayMode(MainActivity.this, position);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        refreshInstrumentLabel();
        setupParams();
        setupGroupButton();

        findViewById(R.id.btn_auto_parse).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                autoParse();
            }
        });
        findViewById(R.id.btn_reparse).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                manualParse();
            }
        });
        findViewById(R.id.btn_save).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                manualSave();
            }
        });

        findViewById(R.id.btn_songs).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SongsActivity.class));
            }
        });
        findViewById(R.id.btn_settings).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        });
        findViewById(R.id.btn_practice).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, PracticeActivity.class));
            }
        });
        btnPlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                play();
            }
        });
        findViewById(R.id.btn_stop).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stop();
            }
        });

        if (AppPrefs.discardStaleCalibration(this)) {
            setStatus("琴键布局已更新，旧校准已作废，请到【设置】重新校准。");
        } else {
            setStatus("到【曲目库】选一首曲子，在【设置】里完成权限和校准，然后回这里开始演奏。");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        syncGroupFromPrefs();
        if (Session.version() != shownVersion) {
            shownVersion = Session.version();
            syncParamsFromPrefs();
            refreshSong();
        }
        // A killed/restarted process has an empty Session even though a group with songs is active.
        // Keep the same promise as a group switch: never show "还没有选择曲目" with a usable group.
        if (Session.uri() == null) autoSelectFirstInGroup(AppPrefs.getActiveGroup(this), false);
    }

    // ---------------------------------------------------------------- active group

    /** Group picker on the play screen: no need to open the song library just to switch groups. */
    private void setupGroupButton() {
        btnGroup = (Button) findViewById(R.id.btn_group);
        btnGroup.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showGroupPicker();
            }
        });
        refreshGroupButton();
    }

    /** Re-syncs the group control and instrument selector after another screen changed them. */
    private void syncGroupFromPrefs() {
        refreshGroupButton();
        refreshInstrumentLabel();
    }

    /** The instrument on the play screen is read-only: it follows the group's anchor. */
    private void refreshInstrumentLabel() {
        if (tvInstrument != null) tvInstrument.setText(AppPrefs.instrumentName(this));
        refreshKeyControl();
    }

    /** A fixed-pitch instrument has no key to choose: show its fixed root and keep it read-only. */
    private void refreshKeyControl() {
        if (spKey == null) return;
        Instruments.Spec spec = PadMapper.spec();
        boolean fixed = !spec.detectKey;
        spKey.setEnabled(!fixed);
        if (fixed) {
            AppPrefs.setKey(this, KeyDetector.KEYS[spec.fixedRootPc]);
            spKey.setSelection(spec.fixedRootPc);
        }
    }

    private void showGroupPicker() {
        final List<String> values = new ArrayList<String>();
        final List<String> labels = new ArrayList<String>();
        List<String> groups = SongLibrary.groups(this);
        for (int i = 0; i < groups.size(); i++) {
            values.add(groups.get(i));
            labels.add(groups.get(i) + "（" + SongLibrary.groupInstrumentName(this, groups.get(i))
                    + " · " + SongLibrary.listInGroup(this, groups.get(i)).size() + " 首）");
        }
        String[] items = labels.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle("选择演奏分组")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        applyGroup(values.get(which));
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** One action switches the group, its instrument and everything derived from that instrument. */
    private void applyGroup(String group) {
        AppPrefs.setActiveGroup(this, group);
        int instrument = SongLibrary.groupInstrument(this, group);
        if (instrument != AppPrefs.getInstrumentId(this)) {
            AppPrefs.setInstrumentId(this, instrument);
            refreshChordOptions();
            syncParamsFromPrefs();
        }
        refreshGroupButton();
        refreshInstrumentLabel();
        setStatus("已选「" + SongLibrary.groupLabel(group) + "」，乐器自动切到「"
                + SongLibrary.groupInstrumentName(this, group) + "」，组内 " + playlist().size()
                + " 首；解析、键位、预览、组内循环与悬浮条换歌都按这套规则走。");
        autoSelectFirstInGroup(group, true);
    }

    /**
     * A group switch is a song switch too: load the first entry of the group's play order, so the
     * play screen never sits there with "还没有选择曲目" while a group full of songs is selected.
     * Also used on a fresh process: same rule, no "已切到" wording.
     */
    private void autoSelectFirstInGroup(final String group, final boolean groupSwitch) {
        List<SongLibrary.Entry> ordered = SongLibrary.listInGroup(this, group);
        if (ordered.isEmpty()) {
            if (groupSwitch) setStatus("分组「" + group + "」还没有曲目，先到【曲目库】导入一首。");
            return;
        }
        final SongLibrary.Entry first = ordered.get(0);
        if (first.uri.equals(Session.uri())) return; // already the current song
        if (first.uri.equals(openingFirstUri)) return; // same async load is already running
        openingFirstUri = first.uri;
        final int generation = ++firstSongGeneration;
        SongOpener.open(this, first, new SongOpener.Callback() {
            @Override
            public void onStatus(String message) {
                if (generation != firstSongGeneration) return;
                setStatus(message);
            }

            @Override
            public void onOpened(SongLibrary.Entry entry) {
                if (generation != firstSongGeneration) return;
                openingFirstUri = null;
                shownVersion = Session.version();
                syncParamsFromPrefs();
                refreshSong();
                setStatus((groupSwitch ? "已切到「" + group + "」，" : "")
                        + "自动选中组内第一首「" + entry.name + "」。");
            }

            @Override
            public void onError(String message) {
                if (generation != firstSongGeneration) return;
                openingFirstUri = null;
                setStatus(message);
            }
        });
    }

    private void refreshGroupButton() {
        if (btnGroup == null) return;
        String active = AppPrefs.getActiveGroup(this);
        btnGroup.setText(SongLibrary.groupLabel(active) + " · "
                + SongLibrary.groupInstrumentName(this, active) + " · "
                + playlist().size() + " 首");
    }

    /** The playlist every chained-playback path uses: only the active group's songs. */
    private List<SongLibrary.Entry> playlist() {
        return SongLibrary.listInGroup(this, AppPrefs.getActiveGroup(this));
    }

    // ------------------------------------------------------------------ display

    private void refreshSong() {
        if (Session.song() == null) {
            tvSong.setText("还没有选择曲目");
            tvPreview.setText("");
            return;
        }
        refreshSongTitle();
        renderPreview();
    }

    private void refreshSongTitle() {
        SongLoader.Song song = Session.song();
        if (song == null) return;
        String instName = AppPrefs.instrumentName(this);
        tvSong.setText(song.name + "\n" + song.notes.size() + " 个音符 · "
                + song.lengthMs / 1000 + " 秒 · " + AppPrefs.getKey(this) + " 调 · 和弦上限 "
                + AppPrefs.getChordLimit(this) + " · " + instName);
    }

    /** Draws the pad sequence for the settings currently stored in {@link AppPrefs}. */
    private void renderPreview() {
        SongLoader.Song song = Session.song();
        if (song == null) return;
        if (isRecording()) {
            renderRecordingPreview();
            return;
        }
        List<RawNote> mono = SongLoader.monophonic(song.notes);
        int root = AppPrefs.getRootPitchClass(this);
        int tonic = PadMapper.tonicFor(mono, root);
        int chord = AppPrefs.getChordLimit(this);

        List<TapPlanner.Hit> hits = TapPlanner.plan(song.notes, root, tonic,
                AppPrefs.getUseZeroPad(this), 1.0f, chord);
        StringBuilder preview = new StringBuilder();
        int maxVoices = 0;
        int holdHits = 0;
        int shown = 0;
        for (int i = 0; i < hits.size() && shown < 60; i++) {
            TapPlanner.Hit hit = hits.get(i);
            int[] slots = hit.slots;
            if (slots.length > maxVoices) maxVoices = slots.length;
            if (hit.hasHold()) holdHits++;
            for (int s = 0; s < slots.length; s++) {
                if (s > 0) preview.append('+');
                preview.append(PadMapper.shortOf(slots[s]));
                if (hit.holdMs[s] > TapPlanner.TAP_MS) preview.append('~');
            }
            preview.append(' ');
            shown++;
        }
        tvPreview.setText("【" + AppPrefs.getKey(this) + " 调】共 " + hits.size() + " 次点击，最多同时 "
                + maxVoices + " 个键（上限 " + chord + "），其中 " + holdHits + " 次含长按\n前 " + shown
                + " 次（' = 高八度，, = 低八度，+ = 同时按下，~ = 长按连音）：\n" + preview
                + "\n\n改【设置】里的参数后回到这里会自动刷新。");
    }

    /** Recordings preview as the pads that were pressed, in order. */
    private void renderRecordingPreview() {
        RecordingCodec.Data data = RecordingStore.load(this, RecordingStore.idOf(Session.uri()));
        if (data == null) {
            tvPreview.setText("这条录音读不出来了。");
            return;
        }
        StringBuilder preview = new StringBuilder();
        int shown = 0;
        for (int i = 0; i < data.hits.size() && shown < 60; i++) {
            preview.append(PadMapper.shortOf(data.hits.get(i).slot)).append(' ');
            shown++;
        }
        tvPreview.setText("【录音】共 " + data.hits.size() + " 次按键，"
                + (data.lengthMs() / 1000) + " 秒\n前 " + shown + " 次：\n" + preview
                + "\n\n录音按存下的琴键直接回放，不经过解析。");
    }


    // ------------------------------------------------------------------ playback

    /** True when the current entry is a recorded performance rather than a parsed song. */
    private boolean isRecording() {
        return RecordingStore.isRecording(Session.uri());
    }

    /**
     * A recording is replayed straight from its stored presses.
     *
     * <p>Deliberately not routed through the notes: going pads -> notes -> pads would have to
     * re-derive the tonic, and a recording that used the low pad would come back an octave out.
     */
    private List<Playback.Tap> buildRecordingTaps() {
        List<Playback.Tap> taps = new ArrayList<Playback.Tap>();
        RecordingCodec.Data data = RecordingStore.load(this, RecordingStore.idOf(Session.uri()));
        if (data == null) return taps;
        float speed = AppPrefs.getSpeed(this);
        if (speed <= 0f) speed = 1f;
        long lastAt = Long.MIN_VALUE / 4;
        for (int i = 0; i < data.hits.size(); i++) {
            RecordingCodec.Hit hit = data.hits.get(i);
            float[] p = AppPrefs.getPad(this, hit.slot);
            if (p == null) continue;
            long at = TapPlanner.LEAD_IN_MS + Math.round(hit.atMs / speed);
            if (at - lastAt < TapPlanner.MIN_GAP_MS) continue;
            taps.add(new Playback.Tap(new float[]{p[0]}, new float[]{p[1]}, at));
            lastAt = at;
        }
        return taps;
    }

    private List<Playback.Tap> buildTaps() {
        List<Playback.Tap> taps = new ArrayList<Playback.Tap>();
        if (isRecording()) return buildRecordingTaps();
        SongLoader.Song song = Session.song();
        if (song == null || song.notes.isEmpty()) return taps;
        int root = AppPrefs.getRootPitchClass(this);
        float speed = AppPrefs.getSpeed(this);
        if (speed <= 0f) speed = 1f;
        List<RawNote> mono = SongLoader.monophonic(song.notes);
        int tonic = PadMapper.tonicFor(mono, root);

        List<TapPlanner.Hit> hits = TapPlanner.plan(song.notes, root, tonic,
                AppPrefs.getUseZeroPad(this), speed, AppPrefs.getChordLimit(this));
        for (int i = 0; i < hits.size(); i++) {
            TapPlanner.Hit hit = hits.get(i);
            float[] xs = new float[hit.slots.length];
            float[] ys = new float[hit.slots.length];
            long[] holdMs = new long[hit.slots.length];
            int n = 0;
            for (int s = 0; s < hit.slots.length; s++) {
                float[] p = AppPrefs.getPad(this, hit.slots[s]);
                if (p == null) continue;
                xs[n] = p[0];
                ys[n] = p[1];
                holdMs[n] = hit.holdMs[s];
                n++;
            }
            if (n == 0) continue;
            if (n < xs.length) {
                xs = java.util.Arrays.copyOf(xs, n);
                ys = java.util.Arrays.copyOf(ys, n);
                holdMs = java.util.Arrays.copyOf(holdMs, n);
            }
            taps.add(new Playback.Tap(xs, ys, hit.atMs, holdMs));
        }
        return taps;
    }

    private void play() {
        if (Session.uri() == null) {
            setStatus("还没有选曲目。到【曲目库】选一首，或直接导入一个文件。");
            return;
        }
        if (!AppPrefs.hasCalibration(this)) {
            setStatus("琴键还没校准完整（" + AppPrefs.calibratedCount(this) + "/" + AppPrefs.slotCount()
                    + "）。到【设置】里点【校准琴键】。");
            return;
        }
        if (buildTaps().isEmpty()) {
            setStatus("没有可弹奏的音符：这首曲子解析出来是空的，换一首或重新解析。");
            return;
        }
        whenServiceReady(new Runnable() {
            @Override
            public void run() {
                startCountdown();
            }
        });
    }

    /**
     * Waits for the accessibility service to actually bind before doing something that needs it.
     *
     * <p>Turning the service on in system settings and coming straight back used to fail: the switch
     * was on, the binding had not arrived yet, and the app treated "not connected yet" exactly like
     * "not enabled" and gave up. Waiting a couple of seconds covers the first case; the message for
     * the second tells the user the one thing that reliably fixes it, which is toggling it again.
     */
    private void whenServiceReady(final Runnable action) {
        if (HandpanAccessibilityService.isReady()) {
            serviceWait = 0;
            action.run();
            return;
        }
        if (HandpanAccessibilityService.isEnabled(this) && serviceWait < SERVICE_WAIT_TRIES) {
            serviceWait++;
            setStatus("无障碍已开启，正在等它连上…");
            ui.postDelayed(new Runnable() {
                @Override
                public void run() {
                    whenServiceReady(action);
                }
            }, SERVICE_WAIT_MS);
            return;
        }
        boolean enabled = HandpanAccessibilityService.isEnabled(this);
        serviceWait = 0;
        setStatus(enabled
                ? "无障碍服务开着，但系统一直没把它连上。\n"
                        + "到系统设置的无障碍里把它【关掉再打开】一次，回来再点开始。"
                : "无障碍服务未开启，无法自动弹奏。到【设置】里开启。");
    }

    /** Runs the countdown, then starts playback. Used both by 【开始演奏】 and chained playback. */
    private void startCountdown() {
        OverlayController.showTransport(this, transport());
        OverlayController.setPaused(false);
        countdownLeft = COUNTDOWN_SEC;
        setStatus("准备演奏：" + currentName() + "　请切到游戏！");
        ui.post(new Runnable() {
            @Override
            public void run() {
                if (countdownLeft > 0) {
                    Toast.makeText(getApplicationContext(), countdownLeft + " 秒后开始演奏",
                            Toast.LENGTH_SHORT).show();
                    countdownLeft--;
                    ui.postDelayed(this, 1000L);
                } else {
                    startNow();
                }
            }
        });
    }

    /** Starts playing the current song immediately, with no countdown. */
    private void startNow() {
        final List<Playback.Tap> taps = buildTaps();
        if (taps.isEmpty()) {
            OverlayController.hideStopButton();
            setStatus("没有可弹奏的音符。");
            return;
        }
        whenServiceReady(new Runnable() {
            @Override
            public void run() {
                beginRun(taps);
            }
        });
    }

    private void beginRun(List<Playback.Tap> taps) {
        if (!HandpanAccessibilityService.isReady()) {
            OverlayController.hideStopButton();
            setStatus("无障碍服务没连上，无法弹奏。到系统设置里把它关掉再打开一次。");
            return;
        }
        OverlayController.setPaused(false);

        // Playback.start() stops whatever was running, and that stop reports "finished" to the same
        // listener that hides the bar - so the bar has to be ensured *after* starting, not before.
        // Doing it the other way round is what made the controls vanish from time to time.
        Playback.start(taps, playbackListener());
        if (!OverlayController.isBarVisible()) {
            OverlayController.showTransport(this, transport());
        }
        setStatus("演奏中…（" + taps.size() + " 次点击，" + modeDescription() + "）");
    }

    /** Floating bar callbacks: previous / pause-resume / next / stop. */
    private OverlayController.Transport transport() {
        return new OverlayController.Transport() {
            @Override
            public void onPrevious() {
                switchSong(-1);
            }

            @Override
            public void onPauseResume() {
                if (Playback.isPaused()) {
                    Playback.resume();
                    OverlayController.setPaused(false);
                    setStatus("已继续：" + currentName());
                } else {
                    Playback.pause();
                    OverlayController.setPaused(true);
                    setStatus("已暂停。点悬浮【继续】恢复，【下一首】换歌。");
                }
            }

            @Override
            public void onNext() {
                switchSong(1);
            }

            @Override
            public void onStop() {
                stop();
            }
        };
    }

    /**
     * Jumps to the previous or next song in the library.
     *
     * <p>Unlike the automatic chaining after a finished run, this starts as soon as the song is
     * ready: the user pressed the button from inside the game, so making them wait through another
     * countdown would just be in the way.
     */
    private void switchSong(int delta) {
        List<SongLibrary.Entry> entries = playlist();
        if (entries.isEmpty()) {
            setStatus("分组「" + SongLibrary.groupLabel(AppPrefs.getActiveGroup(this))
                    + "」里没有曲目，先切换分组或到【曲目库】导入。");
            return;
        }
        List<String> uris = new ArrayList<String>();
        for (int i = 0; i < entries.size(); i++) uris.add(entries.get(i).uri);
        int target = PlaylistNavigator.step(PlaylistNavigator.indexOf(uris, Session.uri()), delta,
                entries.size());
        if (target < 0) {
            setStatus("曲目库是空的。");
            return;
        }
        // Keep the bar on screen: after switching, the user may immediately want to switch again,
        // pause, or stop. Hiding it here is what made 下一首 look like it closed the controls.
        switching = true;
        try {
            Playback.stop();
        } finally {
            switching = false;
        }
        ui.removeCallbacksAndMessages(null);
        SongLibrary.Entry entry = entries.get(target);
        setStatus((delta < 0 ? "上一首：" : "下一首：") + entry.name + " …");
        loadForChain(entry, false);
    }

    private Playback.Listener playbackListener() {
        return new Playback.Listener() {
            @Override
            public void onProgress(final int done, final int total) {
                if (done % 20 != 0 && done != total) return;
                setStatus("演奏中… " + done + "/" + total + "　" + modeDescription());
            }

            @Override
            public void onFinish(final boolean completed) {
                if (switching) return; // the switch path handles the UI
                if (completed) {
                    int mode = AppPrefs.getPlayMode(MainActivity.this);
                    if (mode == AppPrefs.MODE_SEQUENCE || mode == AppPrefs.MODE_RANDOM) {
                        advance();
                        return;
                    }
                    // 单曲循环: the same song again, with the same lead-in the taps already carry.
                    setStatus("单曲循环，重来一遍：" + currentName());
                    startNow();
                    return;
                }
                // Not completed means playback was interrupted. Only the user's own 停止 should take
                // the controls away; if the run died for some other reason (the accessibility service
                // went away for a moment, say) leaving the bar up is the difference between "press
                // 停止" and having no controls at all.
                if (userStopped) {
                    OverlayController.hideStopButton();
                    setStatus("已停止。" + droppedNote());
                } else {
                    if (!OverlayController.isBarVisible()) {
                        OverlayController.showTransport(MainActivity.this, transport());
                    }
                    setStatus("演奏中断了。点【开始】重来，或用悬浮条换一首。" + droppedNote());
                }
            }
        };
    }

    /**
     * A note about gestures the system refused, or an empty string when everything went out.
     *
     * <p>Refused gestures are the one failure the app cannot fix by itself, and they used to be
     * completely invisible: the run "finished" and nothing had played. Saying so turns a mystery into
     * something with a next step.
     */
    private String droppedNote() {
        int dropped = Playback.dropped();
        if (dropped <= 0) return "";
        return "\n注意：有 " + dropped + " 次点击被系统拒绝了（没发到游戏）。"
                + "如果整首都没声音，到系统设置里把无障碍服务【关掉再打开】一次。";
    }

    private void stop() {
        countdownLeft = 0;
        ui.removeCallbacksAndMessages(null);
        userStopped = true;
        try {
            Playback.stop();
        } finally {
            userStopped = false;
        }
        OverlayController.hideStopButton();
        setStatus("已停止。");
    }

    // ------------------------------------------------------------------ playback parameters

    /** Wires the parameter controls that sit right under the song title. */
    private void setupParams() {
        spKey = (Spinner) findViewById(R.id.sp_key);
        spChord = (Spinner) findViewById(R.id.sp_chord);
        etBpm = (EditText) findViewById(R.id.et_bpm);
        etSpeed = (EditText) findViewById(R.id.et_speed);
        cbZero = (CheckBox) findViewById(R.id.cb_zero);

        ArrayAdapter<String> keys = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, KeyDetector.KEYS);
        keys.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spKey.setAdapter(keys);

        refreshChordOptions();

        spKey.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                AppPrefs.setKey(MainActivity.this, KeyDetector.KEYS[position]);
                onParamsChanged();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        spChord.setOnItemSelectedListener(chordListener);
        cbZero.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                AppPrefs.setUseZeroPad(MainActivity.this, isChecked);
                onParamsChanged();
            }
        });
        TextWatcher watcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                AppPrefs.setBpm(MainActivity.this,
                        (int) number(etBpm.getText().toString(), 90f, 20f, 400f));
                AppPrefs.setSpeed(MainActivity.this,
                        number(etSpeed.getText().toString(), 1.0f, 0.25f, 4.0f));
                onParamsChanged();
            }
        };
        etBpm.addTextChangedListener(watcher);
        etSpeed.addTextChangedListener(watcher);

        syncParamsFromPrefs();
    }

    /** Pushes stored parameters into the controls (called on load, including snapshot restores). */
    private void syncParamsFromPrefs() {
        String key = AppPrefs.getKey(this);
        for (int i = 0; i < KeyDetector.KEYS.length; i++) {
            if (KeyDetector.KEYS[i].equals(key)) spKey.setSelection(i);
        }
        int chord = AppPrefs.getChordLimit(this);
        int[] options = AppPrefs.maxChordOptions();
        for (int i = 0; i < options.length; i++) {
            if (options[i] == chord) spChord.setSelection(i);
        }
        String bpm = String.valueOf(AppPrefs.getBpm(this));
        if (!bpm.equals(etBpm.getText().toString())) etBpm.setText(bpm);
        String speed = String.valueOf(AppPrefs.getSpeed(this));
        if (!speed.equals(etSpeed.getText().toString())) etSpeed.setText(speed);
        cbZero.setChecked(AppPrefs.getUseZeroPad(this));
        refreshInstrumentLabel();
    }

    /** The preview is the point of editing these in place, so redraw it on every change. */
    private void onParamsChanged() {
        refreshSongTitle();
        renderPreview();
    }

    /** Rebuilds the chord-limit choices when the instrument (and therefore its rules) changes. */
    private void refreshChordOptions() {
        if (spChord == null) return;
        // setAdapter fires onItemSelected(0); read the saved value first and mute the callback
        // while rebuilding, or every instrument switch would silently reset the limit to 1.
        int chord = AppPrefs.getChordLimit(this);
        int[] options = AppPrefs.maxChordOptions();
        List<String> labels = new ArrayList<String>();
        for (int i = 0; i < options.length; i++) {
            int n = options[i];
            labels.add(n + " 个键" + (n == AppPrefs.DEFAULT_CHORD ? "（默认）" : ""));
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        chordSyncing = true;
        spChord.setOnItemSelectedListener(null);
        spChord.setAdapter(adapter);
        int selected = 0;
        for (int i = 0; i < options.length; i++) {
            if (options[i] == chord) selected = i;
        }
        spChord.setSelection(selected);
        chordSyncing = false;
        spChord.setOnItemSelectedListener(chordListener);
    }

    private static float number(String text, float fallback, float min, float max) {
        try {
            float v = Float.parseFloat(text.trim());
            if (v < min) v = min;
            if (v > max) v = max;
            return v;
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    // ------------------------------------------------------------------ parse and save

    /**
     * 自动解析：识别调性与曲速，并用识别结果覆盖当前设定。
     *
     * <p>导入文件走的也是这条路。之所以单独做成按钮，是因为你随时可能想"回到自动"——
     * 手动改过调性之后，只有这个按钮能把它交还给自动识别。
     */
    private void autoParse() {
        final String uri = Session.uri();
        if (uri == null) {
            setStatus("当前曲目没有对应的原始文件。到【曲目库】导入一个文件。");
            return;
        }
        setStatus("正在自动解析 " + currentName() + " …（自动识调 + 自动识速，会覆盖当前设定）");
        Loader.load(this, android.net.Uri.parse(uri), new Loader.Callback() {
            @Override
            public void onLoaded(android.net.Uri loaded, SongLoader.Song song) {
                applyAutoDetection(song);
                Session.set(loaded.toString(), song);
                shownVersion = Session.version();
                syncParamsFromPrefs();
                refreshSong();
                setStatus("已自动解析：" + song.notes.size() + " 个音符"
                        + "\n自动识别调性：" + AppPrefs.getKey(MainActivity.this)
                        + "　曲速约 " + AppPrefs.getBpm(MainActivity.this) + " BPM"
                        + "\n（想固定成自己的设定，改好参数后按【手动解析】）");
            }

            @Override
            public void onError(android.net.Uri failed, Throwable error) {
                setStatus("自动解析失败：" + Loader.describe(error));
            }
        });
    }

    /**
     * 手动解析：完全按首页上当前的设定来，不做任何自动识别。
     *
     * <p>与自动解析的区别就在这一步——自动会被识别结果覆盖，手动则保留你设的调性和 BPM。
     * 对简谱文本来说 BPM 会直接改变时值，所以两种模式的结果是真的不一样。
     */
    private void manualParse() {
        final String uri = Session.uri();
        if (uri == null) {
            setStatus("当前曲目没有对应的原始文件。到【曲目库】导入一个文件。");
            return;
        }
        final String key = AppPrefs.getKey(this);
        final int bpm = AppPrefs.getBpm(this);
        setStatus("正在按当前设定解析 " + currentName() + " …（保持 " + key + " 调 / " + bpm
                + " BPM，不自动识别）");
        Loader.load(this, android.net.Uri.parse(uri), new Loader.Callback() {
            @Override
            public void onLoaded(android.net.Uri loaded, SongLoader.Song song) {
                Session.set(loaded.toString(), song);
                shownVersion = Session.version();
                refreshSong();
                setStatus("已按当前设定解析：" + song.notes.size() + " 个音符"
                        + "\n调性 " + key + "　BPM " + bpm + "　（未自动识别）");
            }

            @Override
            public void onError(android.net.Uri failed, Throwable error) {
                setStatus("手动解析失败：" + Loader.describe(error));
            }
        });
    }

    /** Runs key and tempo detection and writes the results into the settings. */
    private void applyAutoDetection(SongLoader.Song song) {
        AutoDetect.apply(this, song.notes);
    }

    /** Stores the parsed notes plus the settings on screen, so this song never parses again. */
    private void manualSave() {
        SongLoader.Song song = Session.song();
        String uri = Session.uri();
        if (song == null || uri == null) {
            setStatus("还没有可保存的内容。到【曲目库】导入并解析一首曲子。");
            return;
        }
        boolean ok = SongCache.save(this, uri, song, AppPrefs.getKey(this),
                AppPrefs.getBpm(this), AppPrefs.getUseZeroPad(this), AppPrefs.getChordLimit(this));
        setStatus(ok
                ? "已存档：" + song.name + "（" + song.notes.size() + " 个音符）\n"
                        + "以后选这一首会直接读存档播放，不再解析原文件。"
                : "保存失败，请重试。");
    }

    // ------------------------------------------------------------------ sequence / random

    /** Picks the next song after a finished run, when the mode asks for it. */
    private void advance() {
        int mode = AppPrefs.getPlayMode(this);
        // The bar is left alone: startCountdown replaces it, and if loading the next song fails the
        // user still has a working 停止 instead of no controls at all.
        List<SongLibrary.Entry> entries = playlist();
        if (entries.size() < 2) {
            setStatus("演奏完成。分组「" + SongLibrary.groupLabel(AppPrefs.getActiveGroup(this))
                    + "」里只有 " + entries.size() + " 首，无法继续"
                    + (mode == AppPrefs.MODE_RANDOM ? "随机" : "循环") + "演奏。");
            return;
        }
        List<String> uris = new ArrayList<String>();
        for (int i = 0; i < entries.size(); i++) uris.add(entries.get(i).uri);
        int index = PlaylistNavigator.indexOf(uris, Session.uri());
        int next = mode == AppPrefs.MODE_RANDOM
                ? PlaylistNavigator.randomOther(index, entries.size(), random.nextInt(entries.size()))
                : PlaylistNavigator.step(index, 1, entries.size());
        if (next < 0) next = 0;
        SongLibrary.Entry entry = entries.get(next);
        setStatus((mode == AppPrefs.MODE_RANDOM ? "组内随机" : "组内循环")
                + "演奏下一首：" + entry.name + " …");
        loadForChain(entry, true);
    }

    /** Loads a song for chained playback, preferring its snapshot, then starts the countdown. */
    private void loadForChain(final SongLibrary.Entry entry, final boolean withCountdown) {
        SongOpener.open(this, entry, new SongOpener.Callback() {
            @Override
            public void onStatus(String message) {
                // onOpened reports the result; the opener's progress text is only useful on the
                // library screen, not while a song is being chained in from inside the game.
            }

            @Override
            public void onOpened(SongLibrary.Entry opened) {
                shownVersion = Session.version();
                refreshSong();
                if (withCountdown) {
                    setStatus("下一首：" + currentName() + "　准备演奏…");
                    startCountdown();
                } else {
                    startNow();
                }
            }

            @Override
            public void onError(String message) {
                OverlayController.hideStopButton();
                setStatus("下一首" + message);
            }
        });
    }

    // ------------------------------------------------------------------ util

    private String currentName() {
        SongLoader.Song song = Session.song();
        return song == null ? "(未命名)" : song.name;
    }

    private String modeDescription() {
        int mode = AppPrefs.getPlayMode(this);
        String group = SongLibrary.groupLabel(AppPrefs.getActiveGroup(this));
        if (mode == AppPrefs.MODE_RANDOM) return "组内随机演奏（" + group + "）";
        if (mode == AppPrefs.MODE_SEQUENCE) return "组内循环演奏（" + group + "）";
        return "单曲循环";
    }

    private void setStatus(String message) {
        tvStatus.setText(message);
    }
}
