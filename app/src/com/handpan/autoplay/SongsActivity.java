package com.handpan.autoplay;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Songs screen: import a file, parse or save it, and pick from everything imported before.
 *
 * <p>Selecting a song loads it into {@link Session} and finishes, returning to the play screen. That
 * keeps this screen free of playback concerns and the play screen free of file handling.
 *
 * <p>Loading prefers a saved snapshot over parsing: that is the entire point of 【手动保存】, and it is
 * also what makes sequence and random playback practical, since switching songs happens while the
 * user is already inside the game.
 */
public class SongsActivity extends Activity {

    private static final int REQ_PICK = 2001;

    /** The play screen looks at this to decide whether to auto-start when we come back. */
    public static final String EXTRA_AUTO_PLAY = "auto_play";

    private TextView tvStatus;
    private TextView tvLibraryTitle;
    private TextView tvLibraryEmpty;
    private LinearLayout listSongs;

    /** Group confirmed in the import dialog; applied when the parsed song is remembered. */
    private String importGroup = SongLibrary.DEFAULT_GROUP;
    /** Only one row may show its delete button; the list closes it on any outside interaction. */
    private SwipeRow openedRow;
    /** Groups the user expanded; survives list rebuilds so an import/delete does not collapse them. */
    private final Set<String> expandedGroups = new HashSet<String>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppPrefs.restoreInstrument(this);
        setContentView(R.layout.activity_songs);
        setTitle("曲目库");

        if (findViewById(R.id.btn_back) != null) {
            findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    finish();
                }
            });
        }

        tvStatus = (TextView) findViewById(R.id.tv_status);
        tvLibraryTitle = (TextView) findViewById(R.id.tv_library_title);
        tvLibraryEmpty = (TextView) findViewById(R.id.tv_library_empty);
        listSongs = (LinearLayout) findViewById(R.id.list_songs);
        importGroup = AppPrefs.getImportGroup(this);

        findViewById(R.id.btn_pick).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickFile();
            }
        });
        findViewById(R.id.btn_url).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askForLink();
            }
        });
        findViewById(R.id.btn_new_group).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askNewGroup(null);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshLibrary();
    }

    @Override
    protected void onPause() {
        closeOpenedRow();
        super.onPause();
    }

    /** Any press outside the revealed delete button dismisses it (scroll, another row, a group). */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN && openedRow != null) {
            View button = openedRow.deleteButton();
            int[] where = new int[2];
            button.getLocationOnScreen(where);
            float x = ev.getRawX();
            float y = ev.getRawY();
            boolean onDelete = button.getVisibility() == View.VISIBLE
                    && x >= where[0] && x <= where[0] + button.getWidth()
                    && y >= where[1] && y <= where[1] + button.getHeight();
            if (!onDelete) closeOpenedRow();
        }
        return super.dispatchTouchEvent(ev);
    }

    private void closeOpenedRow() {
        if (openedRow == null) return;
        SwipeRow row = openedRow;
        openedRow = null;
        row.setOpened(false);
    }

    private Uri sessionUri() {
        String uri = Session.uri();
        return uri == null ? null : Uri.parse(uri);
    }

    // ------------------------------------------------------------------ import and parse

    /**
     * Fetching a song and importing it are separate steps. This small dialog sits between them:
     * pick a group (last choice pre-selected), then confirm before anything is parsed or stored.
     */
    private void showImportConfirm(final Uri uri) {
        final String name = SongLoader.displayName(this, uri);
        final List<String> groups = SongLibrary.groups(this);
        String[] labels = new String[groups.size()];
        for (int i = 0; i < groups.size(); i++) {
            labels[i] = groups.get(i) + "（" + SongLibrary.groupInstrumentName(this, groups.get(i))
                    + " · " + SongLibrary.listInGroup(this, groups.get(i)).size() + " 首）";
        }
        int checked = groups.indexOf(AppPrefs.getImportGroup(this));
        if (checked < 0) checked = Math.max(0, groups.indexOf(SongLibrary.DEFAULT_GROUP));
        final int[] chosen = {checked};
        status("已获取「" + name + "」，选好分组后点【确认导入】。");
        new AlertDialog.Builder(this)
                .setTitle("确认导入：" + name)
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        chosen[0] = which;
                    }
                })
                .setPositiveButton("确认导入", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (chosen[0] < 0 || chosen[0] >= groups.size()) return;
                        String group = groups.get(chosen[0]);
                        importGroup = group;
                        AppPrefs.setImportGroup(SongsActivity.this, group);
                        AppPrefs.setActiveGroup(SongsActivity.this, group);
                        int instrument = SongLibrary.groupInstrument(SongsActivity.this, group);
                        if (instrument != AppPrefs.getInstrumentId(SongsActivity.this)) {
                            AppPrefs.setInstrumentId(SongsActivity.this, instrument);
                        }
                        status("已选分组「" + group + "」，乐器「"
                                + SongLibrary.groupInstrumentName(SongsActivity.this, group)
                                + "」，开始导入…");
                        parse(uri, true);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "audio/*", "audio/midi", "audio/x-midi", "application/octet-stream", "text/plain"});
        // Persistable grant: entries in this list must stay readable after a restart.
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_PICK);
        } catch (RuntimeException e) {
            status("打不开文件选择器：" + e.getMessage());
        }
    }

    /**
     * Imports from a pasted link instead of a file picker.
     *
     * <p>Score sites share <em>pages</em>, not files, and a phone browser makes downloading a MIDI
     * needlessly awkward - so the link is the natural unit of sharing here. The box pre-fills from
     * the clipboard when the clipboard already holds a link the app understands, which is the
     * common case: copy in the browser, switch back, tap 导入.
     */
    private void askForLink() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("https://…");
        input.setSingleLine(false);
        int pad = Ui.dp(this, 16);
        input.setPadding(pad, Ui.dp(this, 12), pad, 0);

        String clip = clipboardText();
        if (clip != null && ScoreLink.resolve(clip) != null) input.setText(clip);

        new AlertDialog.Builder(this)
                .setTitle("从链接导入")
                .setMessage("粘贴曲谱页面的分享链接，或直接指向 mid / midi / wav / mp3 / txt 的链接。")
                .setView(input)
                .setPositiveButton("获取", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        importFromLink(input.getText().toString());
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void importFromLink(String link) {
        if (link == null || link.trim().length() == 0) {
            status("先把链接粘进来。");
            return;
        }
        status("正在下载 " + link.trim() + " …");
        UrlImporter.fetch(this, link, new UrlImporter.Callback() {
            @Override
            public void onReady(Uri uri, String name) {
                showImportConfirm(uri);
            }

            @Override
            public void onError(String message) {
                status("导入失败：" + message);
            }
        });
    }

    /** Best effort: Android 10+ may refuse a clipboard read, which only costs a pre-filled box. */
    private String clipboardText() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return null;
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return null;
            CharSequence text = clip.getItemAt(0).coerceToText(this);
            return text == null ? null : text.toString();
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // Provider offered no persistable grant; the entry still works this session.
        }
        showImportConfirm(uri);
    }

    /**
     * @param autoDetect true for a freshly picked file (detect the key); false when re-parsing on
     *                   request, where the user's own key choice must be preserved.
     */
    private void parse(final Uri uri, final boolean autoDetect) {
        status("正在解析 " + SongLoader.displayName(this, uri) + " …");
        Loader.load(this, uri, new Loader.Callback() {
            @Override
            public void onLoaded(Uri loaded, SongLoader.Song song) {
                // Same entry point as the play screen's 自动解析, so the two can never disagree.
                // This used to be an inline copy that fed the key detector the melody line only,
                // which detects the wrong key whenever the melody omits fa and ti.
                if (autoDetect) AutoDetect.apply(SongsActivity.this, song.notes);
                Session.set(loaded.toString(), song);
                remember(loaded, song);
                refreshLibrary();
                        status("解析完成：" + song.notes.size() + " 个音符，"
                        + (song.lengthMs / 1000) + " 秒。已选为当前曲目，返回即可演奏。");
            }

            @Override
            public void onError(Uri failed, Throwable error) {
                status("解析失败：" + SongLoader.displayName(SongsActivity.this, failed)
                        + " —— " + Loader.describe(error));
            }
        });
    }

    private void remember(Uri uri, SongLoader.Song song) {
        int root = AppPrefs.getRootPitchClass(this);
        List<RawNote> mono = SongLoader.monophonic(song.notes);
        int tonic = PadMapper.tonicFor(mono, root);
        int hits = TapPlanner.plan(song.notes, root, tonic, AppPrefs.getUseZeroPad(this), 1.0f,
                AppPrefs.getChordLimit(this)).size();
        SongLibrary.add(this, uri.toString(), SongLoader.displayName(this, uri), song.kind,
                AppPrefs.getKey(this), hits, song.lengthMs / 1000, importGroup);
    }


    // ------------------------------------------------------------------ list

    /** Rebuilds the song list grouped by the user's custom group names. */
    private void refreshLibrary() {
        closeOpenedRow();
        listSongs.removeAllViews();
        final List<SongLibrary.Entry> entries = SongLibrary.list(this);
        tvLibraryEmpty.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
        tvLibraryTitle.setText(entries.isEmpty()
                ? "已导入曲目"
                : "已导入曲目（" + entries.size() + "）　点组名展开 · 左滑删除");

        // Legacy ungrouped songs are migrated into 手碟; keep the bucket only if any remain.
        if (countIn(entries, SongLibrary.UNGROUPED) > 0) {
            addGroupSection("未分组", SongLibrary.UNGROUPED);
        }
        List<String> groups = SongLibrary.groups(this);
        for (int i = 0; i < groups.size(); i++) {
            addGroupSection(groups.get(i), groups.get(i));
        }
    }

    /** Adds one collapsible section and its rows. */
    private void addGroupSection(final String title, final String group) {
        // Same ordered source as playback: display numbering == 组内循环 / 随机 / 悬浮条换歌.
        List<SongLibrary.Entry> members = SongLibrary.listInGroup(this, group);
        final int count = members.size();
        final LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.setMargins(0, Ui.dp(this, 8), 0, 0);
        section.setLayoutParams(sp);

        final LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        final boolean expanded = expandedGroups.contains(group);
        rows.setVisibility(expanded ? View.VISIBLE : View.GONE);
        final TextView header = new TextView(this);
        header.setText(groupHeaderText(title, group, count, expanded));
        header.setTextSize(15f);
        header.setTypeface(null, Typeface.BOLD);
        header.setTextColor(0xFF102A43);
        header.setPadding(Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 6));
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        View.OnClickListener collapse = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean show = rows.getVisibility() != View.VISIBLE;
                rows.setVisibility(show ? View.VISIBLE : View.GONE);
                if (show) expandedGroups.add(group);
                else expandedGroups.remove(group);
                header.setText(groupHeaderText(title, group, count, show));
            }
        };
        header.setOnClickListener(collapse);

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        // Same 12dp rounded white card as song rows and every button: one visual language.
        headerRow.setBackgroundResource(R.drawable.button_primary);
        headerRow.setOnClickListener(collapse);
        headerRow.addView(header, headerLp);
        if (!group.isEmpty()) {
            TextView edit = new TextView(this);
            edit.setText("✎");
            edit.setTextSize(16f);
            edit.setTextColor(0xFF1565C0);
            edit.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
            edit.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    editGroup(group);
                }
            });
            headerRow.addView(edit);
        }
        section.addView(headerRow);

        for (int i = 0; i < members.size(); i++) {
            rows.addView(buildSongRow(members.get(i), i + 1));
        }
        section.addView(rows);
        listSongs.addView(section);
    }

    /** Collapsed by default (▸), expanded on tap (▾); both states show the same count and anchor. */
    private String groupHeaderText(String title, String group, int count, boolean expanded) {
        return (expanded ? "▾ " : "▸ ") + title + "（" + count + "）· "
                + SongLibrary.groupInstrumentName(this, group);
    }

    private int countIn(List<SongLibrary.Entry> entries, String group) {
        int n = 0;
        for (int i = 0; i < entries.size(); i++) {
            if (group.equals(entries.get(i).group == null ? "" : entries.get(i).group)) n++;
        }
        return n;
    }

    /** One swipable row with a delete action. */
    private SwipeRow buildSongRow(final SongLibrary.Entry entry, final int order) {
        final boolean current = entry.uri.equals(Session.uri());
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundResource(R.drawable.row_song);
        int pad = Ui.dp(this, 14);
        content.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText(order + ". " + (current ? "▶ " : "")
                + (entry.name == null || entry.name.length() == 0 ? "(未命名)" : entry.name));
        title.setTextSize(16f);
        title.setTextColor(current ? 0xFF1565C0 : 0xFF102A43);
        title.setTypeface(null, Typeface.BOLD);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.MIDDLE);

        TextView meta = new TextView(this);
        meta.setText(entry.subtitle() + (SongCache.has(this, entry.uri) ? " · 已存档" : ""));
        meta.setTextSize(12.5f);
        meta.setTextColor(0xFF6B7C93);
        meta.setPadding(0, Ui.dp(this, 5), 0, Ui.dp(this, 2));

        content.addView(title);
        content.addView(meta);

        TextView groupTag = new TextView(this);
        groupTag.setText("分组：" + (entry.group == null || entry.group.length() == 0 ? "未分组" : entry.group)
                + "　点此移动");
        groupTag.setTextSize(12.5f);
        groupTag.setTextColor(0xFF1565C0);
        groupTag.setPadding(0, Ui.dp(this, 2), 0, 0);
        groupTag.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chooseGroup(entry);
            }
        });
        content.addView(groupTag);


        Button delete = new Button(this);
        delete.setText("删除");
        delete.setTextSize(14f);
        delete.setTextColor(0xFFC62828);
        delete.setBackgroundResource(R.drawable.button_danger);
        delete.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
        delete.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeOpenedRow();
                SongLibrary.remove(SongsActivity.this, entry.uri);
                SongCache.remove(SongsActivity.this, entry.uri);
                if (entry.uri.equals(Session.uri())) Session.clear();
                refreshLibrary();
                status("已从列表移除（含存档）：" + entry.name);
            }
        });

        final SwipeRow row = new SwipeRow(this, content, delete);
        row.setClipChildren(true);
        row.setOnOpenListener(new SwipeRow.OnOpenListener() {
            @Override
            public void onOpenChanged(SwipeRow changed, boolean open) {
                if (open) {
                    if (openedRow != null && openedRow != changed) openedRow.setOpened(false);
                    openedRow = changed;
                } else if (openedRow == changed) {
                    openedRow = null;
                }
            }
        });
        row.content().setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (row.isOpened()) {
                    row.setOpened(false);
                } else {
                    select(entry);
                }
            }
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 0, Ui.dp(this, 8));
        row.setLayoutParams(params);
        return row;
    }

    /** Moves a song into an existing group, or creates one and moves it in. */
    private void chooseGroup(final SongLibrary.Entry entry) {
        final List<String> values = new ArrayList<String>();
        final List<String> labels = new ArrayList<String>();
        List<String> groups = SongLibrary.groups(this);
        for (int i = 0; i < groups.size(); i++) {
            values.add(groups.get(i));
            labels.add(groups.get(i) + "（" + SongLibrary.groupInstrumentName(this, groups.get(i)) + "）");
        }
        values.add(null); // the "create a new group" row, distinguished by null
        labels.add("＋ 新建分组并放入");
        new AlertDialog.Builder(this)
                .setTitle("把「" + entry.name + "」放进分组")
                .setItems(labels.toArray(new CharSequence[0]), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (values.get(which) == null) {
                            askNewGroup(entry);
                            return;
                        }
                        SongLibrary.setGroup(SongsActivity.this, entry.uri, values.get(which));
                        refreshLibrary();
                        status("已移到「" + SongLibrary.groupLabel(values.get(which)) + "」。");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** Creates a group first; when an entry is given, the song is moved into the new group. */
    private void askNewGroup(final SongLibrary.Entry entry) {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("新分组名称");
        int pad = Ui.dp(this, 16);
        input.setPadding(pad, Ui.dp(this, 12), pad, Ui.dp(this, 12));
        new AlertDialog.Builder(this)
                .setTitle("新建分组")
                .setMessage("先建分组，再把曲目移进去。")
                .setView(input)
                .setPositiveButton("创建", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String name = input.getText().toString().trim();
                        if (!SongLibrary.addGroup(SongsActivity.this, name)) {
                            status("分组没建成：名称为空、重复或不可用。");
                            return;
                        }
                        if (entry != null) {
                            SongLibrary.setGroup(SongsActivity.this, entry.uri, name);
                            status("已新建分组「" + name + "」，并把「" + entry.name + "」放进去。");
                        } else {
                            status("已新建分组「" + name + "」，点曲目下的「分组」可把歌移进去。");
                        }
                        refreshLibrary();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** The group-settings entry in the library: anchor instrument, rename, delete. */
    private void editGroup(final String group) {
        if (SongLibrary.isBuiltInGroup(group)) {
            // Built-in groups cannot be renamed / deleted / re-anchored, but CAN be reordered.
            reorderGroup(group);
            return;
        }
        final String instrument = SongLibrary.groupInstrumentName(this, group);
        String[] actions = {
                "调整组内播放顺序",
                "切换绑定乐器（当前：" + instrument + "）",
                "改名",
                "删除分组",
        };
        new AlertDialog.Builder(this)
                .setTitle("分组设置：「" + group + "」")
                .setItems(actions, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            reorderGroup(group);
                        } else if (which == 1) {
                            chooseGroupInstrument(group);
                        } else if (which == 2) {
                            askRenameGroup(group);
                        } else {
                            confirmRemoveGroup(group);
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** Small window to reorder a group's songs; the same order drives display and playback. */
    private void reorderGroup(final String group) {
        List<SongLibrary.Entry> entries = SongLibrary.listInGroup(this, group);
        if (entries.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("组内播放顺序：「" + group + "」")
                    .setMessage("这个分组还没有曲目，先导入几首再调整顺序。")
                    .setPositiveButton("知道了", null)
                    .show();
            return;
        }
        final List<String> uris = new ArrayList<String>();
        final List<String> names = new ArrayList<String>();
        for (int i = 0; i < entries.size(); i++) {
            uris.add(entries.get(i).uri);
            String name = entries.get(i).name;
            names.add(name == null || name.length() == 0 ? "(未命名)" : name);
        }
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 8);
        box.setPadding(pad, pad, pad, pad);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(box);
        renderOrderRows(box, names, uris, scroll);

        new AlertDialog.Builder(this)
                .setTitle("组内播放顺序：「" + group + "」")
                .setMessage((SongLibrary.isBuiltInGroup(group)
                        ? "内置分组固定绑定「" + SongLibrary.groupInstrumentName(this, group)
                                + "」，不能改名、删除或改绑定。\n"
                        : "")
                        + "点 ↑ / ↓ 移动曲目；这个顺序也是列表显示和组内循环的顺序。")
                .setView(scroll)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        SongLibrary.setGroupOrder(SongsActivity.this, group, uris);
                        expandedGroups.add(group); // show the order the user just saved
                        refreshLibrary();
                        status("已保存「" + group + "」的播放顺序，共 " + uris.size() + " 首。");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void renderOrderRows(final LinearLayout box, final List<String> names,
                                 final List<String> uris,
                                 final android.widget.ScrollView scroll) {
        final int scrollY = scroll.getScrollY();
        box.removeAllViews();
        for (int i = 0; i < names.size(); i++) {
            final int at = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setBackgroundResource(R.drawable.row_song);
            int pad = Ui.dp(this, 12);
            row.setPadding(pad, pad, pad, pad);

            TextView label = new TextView(this);
            label.setText((i + 1) + ". " + names.get(i));
            label.setTextSize(15f);
            label.setTextColor(0xFF102A43);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            row.addView(label, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView up = new TextView(this);
            up.setText("↑");
            up.setTextSize(17f);
            up.setTextColor(0xFF1565C0);
            up.setPadding(pad, Ui.dp(this, 4), pad, Ui.dp(this, 4));
            if (i == 0) up.setVisibility(View.INVISIBLE);
            up.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (at <= 0) return;
                    java.util.Collections.swap(uris, at - 1, at);
                    java.util.Collections.swap(names, at - 1, at);
                    renderOrderRows(box, names, uris, scroll);
                }
            });
            row.addView(up);

            TextView down = new TextView(this);
            down.setText("↓");
            down.setTextSize(17f);
            down.setTextColor(0xFF1565C0);
            down.setPadding(pad, Ui.dp(this, 4), pad, Ui.dp(this, 4));
            if (i == names.size() - 1) down.setVisibility(View.INVISIBLE);
            down.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (at >= uris.size() - 1) return;
                    java.util.Collections.swap(uris, at, at + 1);
                    java.util.Collections.swap(names, at, at + 1);
                    renderOrderRows(box, names, uris, scroll);
                }
            });
            row.addView(down);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, 0, Ui.dp(this, 6));
            box.addView(row, lp);
        }
        // Rebuilding rows must not jump back to the top of a long group.
        scroll.post(new Runnable() {
            @Override
            public void run() {
                scroll.scrollTo(0, scrollY);
            }
        });
    }

    /** Second confirmation: deleting a group also deletes its songs and their snapshots. */
    private void confirmRemoveGroup(final String group) {
        final int count = SongLibrary.listInGroup(this, group).size();
        new AlertDialog.Builder(this)
                .setTitle("确认删除分组")
                .setMessage("将删除分组「" + group + "」及组内 " + count
                        + " 首曲目（含存档），不可恢复。\n曲目不会移回「手碟」分组。")
                .setPositiveButton("确认删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        List<String> removed = SongLibrary.removeGroup(SongsActivity.this, group);
                        expandedGroups.remove(group);
                        for (int i = 0; i < removed.size(); i++) {
                            String uri = removed.get(i);
                            SongCache.remove(SongsActivity.this, uri);
                            if (uri.equals(Session.uri())) Session.clear();
                        }
                        refreshLibrary();
                        status("已删除分组「" + group + "」及组内 " + removed.size()
                                + " 首曲目。");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** Anchors a group to an instrument, and switches to it when this group is active. */
    private void chooseGroupInstrument(final String group) {
        final String[] names = Instruments.names();
        new AlertDialog.Builder(this)
                .setTitle("「" + group + "」绑定哪个乐器")
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        int id = which == 1 ? Instruments.HAND_PAN_15 : Instruments.HAND_PAN_9;
                        SongLibrary.anchorGroupToInstrument(SongsActivity.this, group, id);
                        boolean active = group.equals(AppPrefs.getActiveGroup(SongsActivity.this));
                        if (active) AppPrefs.setInstrumentId(SongsActivity.this, id);
                        refreshLibrary();
                        status("分组「" + group + "」已绑定「" + names[which] + "」"
                                + (active ? "，当前乐器也已同步切换。" : "。"));
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void askRenameGroup(final String from) {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(from);
        int pad = Ui.dp(this, 16);
        input.setPadding(pad, Ui.dp(this, 12), pad, Ui.dp(this, 12));
        new AlertDialog.Builder(this)
                .setTitle("修改分组名称")
                .setView(input)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String to = input.getText().toString().trim();
                        if (!SongLibrary.renameGroup(SongsActivity.this, from, to)) {
                            status("没改成：名称为空、重复或不可用。");
                            return;
                        }
                        if (expandedGroups.remove(from)) expandedGroups.add(to);
                        refreshLibrary();
                        status("分组已改名为「" + to + "」，组内曲目已同步。");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** Loads a remembered song, preferring its snapshot so nothing is parsed again. */
    private void select(SongLibrary.Entry entry) {
        SongOpener.open(this, entry, new SongOpener.Callback() {
            @Override
            public void onStatus(String message) {
                status(message);
                if (message.startsWith("已从存档载入")) {
                    Toast.makeText(getApplicationContext(), message, Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onOpened(SongLibrary.Entry opened) {
                finish();
            }

            @Override
            public void onError(String message) {
                status(message);
            }
        });
    }

    private void status(String message) {
        tvStatus.setText(message);
    }
}
