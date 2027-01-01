package com.handpan.autoplay;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Remembers the songs that have been imported, so they can be re-opened without hunting for the
 * file again.
 *
 * <p>Entries are stored as a JSON array in SharedPreferences. The URI is kept alongside the display
 * name, key and size so the list is still informative when a file has since been moved (re-opening
 * then fails with a clear message instead of silently doing nothing).
 *
 * <p>Groups are entities of their own, stored as {@code [{name, instrument}]}: a group is anchored
 * to an instrument template, so choosing a group switches the whole parsing / pad-mapping chain in
 * one step. {@link #DEFAULT_GROUP} holds every song imported before groups existed and is anchored
 * to 手碟.
 *
 * <p>Re-opening only works while the URI grant is alive, which is why the picker requests a
 * persistable grant and {@code MainActivity} calls
 * {@code takePersistableUriPermission} - a plain {@code ACTION_OPEN_DOCUMENT} grant dies with the
 * activity, and every entry in this list would break on the next launch.
 */
public final class SongLibrary {

    /** One remembered import. */
    public static final class Entry {
        public final String uri;
        public final String name;
        public final String kind;
        public final String key;
        public final int hits;
        public final long seconds;
        public final long addedAt;
        public final String group;

        Entry(String uri, String name, String kind, String key, int hits, long seconds, long addedAt) {
            this(uri, name, kind, key, hits, seconds, addedAt, DEFAULT_GROUP);
        }

        Entry(String uri, String name, String kind, String key, int hits, long seconds,
              long addedAt, String group) {
            this.uri = uri;
            this.name = name;
            this.kind = kind;
            this.key = key;
            this.hits = hits;
            this.seconds = seconds;
            this.addedAt = addedAt;
            this.group = group == null ? "" : group;
        }

        Entry inGroup(String group) {
            return new Entry(uri, name, kind, key, hits, seconds, addedAt, group);
        }

        /** Detail line under the song name: format, key, size, and when it was imported. */
        public String subtitle() {
            StringBuilder sb = new StringBuilder();
            if (kind != null && kind.length() > 0) sb.append(kind).append(" · ");
            sb.append(key == null || key.length() == 0 ? "?" : key + "调");
            if (hits > 0) sb.append(" · ").append(hits).append(" 次点击");
            if (seconds > 0) sb.append(" · ").append(seconds).append(" 秒");
            if (addedAt > 0) {
                sb.append(" · ").append(new java.text.SimpleDateFormat("MM-dd HH:mm",
                        java.util.Locale.getDefault()).format(new java.util.Date(addedAt)));
            }
            return sb.toString();
        }
    }

    /** A named group and the instrument template it is anchored to. */
    public static final class Group {
        public final String name;
        public final int instrumentId;

        Group(String name, int instrumentId) {
            this.name = name;
            this.instrumentId = instrumentId;
        }
    }

    private static final String FILE = "handpan_prefs";
    private static final String KEY_LIB = "song_library";
    private static final String KEY_GROUPS = "song_groups";
    private static final String KEY_ORDER = "group_order_";
    private static final int MAX_ENTRIES = 50;

    /** Special group selection meaning "play everything", never a real group name. */
    public static final String GROUP_ALL = "*";
    /** Legacy bucket for songs with no group; old installs are migrated into DEFAULT_GROUP. */
    public static final String UNGROUPED = "";
    /** Built-in 手碟 group: where songs imported before groups existed (and new songs) belong. */
    public static final String DEFAULT_GROUP = "手碟";
    /** Old name of the built-in 手碟 group; still mapped on read so existing installs keep their songs. */
    static final String LEGACY_DEFAULT_GROUP = "默认分组";
    /** Built-in group for the 15-key instrument, anchored to it from the start. */
    public static final String DIANTIAN_GROUP = "天钿变声器";

    private SongLibrary() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** Most recently imported first. */
    public static List<Entry> list(Context c) {
        List<Entry> out = new ArrayList<Entry>();
        String raw = sp(c).getString(KEY_LIB, null);
        if (raw == null || raw.length() == 0) return out;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                if (o == null) continue;
                out.add(new Entry(o.optString("uri", ""), o.optString("name", ""),
                        o.optString("kind", ""), o.optString("key", ""), o.optInt("hits", 0),
                        o.optLong("seconds", 0), o.optLong("addedAt", 0),
                        storedGroup(o.optString("group", DEFAULT_GROUP))));
            }
        } catch (JSONException e) {
            // Corrupt store is not worth a crash: start over rather than lose the app.
            return new ArrayList<Entry>();
        }
        return out;
    }

    /** Adds or refreshes an entry, moving it to the top; a new song lands in DEFAULT_GROUP. */
    public static void add(Context c, String uri, String name, String kind, String key,
                           int hits, long seconds) {
        add(c, uri, name, kind, key, hits, seconds, null);
    }

    /**
     * Adds or refreshes an entry into the group chosen on the import dialog. {@code null} keeps the
     * group the song is already in (or DEFAULT_GROUP for a new song), used by legacy callers.
     */
    public static void add(Context c, String uri, String name, String kind, String key,
                           int hits, long seconds, String group) {
        if (uri == null || uri.length() == 0) return;
        List<Entry> entries = list(c);
        List<Entry> next = new ArrayList<Entry>();
        String wanted = group == null || group.length() == 0 || GROUP_ALL.equals(group)
                ? null : group;
        String chosen = wanted == null ? DEFAULT_GROUP : wanted;
        for (int i = 0; i < entries.size(); i++) {
            if (uri.equals(entries.get(i).uri)) {
                if (wanted == null) chosen = entries.get(i).group;
                break;
            }
        }
        next.add(new Entry(uri, name, kind, key, hits, seconds, System.currentTimeMillis(), chosen));
        for (int i = 0; i < entries.size() && next.size() < MAX_ENTRIES; i++) {
            if (!uri.equals(entries.get(i).uri)) next.add(entries.get(i));
        }
        save(c, next);
    }

    public static void remove(Context c, String uri) {
        List<Entry> entries = list(c);
        List<Entry> next = new ArrayList<Entry>();
        for (int i = 0; i < entries.size(); i++) {
            if (!entries.get(i).uri.equals(uri)) next.add(entries.get(i));
        }
        save(c, next);
    }

    /** Moves a song into an existing group. */
    public static void setGroup(Context c, String uri, String group) {
        List<Entry> entries = list(c);
        List<Entry> next = new ArrayList<Entry>();
        String normalized = group == null ? DEFAULT_GROUP : group.trim();
        if (normalized.length() == 0 || GROUP_ALL.equals(normalized)) normalized = DEFAULT_GROUP;
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            next.add(uri != null && uri.equals(e.uri) ? e.inGroup(normalized) : e);
        }
        save(c, next);
    }

    // ------------------------------------------------------------------ groups

    /**
     * All groups in creation order, with the default group first.
     *
     * <p>One-time migration for installs from before groups existed: creates DEFAULT_GROUP anchored
     * to 手碟, folds legacy group names into the list, and moves every ungrouped song into the
     * default group. This is what makes old users' existing songs anchored to 手碟.
     */
    public static List<Group> groupSpecs(Context c) {
        List<Group> gs = loadGroups(c);
        boolean groupsChanged = false;
        boolean songsMoved = false;
        List<Entry> entries = list(c);
        List<Entry> next = new ArrayList<Entry>();
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            String g = e.group;
            if (g == null || g.length() == 0) {
                next.add(e.inGroup(DEFAULT_GROUP));
                songsMoved = true;
            } else {
                next.add(e);
                if (!g.equals(GROUP_ALL) && indexOf(gs, g) < 0) {
                    gs.add(new Group(g, Instruments.HAND_PAN_9));
                    groupsChanged = true;
                }
            }
        }
        if (groupsChanged) saveGroups(c, gs);
        if (songsMoved) save(c, next);
        return gs;
    }

    public static List<String> groups(Context c) {
        List<Group> gs = groupSpecs(c);
        List<String> out = new ArrayList<String>();
        for (int i = 0; i < gs.size(); i++) out.add(gs.get(i).name);
        return out;
    }

    /** Instrument a group is anchored to; 全部曲目 / 未分组 fall back to 手碟. */
    public static int groupInstrument(Context c, String name) {
        if (name == null || name.length() == 0 || GROUP_ALL.equals(name)) {
            return Instruments.HAND_PAN_9;
        }
        List<Group> gs = groupSpecs(c);
        int at = indexOf(gs, name);
        return at < 0 ? Instruments.HAND_PAN_9 : gs.get(at).instrumentId;
    }

    public static String groupInstrumentName(Context c, String name) {
        return Instruments.names()[groupInstrument(c, name) == Instruments.HAND_PAN_15 ? 1 : 0];
    }

    /** Group-settings action: re-anchor a custom group. Built-in groups keep their fixed anchor. */
    public static void anchorGroupToInstrument(Context c, String name, int instrumentId) {
        if (name == null || name.length() == 0 || GROUP_ALL.equals(name)
                || isBuiltInGroup(name)) return;
        List<Group> gs = groupSpecs(c);
        int at = indexOf(gs, name);
        if (at < 0 || gs.get(at).instrumentId == instrumentId) return;
        gs.set(at, new Group(name, instrumentId));
        saveGroups(c, gs);
    }

    /** Creates a group anchored to the given instrument. Returns false for a duplicate/reserved name. */
    public static boolean addGroup(Context c, String name, int instrumentId) {
        String n = normalize(name);
        if (n == null || isReservedGroup(n)) return false;
        List<Group> gs = groupSpecs(c);
        if (indexOf(gs, n) >= 0) return false;
        gs.add(new Group(n, instrumentId));
        saveGroups(c, gs);
        return true;
    }

    public static boolean addGroup(Context c, String name) {
        // New groups start on 手碟; changing the anchor is an explicit ✎ group-settings action.
        return addGroup(c, name, Instruments.HAND_PAN_9);
    }

    /** Renames a group, its anchor and every song in it. */
    public static boolean renameGroup(Context c, String from, String to) {
        String n = normalize(to);
        if (n == null || isReservedGroup(n) || isBuiltInGroup(from)) return false;
        List<Group> gs = groupSpecs(c);
        int at = indexOf(gs, from);
        if (at < 0) return false;
        if (n.equals(from)) return true;
        if (indexOf(gs, n) >= 0) return false;
        gs.set(at, new Group(n, gs.get(at).instrumentId));
        saveGroups(c, gs);

        List<Entry> entries = list(c);
        List<Entry> next = new ArrayList<Entry>();
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            next.add(from.equals(e.group) ? e.inGroup(n) : e);
        }
        save(c, next);
        if (from.equals(AppPrefs.getActiveGroup(c))) AppPrefs.setActiveGroup(c, n);
        String order = sp(c).getString(KEY_ORDER + from, null);
        if (order != null) {
            sp(c).edit().putString(KEY_ORDER + n, order).remove(KEY_ORDER + from).apply();
        }
        return true;
    }

    /**
     * Deletes a group and every song in it, returning the removed URIs so the caller can drop their
     * snapshots and clear the session. Songs are deliberately NOT moved back into the default group:
     * a group owns its songs, and deleting it is a deletion, not a silent migration.
     */
    public static List<String> removeGroup(Context c, String name) {
        List<String> removed = new ArrayList<String>();
        if (name == null || name.length() == 0 || isBuiltInGroup(name)) return removed;
        List<Group> gs = groupSpecs(c);
        int at = indexOf(gs, name);
        if (at < 0) return removed;
        gs.remove(at);
        saveGroups(c, gs);
        List<Entry> entries = list(c);
        List<Entry> next = new ArrayList<Entry>();
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            if (name.equals(e.group)) removed.add(e.uri);
            else next.add(e);
        }
        save(c, next);
        if (name.equals(AppPrefs.getActiveGroup(c))) AppPrefs.setActiveGroup(c, DEFAULT_GROUP);
        sp(c).edit().remove(KEY_ORDER + name).apply();
        return removed;
    }

    /** Explicit play order of a group, as URIs. Empty means the import order (newest first). */
    public static List<String> groupOrder(Context c, String name) {
        List<String> out = new ArrayList<String>();
        if (name == null || name.length() == 0) return out;
        String raw = sp(c).getString(KEY_ORDER + name, null);
        if (raw == null && DEFAULT_GROUP.equals(name)) {
            raw = sp(c).getString(KEY_ORDER + LEGACY_DEFAULT_GROUP, null);
        }
        if (raw == null || raw.length() == 0) return out;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                String uri = array.optString(i, "");
                if (uri.length() > 0 && !out.contains(uri)) out.add(uri);
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    /** Saves the play order chosen in the group settings. */
    public static void setGroupOrder(Context c, String name, List<String> uris) {
        if (name == null || name.length() == 0) return;
        JSONArray array = new JSONArray();
        if (uris != null) {
            for (int i = 0; i < uris.size(); i++) array.put(uris.get(i));
        }
        SharedPreferences.Editor e = sp(c).edit().putString(KEY_ORDER + name, array.toString());
        if (DEFAULT_GROUP.equals(name)) e.remove(KEY_ORDER + LEGACY_DEFAULT_GROUP);
        e.apply();
    }

    /** Library restricted to the active group; {@code GROUP_ALL} or null keeps everything. */
    public static List<Entry> listInGroup(Context c, String active) {
        List<Entry> entries = list(c);
        if (active == null || GROUP_ALL.equals(active)) return entries;
        List<String> names = new ArrayList<String>();
        for (int i = 0; i < entries.size(); i++) names.add(entries.get(i).group);
        int[] indices = PlaylistNavigator.indicesInGroup(names, active);
        List<Entry> out = new ArrayList<Entry>();
        for (int i = 0; i < indices.length; i++) out.add(entries.get(indices[i]));
        return applyOrder(c, active, out);
    }

    /** One order for display and playback: saved order first, then any newly added songs. */
    private static List<Entry> applyOrder(Context c, String group, List<Entry> entries) {
        List<String> uris = new ArrayList<String>();
        for (int i = 0; i < entries.size(); i++) uris.add(entries.get(i).uri);
        int[] indices = PlaylistNavigator.applyOrder(uris, groupOrder(c, group));
        List<Entry> out = new ArrayList<Entry>();
        for (int i = 0; i < indices.length; i++) out.add(entries.get(indices[i]));
        return out;
    }

    /** Display name of a group selection for the UI. */
    public static String groupLabel(String group) {
        if (group == null || GROUP_ALL.equals(group)) return "全部曲目";
        if (group.length() == 0) return "未分组";
        return group;
    }

    /** Built-in groups have a fixed name and a fixed instrument; ✎ only reorders their songs. */
    public static boolean isBuiltInGroup(String name) {
        return DEFAULT_GROUP.equals(name) || DIANTIAN_GROUP.equals(name);
    }

    /** Names that must never become a custom group. */
    private static boolean isReservedGroup(String name) {
        return GROUP_ALL.equals(name) || LEGACY_DEFAULT_GROUP.equals(name) || isBuiltInGroup(name);
    }

    private static int indexOf(List<Group> gs, String name) {
        for (int i = 0; i < gs.size(); i++) {
            if (gs.get(i).name.equals(name)) return i;
        }
        return -1;
    }

    private static String normalize(String name) {
        if (name == null) return null;
        String n = name.trim();
        return n.length() == 0 ? null : n;
    }

    /** Old installs stored the built-in 手碟 group under 默认分组; map it on every read. */
    private static String storedGroup(String g) {
        if (g == null) return DEFAULT_GROUP;
        return LEGACY_DEFAULT_GROUP.equals(g) ? DEFAULT_GROUP : g;
    }

    /** Reads saved groups, migrating the old plain-string format and guaranteeing the default group. */
    private static List<Group> loadGroups(Context c) {
        List<Group> out = new ArrayList<Group>();
        String raw = sp(c).getString(KEY_GROUPS, null);
        boolean save = raw == null || raw.length() == 0;
        if (!save) {
            try {
                JSONArray array = new JSONArray(raw);
                for (int i = 0; i < array.length(); i++) {
                    Object item = array.opt(i);
                    String name = null;
                    int instrument = Instruments.HAND_PAN_9;
                    if (item instanceof JSONObject) {
                        JSONObject o = (JSONObject) item;
                        name = o.optString("name", "");
                        instrument = o.optInt("instrument", Instruments.HAND_PAN_9);
                    } else if (item instanceof String) {
                        name = (String) item;
                        save = true; // migrate old plain-string format
                    }
                    if (name == null || name.length() == 0 || name.equals(GROUP_ALL)) continue;
                    if (indexOf(out, name) < 0) out.add(new Group(name, instrument));
                }
            } catch (JSONException ignored) {
                save = true;
            }
        }
        // Old installs had a built-in group named 默认分组; drop it so 手碟 takes its place.
        int legacy = indexOf(out, LEGACY_DEFAULT_GROUP);
        if (legacy >= 0) {
            out.remove(legacy);
            save = true;
        }
        List<Group> before = new ArrayList<Group>(out);
        out = ensureBuiltIn(out, DEFAULT_GROUP, Instruments.HAND_PAN_9, 0);
        out = ensureBuiltIn(out, DIANTIAN_GROUP, Instruments.HAND_PAN_15, 1);
        if (!sameGroups(before, out)) save = true;
        if (save) saveGroups(c, out);
        return out;
    }

    private static boolean sameGroups(List<Group> a, List<Group> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (a.get(i) != b.get(i)) return false;
        }
        return true;
    }

    /** Guarantees a built-in group exists at the given position with its fixed anchor. */
    private static List<Group> ensureBuiltIn(List<Group> out, String name, int instrument, int at) {
        int found = indexOf(out, name);
        if (found < 0) {
            out.add(Math.min(at, out.size()), new Group(name, instrument));
        } else if (out.get(found).instrumentId != instrument) {
            out.set(found, new Group(name, instrument));
        } else {
            return out;
        }
        return out;
    }

    private static void saveGroups(Context c, List<Group> names) {
        JSONArray array = new JSONArray();
        for (int i = 0; i < names.size(); i++) {
            JSONObject o = new JSONObject();
            try {
                o.put("name", names.get(i).name);
                o.put("instrument", names.get(i).instrumentId);
            } catch (JSONException ignored) {
            }
            array.put(o);
        }
        sp(c).edit().putString(KEY_GROUPS, array.toString()).apply();
    }

    public static void clear(Context c) {
        sp(c).edit().remove(KEY_LIB).apply();
        List<String> groups = groups(c);
        SharedPreferences.Editor e = sp(c).edit();
        for (int i = 0; i < groups.size(); i++) e.remove(KEY_ORDER + groups.get(i));
        e.remove(KEY_ORDER + LEGACY_DEFAULT_GROUP);
        e.apply();
        List<Group> gs = new ArrayList<Group>();
        gs.add(new Group(DEFAULT_GROUP, Instruments.HAND_PAN_9));
        gs.add(new Group(DIANTIAN_GROUP, Instruments.HAND_PAN_15));
        saveGroups(c, gs);
        AppPrefs.setActiveGroup(c, DEFAULT_GROUP);
    }

    /** Finds a remembered key for a URI, or null. Used to restore the user's own key choice. */
    public static String keyFor(Context c, Uri uri) {
        if (uri == null) return null;
        String s = uri.toString();
        List<Entry> entries = list(c);
        for (int i = 0; i < entries.size(); i++) {
            if (s.equals(entries.get(i).uri)) return entries.get(i).key;
        }
        return null;
    }

    private static void save(Context c, List<Entry> entries) {
        JSONArray array = new JSONArray();
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            JSONObject o = new JSONObject();
            try {
                o.put("uri", e.uri);
                o.put("name", e.name);
                o.put("kind", e.kind);
                o.put("key", e.key);
                o.put("hits", e.hits);
                o.put("seconds", e.seconds);
                o.put("addedAt", e.addedAt);
                o.put("group", e.group);
            } catch (JSONException ignored) {
            }
            array.put(o);
        }
        sp(c).edit().putString(KEY_LIB, array.toString()).apply();
    }
}
