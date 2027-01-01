package com.handpan.autoplay;

import java.util.ArrayList;
import java.util.List;

/**
 * Locks down the two-instrument rule framework: each template has its own parsing policy and pad
 * table, switching swaps both, and the original 手碟 behaviour is unchanged.
 *
 * <p>Also locks down the real 天钿变声器 tuning measured from the game's 15-key sound video, and
 * the fact that a fixed-pitch instrument must not be transposed by key or register choices.
 */
public class TestInstrumentRules {
    static int pass = 0, fail = 0;

    static void check(String name, boolean ok, String detail) {
        if (ok) { pass++; System.out.println("  [PASS] " + name); }
        else { fail++; System.out.println("  [FAIL] " + name + " -> " + detail); }
    }

    public static void main(String[] args) {
        Instruments.Spec handpan = Instruments.forId(Instruments.HAND_PAN_9);
        Instruments.Spec diantian = Instruments.forId(Instruments.HAND_PAN_15);

        check("两个模板各有独立规则对象", Instruments.ALL.length == 2 && handpan != diantian, "");
        check("模板名字稳定", "手碟".equals(handpan.name) && "天钿变声器".equals(diantian.name), "");
        check("键位数各自独立", handpan.slots == 9 && diantian.slots == 15, "");
        check("解析模式不同", handpan.degreeMode && !diantian.degreeMode, "");
        check("调性检测规则不同", handpan.detectKey && !diantian.detectKey, "");
        check("谱面直读规则不同", handpan.detectTablature && !diantian.detectTablature, "");
        check("简谱八度记号规则不同", !handpan.jianpuOctaveMarks && diantian.jianpuOctaveMarks, "");
        check("和弦上限规则不同", handpan.maxChord != diantian.maxChord, "");
        check("标签数量与键位数一致",
                handpan.label.length == 9 && handpan.shortLabel.length == 9
                        && diantian.label.length == 15 && diantian.shortLabel.length == 15, "");

        // The 9-key pitch table must agree with its degree/octave layout - one table drifted once.
        boolean pitchOk = true;
        for (int s = 0; s < handpan.slots; s++) {
            int expected = Instruments.scaleMidi(0,
                    (handpan.degree[s] - 1) + 7 * handpan.octave[s]);
            if (handpan.semitone[s] != expected) pitchOk = false;
        }
        check("手碟音位表与音级布局自洽", pitchOk, "");
        check("手碟调性搜索范围由键位表推出",
                handpan.tonicMin() == 15 && handpan.tonicMax() == 123,
                handpan.tonicMin() + ".." + handpan.tonicMax());
        check("天钿音域范围由自己的键位表推出",
                diantian.tonicMin() == 5 && diantian.tonicMax() == 108,
                diantian.tonicMin() + ".." + diantian.tonicMax());

        // Measured pitches in on-screen order (3 rows x 5), relative to C4 = 中音 1 = MIDI 60.
        int[] tuning = {12, 14, 16, 17, 19, 0, 2, 4, 5, 7, 9, 11, -5, -3, -1};
        check("天钿 15 键音位表与实测一致",
                java.util.Arrays.equals(diantian.semitone, tuning),
                java.util.Arrays.toString(diantian.semitone));
        String[] labels = {
                "高音 1", "高音 2", "高音 3", "高音 4", "高音 5",
                "中音 1", "中音 2", "中音 3", "中音 4", "中音 5",
                "中音 6", "中音 7", "低音 5", "低音 6", "低音 7",
        };
        check("校准标签与游戏键面顺序一致",
                java.util.Arrays.equals(diantian.label, labels), "");
        boolean layoutOk = true;
        int[] degrees = {1, 2, 3, 4, 5, 1, 2, 3, 4, 5, 6, 7, 5, 6, 7};
        int[] octaves = {1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, -1, -1, -1};
        for (int s = 0; s < 15; s++) {
            int expected = Instruments.scaleMidi(0, (degrees[s] - 1) + 7 * octaves[s]);
            if (diantian.semitone[s] != expected) layoutOk = false;
        }
        check("天钿音位表与键面数字/八度记号自洽", layoutOk, "");

        PadMapper.setInstrument(Instruments.HAND_PAN_9);
        check("切换后 spec 同步", PadMapper.spec() == handpan, "");
        check("手碟仍是音级映射", PadMapper.slotFor(45, 0, 60, true) == 8, "");
        List<RawNote> tab = new ArrayList<RawNote>();
        for (int s = 0; s < 9; s++) tab.add(new RawNote(PadMapper.midiForSlot(s, 0, 60), s * 100L, 90));
        check("手碟谱仍被直读识别", PadMapper.looksLikeTablature(tab), "");

        PadMapper.setInstrument(Instruments.HAND_PAN_15);
        check("切换后天钿 spec 生效", PadMapper.spec() == diantian
                && PadMapper.slotCount() == 15 && PadMapper.instrumentId() == 1, "");
        check("同一音高在两套规则下落到不同键位",
                PadMapper.slotFor(60, 0, 60, true) != 0, "" + PadMapper.slotFor(60, 0, 60, true));
        check("天钿不做手碟谱直读判定", !PadMapper.looksLikeTablature(tab), "");
        check("天钿键位音高来自自己的音位表",
                PadMapper.midiForSlot(14, 0, 60) == 60 + diantian.semitone[14], "");
        check("首键是高音 1 (C5)", PadMapper.midiForSlot(0, 0, 60) == 72, "");
        check("低音 5 在第三行第三键", PadMapper.midiForSlot(12, 0, 60) == 55, "");
        check("天钿每个键位都有音高",
                PadMapper.slotFor(60, 0, 60, false) >= 0
                        && PadMapper.slotFor(60, 0, 60, false) < 15, "");
        boolean roundTrip = true;
        for (int s = 0; s < 15; s++) {
            if (PadMapper.slotFor(PadMapper.midiForSlot(s, 0, 60), 0, 60, true) != s) roundTrip = false;
        }
        check("15 键音高与键位逐一精确往返", roundTrip, "");
        check("固定音高不随调性/音区参数移动",
                PadMapper.slotFor(72, 7, 48, true) == PadMapper.slotFor(72, 0, 60, true)
                        && PadMapper.midiForSlot(0, 7, 48) == 72, "");
        List<RawNote> anySong = new ArrayList<RawNote>();
        anySong.add(new RawNote(60, 0, 200));
        check("固定音高乐器不做音区搜索",
                PadMapper.tonicFor(anySong, 0) == 60 && PadMapper.tonicFor(anySong, 7) == 60, "");

        // JianpuParser takes the rule object; octave marks are a per-instrument decision.
        List<RawNote> plain = JianpuParser.parse("1 2 3", 60, handpan);
        List<RawNote> marked = JianpuParser.parse("1' 2'", 60, handpan);
        check("手碟简谱忽略八度记号",
                plain.size() == 3 && marked.size() == 2
                        && plain.get(0).midi == marked.get(0).midi, "");
        List<RawNote> shifted = JianpuParser.parse("1'", 60, diantian);
        check("天钿简谱八度记号生效",
                shifted.size() == 1 && shifted.get(0).midi == plain.get(0).midi + 12, "");
        List<RawNote> low = JianpuParser.parse("5,", 60, diantian);
        check("天钿简谱高音点/低音点落在实际键位",
                PadMapper.slotFor(shifted.get(0).midi, 0, 60, true) == 0
                        && low.size() == 1
                        && PadMapper.slotFor(low.get(0).midi, 0, 60, true) == 12, "");

        // Chord cap follows the active rule table too.
        List<RawNote> chord = new ArrayList<RawNote>();
        int[] pitches = {60, 64, 67, 72, 76, 79, 84, 88, 91};
        for (int i = 0; i < pitches.length; i++) chord.add(new RawNote(pitches[i], 0, 200));
        List<TapPlanner.Hit> capped = TapPlanner.plan(chord, 0, 60, true, 1.0f, 9);
        check("和弦上限按当前规则裁剪",
                capped.size() == 1 && capped.get(0).voices() <= diantian.maxChord,
                "" + (capped.isEmpty() ? -1 : capped.get(0).voices()));

        PadMapper.setInstrument(Instruments.HAND_PAN_9);
        check("切回手碟恢复原解析规则",
                PadMapper.spec() == handpan && PadMapper.looksLikeTablature(tab)
                        && PadMapper.slotFor(45, 0, 60, true) == 8, "");

        System.out.println("结果: PASS=" + pass + " FAIL=" + fail);
        if (fail > 0) System.exit(1);
    }
}
