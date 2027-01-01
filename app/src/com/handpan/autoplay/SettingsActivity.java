package com.handpan.autoplay;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Settings screen: permissions and calibration only.
 *
 * <p>Playback parameters (key, BPM, speed, chord limit, octave) live on the play screen, directly
 * under the current song title, because that is where they are actually adjusted - tweaking them and
 * watching the preview update in place beats bouncing to another screen. This screen keeps the
 * things you set once.
 */
public class SettingsActivity extends Activity {

    private TextView tvPerms;
    private Spinner spInstrument;

    /** Progress of the wait for the accessibility service to bind. */
    private int serviceWait;
    private static final long SERVICE_WAIT_MS = 200L;
    private static final int SERVICE_WAIT_TRIES = 15;

    /** Main-looper handler, so a retry survives the user leaving the screen and coming back. */
    private static final android.os.Handler PERM =
            new android.os.Handler(android.os.Looper.getMainLooper());

    private final HandpanAccessibilityService.Listener serviceListener =
            new HandpanAccessibilityService.Listener() {
                @Override
                public void onServiceStateChanged(boolean ready) {
                    if (tvPerms != null) refreshPermissions();
                }
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppPrefs.restoreInstrument(this);
        setContentView(R.layout.activity_settings);
        setTitle("设置");

        tvPerms = (TextView) findViewById(R.id.tv_perms);
        setupInstrument();
        HandpanAccessibilityService.addListener(serviceListener);

        // The action bar shows no up arrow here (these screens are launched from the play screen
        // rather than declared as its children), so the page carries its own way back.
        findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        findViewById(R.id.btn_overlay).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                OverlayController.requestPermission(SettingsActivity.this);
            }
        });
        findViewById(R.id.btn_access).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    AppPrefs.setAccessibilityWanted(SettingsActivity.this, true);
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                } catch (RuntimeException e) {
                    toast("打不开无障碍设置，请手动到 设置 → 无障碍");
                }
            }
        });
        findViewById(R.id.btn_calibrate).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                calibrate();
            }
        });
        findViewById(R.id.btn_test).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                testPads();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (spInstrument != null) {
            int pos = AppPrefs.getInstrumentId(this) == Instruments.HAND_PAN_15 ? 1 : 0;
            if (spInstrument.getSelectedItemPosition() != pos) spInstrument.setSelection(pos);
        }
        refreshPermissions();
    }

    @Override
    protected void onDestroy() {
        HandpanAccessibilityService.removeListener(serviceListener);
        super.onDestroy();
    }

    /** Instrument template can be switched here too, so calibration and mode stay on one page. */
    private void setupInstrument() {
        TextView label = new TextView(this);
        label.setText("乐器模板（键位坐标通用，切换后无需重新校准）");
        label.setTextSize(13f);
        android.view.ViewGroup parent = (android.view.ViewGroup) tvPerms.getParent();
        parent.addView(label, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
        spInstrument = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, Instruments.names());
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spInstrument.setAdapter(adapter);
        parent.addView(spInstrument, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
        spInstrument.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> adapterView, View view, int position, long id) {
                int wanted = position == 1 ? Instruments.HAND_PAN_15 : Instruments.HAND_PAN_9;
                if (wanted != AppPrefs.getInstrumentId(SettingsActivity.this)) {
                    AppPrefs.setInstrumentId(SettingsActivity.this, wanted);
                    toast("乐器模板已切换，已校准的键位依然有效。分组绑定在曲目库 ✎ 组设置里改。");
                    refreshPermissions();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> adapterView) {
            }
        });
        spInstrument.setSelection(AppPrefs.getInstrumentId(this) == Instruments.HAND_PAN_15 ? 1 : 0);
    }

    private void refreshPermissions() {
        boolean overlay = OverlayController.canDraw(this);
        boolean access = HandpanAccessibilityService.isReady();
        boolean enabled = HandpanAccessibilityService.isEnabled(this);
        int calibrated = AppPrefs.calibratedCount(this);
        tvPerms.setText("悬浮窗 " + (overlay ? "✓" : "✗")
                + "　无障碍 " + (access ? "✓" : (enabled ? "待连接" : "✗"))
                + "　已校准 " + calibrated + "/" + AppPrefs.slotCount() + " 键"
                + "　乐器 " + AppPrefs.instrumentName(this));
    }

    private void calibrate() {
        if (!OverlayController.canDraw(this)) {
            toast("需要先授予「悬浮窗」权限，才能把校准层盖在游戏上。");
            OverlayController.requestPermission(this);
            return;
        }
        Toast.makeText(getApplicationContext(),
                "请切到游戏，按提示依次点 " + AppPrefs.slotCount() + " 个琴键的正中心",
                Toast.LENGTH_LONG).show();
        OverlayController.startCalibration(this, new OverlayController.CalibrationCallback() {
            @Override
            public void onFinished(boolean completed) {
                toast(completed ? "校准完成：" + AppPrefs.slotCount() + " 个琴键坐标已保存"
                        : "校准已取消");
                refreshPermissions();
            }
        });
    }

    /** Taps every calibrated pad once so the user can check the coordinates before a real run. */
    private void testPads() {
        if (!AppPrefs.hasCalibration(this)) {
            toast("还没校准完整，先点【校准琴键】。");
            return;
        }
        whenServiceReady(new Runnable() {
            @Override
            public void run() {
                runTestPads();
            }
        });
    }

    /**
     * Waits for the accessibility service to bind before testing.
     *
     * <p>Coming straight back from switching the service on used to fail here: the switch was on, the
     * binding had not arrived, and "not connected yet" was treated as "not enabled".
     */
    private void whenServiceReady(final Runnable action) {
        if (HandpanAccessibilityService.isReady()) {
            serviceWait = 0;
            action.run();
            return;
        }
        if (HandpanAccessibilityService.isEnabled(this) && serviceWait < SERVICE_WAIT_TRIES) {
            serviceWait++;
            toast("无障碍已开启，等它连上…");
            PERM.postDelayed(new Runnable() {
                @Override
                public void run() {
                    whenServiceReady(action);
                }
            }, SERVICE_WAIT_MS);
            return;
        }
        boolean enabled = HandpanAccessibilityService.isEnabled(this);
        serviceWait = 0;
        if (enabled) {
            tvPerms.setText("无障碍服务开着，但系统一直没把它连上。\n"
                    + "到系统设置的无障碍里把它【关掉再打开】一次，回来再点【试弹一遍】。");
            toast("无障碍没连上：去系统设置里关掉再打开一次。");
        } else {
            toast("无障碍服务未开启，无法试弹。先点上面的【开启无障碍服务】。");
        }
    }

    private void runTestPads() {
        List<Playback.Tap> taps = new ArrayList<Playback.Tap>();
        for (int slot = 0; slot < AppPrefs.slotCount(); slot++) {
            float[] p = AppPrefs.getPad(this, slot);
            if (p != null) {
                taps.add(new Playback.Tap(new float[]{p[0]}, new float[]{p[1]},
                        800L + slot * 700L));
            }
        }
        OverlayController.showStopButton(this, new Runnable() {
            @Override
            public void run() {
                Playback.stop();
                OverlayController.hideStopButton();
            }
        });
        Toast.makeText(getApplicationContext(),
                "试弹中：依次点按 " + AppPrefs.slotCount() + " 个琴键，请切到游戏看哪个键没亮",
                Toast.LENGTH_LONG).show();
        Playback.start(taps, new Playback.Listener() {
            @Override
            public void onProgress(int done, int total) {
            }

            @Override
            public void onFinish(boolean completed) {
                OverlayController.hideStopButton();
                int dropped = Playback.dropped();
                if (dropped > 0) {
                    // The visible half of the silent failure: gestures the device refused outright.
                    Toast.makeText(getApplicationContext(),
                            "试弹结束，但有 " + dropped + " 下被系统拒绝了（没发到游戏）。\n"
                                    + "到系统设置里把无障碍服务关掉再打开一次。",
                            Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    private void toast(String message) {
        Toast.makeText(getApplicationContext(), message, Toast.LENGTH_SHORT).show();
    }
}
