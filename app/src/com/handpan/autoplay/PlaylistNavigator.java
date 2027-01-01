package com.handpan.autoplay;

import java.util.List;
import java.util.ArrayList;

/**
 * Works out which song comes next when stepping through the library.
 *
 * <p>Pure index arithmetic, split out so it can be tested: wraparound in both directions, an unknown
 * current song, and a stale index are all easy to get subtly wrong, and the old inline version had no
 * coverage at all.
 */
public final class PlaylistNavigator {

    private PlaylistNavigator() {}

    /** @return position of {@code uri} in {@code uris}, or -1 when it is not there. */
    public static int indexOf(List<String> uris, String uri) {
        if (uris == null || uri == null) return -1;
        for (int i = 0; i < uris.size(); i++) {
            if (uri.equals(uris.get(i))) return i;
        }
        return -1;
    }

    /**
     * Steps {@code delta} places from {@code index}, wrapping around in both directions.
     *
     * @param index current position, or -1 when unknown
     * @return a valid index, or -1 when the list is empty
     */
    public static int step(int index, int delta, int size) {
        if (size <= 0) return -1;
        if (index < 0 || index >= size) {
            // The current song is not in the list (deleted, or replaced). "Next" then means the
            // first entry and "previous" the last, rather than stepping past the first one.
            return delta >= 0 ? 0 : size - 1;
        }
        return Math.floorMod(index + delta, size);
    }

    /**
     * Picks a random position other than {@code index}.
     *
     * @return the chosen index, or -1 when there is nothing else to choose
     */
    public static int randomOther(int index, int size, int randomInt) {
        if (size <= 1) return -1;
        int pick = Math.floorMod(randomInt, size);
        if (pick == index) pick = (pick + 1) % size;
        return pick;
    }

    /**
     * Positions of the songs belonging to the active group, in library order.
     *
     * <p>Pure so the "loop inside the group" boundary is testable without a Context: the caller
     * passes each entry's group name, and {@code "*"} means the whole library. An empty string is
     * the 未分组 bucket, not "all songs".
     *
     * @return indices into {@code groups}; empty when no song belongs to the active group
     */
    public static int[] indicesInGroup(List<String> groups, String active) {
        List<Integer> picked = new ArrayList<Integer>();
        if (groups == null) return new int[0];
        boolean all = active == null || "*".equals(active);
        String wanted = active == null ? "" : active;
        for (int i = 0; i < groups.size(); i++) {
            String g = groups.get(i) == null ? "" : groups.get(i);
            if (all || wanted.equals(g)) picked.add(i);
        }
        int[] out = new int[picked.size()];
        for (int i = 0; i < out.length; i++) out[i] = picked.get(i);
        return out;
    }

    /**
     * Reindexes a group's songs to their saved play order, so display, 组内循环, 组内随机 and the
     * floating bar all read the same sequence.
     *
     * <p>URIs named in {@code order} come first in that order; stale or duplicate order entries are
     * ignored, and songs not mentioned yet (new imports) follow in their original import order.
     *
     * @param uris URI of each entry, in library order
     * @param order saved URI order; null or empty means keep library order
     * @return a permutation of {@code 0..uris.size()-1}
     */
    public static int[] applyOrder(List<String> uris, List<String> order) {
        int n = uris == null ? 0 : uris.size();
        int[] out = new int[n];
        boolean[] used = new boolean[n];
        int k = 0;
        if (order != null) {
            for (int o = 0; o < order.size(); o++) {
                String want = order.get(o);
                if (want == null) continue;
                for (int i = 0; i < n; i++) {
                    if (!used[i] && want.equals(uris.get(i))) {
                        out[k++] = i;
                        used[i] = true;
                        break;
                    }
                }
            }
        }
        for (int i = 0; i < n; i++) {
            if (!used[i]) out[k++] = i;
        }
        return out;
    }
}
