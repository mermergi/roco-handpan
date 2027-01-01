package com.handpan.autoplay;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Covers the group-scoped playlist arithmetic used by 组内循环 / 组内随机 and the floating bar. */
public class TestGroupPlaylist {
    static int pass = 0, fail = 0;

    static void check(String name, boolean ok, String detail) {
        if (ok) { pass++; System.out.println("  [PASS] " + name); }
        else { fail++; System.out.println("  [FAIL] " + name + " -> " + detail); }
    }

    private static List<String> groups() {
        return new ArrayList<String>(Arrays.asList("", "A", "B", "A", ""));
    }

    public static void main(String[] args) {
        List<String> g = groups();

        check("全部曲目不裁剪",
                Arrays.equals(PlaylistNavigator.indicesInGroup(g, "*"), new int[]{0, 1, 2, 3, 4}),
                Arrays.toString(PlaylistNavigator.indicesInGroup(g, "*")));
        check("null 等同全部曲目",
                Arrays.equals(PlaylistNavigator.indicesInGroup(g, null), new int[]{0, 1, 2, 3, 4}), "");
        check("未分组只取空组名",
                Arrays.equals(PlaylistNavigator.indicesInGroup(g, ""), new int[]{0, 4}),
                Arrays.toString(PlaylistNavigator.indicesInGroup(g, "")));
        check("自定义组只取自己的曲目且保序",
                Arrays.equals(PlaylistNavigator.indicesInGroup(g, "A"), new int[]{1, 3}),
                Arrays.toString(PlaylistNavigator.indicesInGroup(g, "A")));
        check("单曲分组只有一个位置",
                Arrays.equals(PlaylistNavigator.indicesInGroup(g, "B"), new int[]{2}), "");
        check("不存在的分组得到空列表",
                PlaylistNavigator.indicesInGroup(g, "X").length == 0, "");
        check("空库得到空列表",
                PlaylistNavigator.indicesInGroup(new ArrayList<String>(), "A").length == 0, "");
        check("null 组名按未分组处理",
                Arrays.equals(PlaylistNavigator.indicesInGroup(
                        new ArrayList<String>(Arrays.asList((String) null, "A")), ""),
                        new int[]{0}), "");

        // Wrap-around happens on the filtered list, so the last song of a group returns to its first.
        int[] a = PlaylistNavigator.indicesInGroup(g, "A");
        check("组内循环向后越界回组首", PlaylistNavigator.step(a.length - 1, 1, a.length) == 0, "");
        check("组内循环向前越界回组尾", PlaylistNavigator.step(0, -1, a.length) == a.length - 1, "");
        check("当前曲目不在组内时从组首开始", PlaylistNavigator.step(-1, 1, a.length) == 0, "");
        check("组内随机不会选到自己", PlaylistNavigator.randomOther(0, a.length, 0) == 1, "");
        check("只有一个曲目的分组无法随机换歌", PlaylistNavigator.randomOther(0, 1, 0) == -1, "");
        check("空分组没有下一步", PlaylistNavigator.step(0, 1, 0) == -1, "");

        System.out.println("结果: PASS=" + pass + " FAIL=" + fail);
        if (fail > 0) System.exit(1);
    }
}
