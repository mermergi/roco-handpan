package com.handpan.autoplay;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Covers the saved group play order used by both the library display and playback. */
public class TestGroupOrder {
    static int pass = 0, fail = 0;

    static void check(String name, int[] got, int... want) {
        boolean ok = Arrays.equals(got, want);
        if (ok) { pass++; System.out.println("  [PASS] " + name); }
        else { fail++; System.out.println("  [FAIL] " + name + " -> " + Arrays.toString(got)); }
    }

    private static List<String> list(String... values) {
        return new ArrayList<String>(Arrays.asList(values));
    }

    public static void main(String[] args) {
        List<String> uris = list("a", "b", "c", "d");

        check("没有保存顺序时保持导入顺序", PlaylistNavigator.applyOrder(uris, null), 0, 1, 2, 3);
        check("空顺序等同未排序", PlaylistNavigator.applyOrder(uris, new ArrayList<String>()), 0, 1, 2, 3);
        check("完全逆序", PlaylistNavigator.applyOrder(uris, list("d", "c", "b", "a")), 3, 2, 1, 0);
        check("只排前两首其余保持原序", PlaylistNavigator.applyOrder(uris, list("c", "a")), 2, 0, 1, 3);
        check("新导入曲目排在已排序曲目之后",
                PlaylistNavigator.applyOrder(uris, list("b", "a", "c")), 1, 0, 2, 3);
        check("顺序里的失效 URI 被跳过",
                PlaylistNavigator.applyOrder(uris, list("gone", "b", "a")), 1, 0, 2, 3);
        check("重复 URI 不会重复曲目",
                PlaylistNavigator.applyOrder(uris, list("b", "b", "a")), 1, 0, 2, 3);
        check("顺序含 null 不崩",
                PlaylistNavigator.applyOrder(uris, Arrays.asList("c", null, "a")), 2, 0, 1, 3);
        check("空分组得到空结果",
                PlaylistNavigator.applyOrder(new ArrayList<String>(), list("a")));
        check("空曲目列表也能处理",
                PlaylistNavigator.applyOrder(null, list("a")));
        check("只有一个曲目时顺序就是它自己",
                PlaylistNavigator.applyOrder(list("a"), list("z", "a")), 0);
        check("结果是完整排列不丢歌",
                PlaylistNavigator.applyOrder(uris, list("d", "x", "c", "b", "a")), 3, 2, 1, 0);

        System.out.println("结果: PASS=" + pass + " FAIL=" + fail);
        if (fail > 0) System.exit(1);
    }
}
