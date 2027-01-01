package com.handpan.autoplay;

/**
 * Covers the instrument template layer: the default stays the 9-pad layout, the 15-pad template
 * exposes 15 addressable slots, and switching back restores the original mapping exactly.
 */
public class TestInstruments {
    static int pass = 0, fail = 0;

    static void check(String name, boolean ok, String detail) {
        if (ok) { pass++; System.out.println("  [PASS] " + name); }
        else { fail++; System.out.println("  [FAIL] " + name + " -> " + detail); }
    }

    public static void main(String[] args) {
        PadMapper.setInstrument(Instruments.HAND_PAN_9);
        check("默认是 9 键模板", PadMapper.slotCount() == 9 && PadMapper.instrumentId() == 0, "");
        check("9 键默认音位仍可精确往返",
                PadMapper.slotFor(PadMapper.midiForSlot(8, 0, 60), 0, 60, true) == 8, "");

        PadMapper.setInstrument(Instruments.HAND_PAN_15);
        check("15 键模板有 15 个槽位", PadMapper.slotCount() == 15, "");
        check("15 键每个槽位都有标签和短标签",
                PadMapper.LABEL.length == 15 && PadMapper.SHORT.length == 15, "");
        check("15 键模板能映射到 15 个槽位",
                PadMapper.slotFor(60, 0, 60, true) >= 0 && PadMapper.slotFor(60, 0, 60, true) < 15, "");
        check("15 键模板首尾标签有效",
                !"?".equals(PadMapper.labelOf(0)) && !"?".equals(PadMapper.labelOf(14)), "");

        PadMapper.setInstrument(Instruments.HAND_PAN_9);
        check("切回 9 键模板恢复原槽位数", PadMapper.slotCount() == 9 && PadMapper.instrumentId() == 0, "");
        check("切回后原音位仍不变",
                PadMapper.slotFor(45, 0, 60, true) == 8 && PadMapper.shortOf(0).equals("①"), "");

        System.out.println("结果: PASS=" + pass + " FAIL=" + fail);
        if (fail > 0) System.exit(1);
    }
}
