package com.handpan.autoplay;

import java.util.ArrayList;
import java.util.List;

/**
 * Covers the long-press (continuous 啊) scheduling: one held key, several keys held together,
 * different durations inside one chord, and the rule that a hold never overlaps the next gesture.
 */
public class TestLongPress {
    static int pass = 0, fail = 0;

    static void check(String name, boolean ok, String detail) {
        if (ok) { pass++; System.out.println("  [PASS] " + name); }
        else { fail++; System.out.println("  [FAIL] " + name + " -> " + detail); }
    }

    private static List<RawNote> notes(int[][] spec) {
        List<RawNote> out = new ArrayList<RawNote>();
        for (int i = 0; i < spec.length; i++) {
            out.add(new RawNote(spec[i][0], spec[i][1], spec[i][2]));
        }
        return out;
    }

    private static List<TapPlanner.Hit> plan(int[][] spec) {
        return TapPlanner.plan(notes(spec), 0, 60, true, 1.0f, 9);
    }

    public static void main(String[] args) {
        PadMapper.setInstrument(Instruments.HAND_PAN_9);

        List<TapPlanner.Hit> shortNote = plan(new int[][]{{60, 0, 90}});
        check("短音符仍是普通点击",
                shortNote.size() == 1 && shortNote.get(0).holdMs[0] == TapPlanner.TAP_MS
                        && !shortNote.get(0).hasHold(), "");

        List<TapPlanner.Hit> longNote = plan(new int[][]{{60, 0, 700}});
        check("孤立长音符变成长按",
                longNote.size() == 1 && longNote.get(0).holdMs[0] == 700
                        && longNote.get(0).hasHold(), "");

        List<TapPlanner.Hit> fast = TapPlanner.plan(notes(new int[][]{{60, 0, 700}}),
                0, 60, true, 2.0f, 9);
        check("长按随播放速度缩短", fast.size() == 1 && fast.get(0).holdMs[0] == 350, "");

        List<TapPlanner.Hit> dense = plan(new int[][]{{60, 0, 800}, {64, 60, 100}});
        check("下一击太近时不长按",
                dense.size() == 2 && dense.get(0).holdMs[0] == TapPlanner.TAP_MS, "");

        List<TapPlanner.Hit> clipped = plan(new int[][]{{60, 0, 800}, {64, 500, 100}});
        check("长按被剪到下一击前留尾部",
                clipped.size() == 2
                        && clipped.get(0).holdMs[0] == 500 - 40,
                "" + (clipped.isEmpty() ? -1 : clipped.get(0).holdMs[0]));

        List<TapPlanner.Hit> capped = plan(new int[][]{{60, 0, 9000}});
        check("超长音符被上限截断",
                capped.size() == 1 && capped.get(0).holdMs[0] == TapPlanner.MAX_HOLD_MS, "");

        List<TapPlanner.Hit> chord = plan(new int[][]{
                {60, 0, 800}, {64, 0, 90}, {67, 0, 500}});
        TapPlanner.Hit c = chord.isEmpty() ? null : chord.get(0);
        boolean mixed = c != null && c.holdMs.length == c.slots.length && c.voices() >= 2;
        boolean legal = mixed;
        if (mixed) {
            boolean sawHold = false, sawClick = false;
            for (int i = 0; i < c.holdMs.length; i++) {
                long h = c.holdMs[i];
                if (h != TapPlanner.TAP_MS && h != 500 && h != 800) legal = false;
                if (h > TapPlanner.TAP_MS) sawHold = true;
                else sawClick = true;
            }
            legal = legal && sawHold && sawClick;
        }
        check("同一次点击可同时按下多个键", chord.size() == 1 && c.voices() >= 2, "");
        check("和弦内点击与长按可以按各自时长并存", legal, "");

        List<TapPlanner.Hit> holds = plan(new int[][]{
                {60, 0, 800}, {62, 0, 600}, {64, 0, 500}});
        int held = 0;
        if (holds.size() == 1) {
            for (int i = 0; i < holds.get(0).holdMs.length; i++) {
                if (holds.get(0).holdMs[i] > TapPlanner.TAP_MS) held++;
            }
        }
        check("多键同时长按落在同一次手势", holds.size() == 1 && held >= 2, "held=" + held);

        // Every hold must end before the next gesture starts, or dispatchGesture cancels it.
        boolean safe = true;
        for (int i = 0; i + 1 < dense.size(); i++) {
            long gap = dense.get(i + 1).atMs - dense.get(i).atMs;
            if (gap < TapPlanner.MIN_GAP_MS) safe = false;
            for (int s = 0; s < dense.get(i).holdMs.length; s++) {
                long hold = dense.get(i).holdMs[s];
                if (hold > TapPlanner.TAP_MS && hold > gap - 40) {
                    safe = false;
                }
            }
        }
        check("长按不越界到下一击", safe, "");

        TapPlanner.Hit defaults = new TapPlanner.Hit(new int[]{0, 1}, 0L);
        TapPlanner.Hit partial = new TapPlanner.Hit(new int[]{0, 1, 2}, 0L, new long[]{500});
        check("缺省与不齐的时长数组都安全",
                defaults.holdMs.length == 2 && defaults.holdMs[1] == TapPlanner.TAP_MS
                        && partial.holdMs.length == 3 && partial.holdMs[0] == 500
                        && partial.holdMs[2] == TapPlanner.TAP_MS, "");

        // The fixed-pitch 15-key board uses the same hold machinery.
        PadMapper.setInstrument(Instruments.HAND_PAN_15);
        List<TapPlanner.Hit> fixed = plan(new int[][]{{72, 0, 640}, {76, 0, 400}});
        check("天钿变声器也能多键同时长按",
                fixed.size() == 1 && fixed.get(0).voices() == 2
                        && fixed.get(0).holdMs[0] > TapPlanner.TAP_MS
                        && fixed.get(0).holdMs[1] > TapPlanner.TAP_MS, "");
        PadMapper.setInstrument(Instruments.HAND_PAN_9);

        System.out.println("结果: PASS=" + pass + " FAIL=" + fail);
        if (fail > 0) System.exit(1);
    }
}
