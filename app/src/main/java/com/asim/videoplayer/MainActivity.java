package com.asim.videoplayer;

import android.Manifest;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The video library: folders or one list, search, sort, and file actions. */
public class MainActivity extends AppCompatActivity {
    private static final String READ = Build.VERSION.SDK_INT >= 33
            ? Manifest.permission.READ_MEDIA_VIDEO : Manifest.permission.READ_EXTERNAL_STORAGE;

    /** The real app, also in a test version of it. */
    static final String APP_LINK = "https://play.google.com/store/apps/details?id=com.asim.novexplayer";

    private static final int MANY = 500; // Android fails on very long lists

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private Store store;
    private Thumbs thumbs;
    private RowAdapter adapter;
    private List<Video> found = Collections.emptyList(), all = found; // all = found without the hidden folders
    private boolean loaded;
    private boolean dirty = true;
    private boolean started, askedByButton;
    private Long openFolder; // null = not inside a folder
    private String openFolderName = "";
    private Runnable afterWriteAllowed;
    private int access = -1; // what the last load was allowed to see
    private final Set<Uri> selected = new LinkedHashSet<>(); // not empty = choosing several videos
    private boolean sending; // choosing what to send to another phone: folders can still be opened
    private GridLayoutManager columns;
    private Map<String, List<String>> playlists;
    private final Map<Long, Map<String, Integer>> inPlaylists = new LinkedHashMap<>(); // folder number: video and its place
    private Parcelable folderListPlace; // where the folder list was before one was opened

    private RecyclerView list;
    private EditText search;
    private TextView title, emptyText;
    private View tabs, foldersTab, videosTab, empty, allowBtn, upBtn, lastBtn, searchBtn, sortBtn, menuBtn, allBtn, shareBtn, deleteBtn, moreBtn, bottom, sendBtn, receiveBtn;
    private ImageButton viewBtn;
    private Panel panel;

    private ActivityResultLauncher<String[]> picker, permission;
    private ActivityResultLauncher<Uri> folderPicker;
    private ActivityResultLauncher<String[]> novexPicker;
    private AlertDialog lostDialog;
    private ActivityResultLauncher<IntentSenderRequest> writer;

    private final Runnable reload = this::load;
    private final Runnable cameIn = () -> {
        dirty = true;
        if (started) load(); // or else onStart does
    };
    private final ContentObserver observer = new ContentObserver(handler) {
        @Override public void onChange(boolean self) {
            dirty = true;
            if (!started) return; // onStart loads
            // MediaStore reports a copy or download many times a second: wait until it calms down.
            handler.removeCallbacks(reload);
            handler.postDelayed(reload, 700);
        }
    };
    private final OnBackPressedCallback back = new OnBackPressedCallback(false) {
        @Override public void handleOnBackPressed() { goUp(); }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        store = new Store(this);
        readPlaylists();
        thumbs = new Thumbs(this);
        list = findViewById(R.id.list);
        list.setItemAnimator(null); // it faded the old folder out and left the screen empty before the new one came
        search = findViewById(R.id.search);
        title = findViewById(R.id.title);
        empty = findViewById(R.id.empty);
        emptyText = findViewById(R.id.emptyText);
        allowBtn = findViewById(R.id.allowBtn);
        upBtn = findViewById(R.id.upBtn);
        lastBtn = findViewById(R.id.lastBtn);
        viewBtn = findViewById(R.id.viewBtn);

        View root = findViewById(R.id.root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, in) -> {
            Insets i = in.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        adapter = new RowAdapter(thumbs, new RowAdapter.Clicks() {
            @Override public void open(Row row) { openRow(row); }
            @Override public void menu(Row row) {
                if (row.isFolder()) folderMenu(row.video);
                else videoMenu(row.video);
            }
            @Override public void hold(Row row) {
                if (sending) {
                    openRow(row);
                    return;
                }
                if (!row.isFolder() && row.video.folderId == Library.NOVEX) { // cannot be chosen together with others: most actions are different
                    if (selected.isEmpty()) videoMenu(row.video);
                } else if (!row.isFolder()) toggle(row.video.uri);
                else if (!Library.madeUp(row.video.folderId) || Library.isPlaylist(row.video.folderId)) folderMenu(row.video);
            }
        });
        columns = new GridLayoutManager(this, 1);
        list.setLayoutManager(columns);
        list.setHasFixedSize(true);
        applyGrid();

        picker = registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri != null) play(uri, Collections.emptyList());
        });
        novexPicker = registerForActivityResult(new ActivityResultContracts.OpenMultipleDocuments() {
            @NonNull @Override public Intent createIntent(@NonNull Context c, @NonNull String[] types) { // begins in the phone itself, not with the last used files
                return super.createIntent(c, types).putExtra(Intent.EXTRA_LOCAL_ONLY, true).putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:"));
            }
        }, uris -> {
            if (uris.isEmpty()) return;
            io.execute(() -> {
                int n = new Novex(this).add(uris);
                handler.post(() -> {
                    toast(n == 0 ? "This is not a Novex-only video" : n == 1 ? "The video is in \"Novex videos\"" : n + " videos are in \"Novex videos\"");
                    load();
                });
            });
        });
        folderPicker = registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), uri -> {
            if (uri == null) return;
            if (Novex.allow(this, uri)) findNovex();
            else toast("This folder cannot be used");
        });
        permission = registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), r -> {
            if (allowed()) {
                dirty = true;
                load();
            } else if (askedByButton && !shouldShowRequestPermissionRationale(READ)) {
                // Android no longer shows the question: only the settings page can turn it on.
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
            }
        });
        writer = registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), r -> {
            Runnable next = afterWriteAllowed;
            afterWriteAllowed = null;
            if (r.getResultCode() == RESULT_OK && next != null) next.run();
        });

        findViewById(R.id.pickBtn).setOnClickListener(v -> pick());
        allowBtn.setOnClickListener(v -> {
            askedByButton = true;
            askPermission();
        });
        searchBtn = findViewById(R.id.searchBtn);
        sortBtn = findViewById(R.id.sortBtn);
        menuBtn = findViewById(R.id.menuBtn);
        allBtn = findViewById(R.id.allBtn);
        shareBtn = findViewById(R.id.shareBtn);
        deleteBtn = findViewById(R.id.deleteBtn);
        moreBtn = findViewById(R.id.moreBtn);
        moreBtn.setOnClickListener(v -> selectionMenu());
        allBtn.setOnClickListener(v -> {
            List<Video> shown = visible();
            if (!sending) shown.removeIf(x -> x.folderId == Library.NOVEX);
            boolean every = true;
            for (Video x : shown) every &= selected.contains(x.uri);
            if (every) selected.clear();
            else for (Video x : shown) selected.add(x.uri);
            show(false);
        });
        shareBtn.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT < 29) {
                share(new ArrayList<>(selected));
                return;
            }
            List<Runnable> acts = new ArrayList<>();
            acts.add(() -> share(new ArrayList<>(selected)));
            acts.add(() -> {
                sendNearby(chosen());
            });
            choose("Share", Arrays.asList("With another app", SEND), acts);
        });
        deleteBtn.setOnClickListener(v -> delete(new ArrayList<>(selected)));
        searchBtn.setOnClickListener(v -> toggleSearch());
        viewBtn.setOnClickListener(v -> {
            store.set("grid", !store.is("grid", false));
            applyGrid();
        });
        tabs = findViewById(R.id.tabs);
        foldersTab = findViewById(R.id.foldersTab);
        videosTab = findViewById(R.id.videosTab);
        foldersTab.setOnClickListener(v -> asFolders(true));
        videosTab.setOnClickListener(v -> asFolders(false));
        bottom = findViewById(R.id.bottom);
        sendBtn = findViewById(R.id.sendBtn);
        receiveBtn = findViewById(R.id.receiveBtn);
        if (Build.VERSION.SDK_INT >= 29) {
            sendBtn.setOnClickListener(v -> {
                if (sending) sendNearby(chosen());
                else if (all.isEmpty()) toast("There are no videos to send");
                else {
                    sending = true;
                    show(false);
                }
            });
            receiveBtn.setOnClickListener(v -> startActivity(new Intent(this, ReceiveActivity.class)));
        }
        sortBtn.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Sort by")
                .setSingleChoiceItems(Library.SORTS, store.prefs.getInt("sort", 0), (d, i) -> {
                    store.prefs.edit().putInt("sort", i).apply();
                    d.dismiss();
                    show(true);
                }).show());
        menuBtn.setOnClickListener(v -> menu());
        upBtn.setOnClickListener(v -> goUp());
        lastBtn.setOnClickListener(v -> playLast());
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) { show(true); }
        });
        getOnBackPressedDispatcher().addCallback(this, back);
        Novex.changed = cameIn;
        getContentResolver().registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer);
        if (state != null && state.containsKey("folder")) {
            openFolder = state.getLong("folder");
            openFolderName = state.getString("folderName", "");
        }
        if (!allowed() && state == null) askPermission();
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        if (Build.VERSION.SDK_INT >= 29) {
            Sealer.listener = sealing;
            if (Sealer.busy()) showWork(); // this screen was made anew meanwhile
            Copier.listener = copies;
            if (Copier.busy()) showCopying();
        }
        // may have been changed in the player or in the settings
        adapter.hideTimes(store.hideTimes());
        applyGrid();
        withoutHidden();
        if (dirty || !loaded || access != access()) load(); // the permission may have been changed in the settings
        else show(false); // refresh the watched bars after coming back from the player
        Novex.look(this);
    }

    @Override protected void onResume() {
        super.onResume();
        thumbs.pause(false);
    }

    @Override protected void onPause() {
        super.onPause();
        thumbs.pause(true);
    }

    @Override protected void onStop() {
        super.onStop();
        started = false;
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (openFolder == null) return;
        out.putLong("folder", openFolder);
        out.putString("folderName", openFolderName);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (panel != null) panel.dismiss();
        if (Novex.changed == cameIn) Novex.changed = null;
        if (Build.VERSION.SDK_INT >= 29 && Sealer.listener == sealing) Sealer.listener = null;
        if (Build.VERSION.SDK_INT >= 29 && Copier.listener == copies) Copier.listener = null;
        if (working != null) working.dismiss();
        if (copying != null) copying.dismiss();
        if (lostDialog != null) lostDialog.dismiss();
        getContentResolver().unregisterContentObserver(observer);
        handler.removeCallbacksAndMessages(null);
        io.shutdownNow();
        thumbs.close();
    }

    private boolean has(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    private boolean partial() {
        return Build.VERSION.SDK_INT >= 34 && !has(READ) && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
    }

    private boolean allowed() { return has(READ) || partial(); }

    private int access() { return has(READ) ? 2 : partial() ? 1 : 0; }

    private void askPermission() {
        permission.launch(Build.VERSION.SDK_INT >= 34
                ? new String[] {READ, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED} : new String[] {READ});
    }

    /** Big pictures side by side, or one line for each video. */
    private void applyGrid() {
        boolean on = store.prefs.getBoolean("grid", false);
        thumbs.setBig(on);
        viewBtn.setImageResource(on ? R.drawable.ic_list : R.drawable.ic_grid);
        columns.setSpanCount(on ? Math.max(2, getResources().getConfiguration().screenWidthDp / 180) : 1);
        if (on == adapter.grid && list.getAdapter() != null) return;
        adapter.grid = on;
        list.setAdapter(adapter); // makes the lines anew
    }

    @Override public void onConfigurationChanged(@NonNull Configuration c) {
        super.onConfigurationChanged(c);
        applyGrid(); // turned: more or fewer fit
        if (panel != null && panel.isShowing()) panel.place();
    }

    private void withoutHidden() {
        Set<Long> hidden = store.hiddenFolders().keySet();
        all = new ArrayList<>(found);
        all.removeIf(v -> hidden.contains(v.folderId));
    }

    private boolean folders() { return store.prefs.getBoolean("folders", true); }

    private void asFolders(boolean on) {
        store.set("folders", on);
        folderListPlace = null;
        show(true);
    }

    private String query() {
        return search.getVisibility() == View.VISIBLE ? search.getText().toString().trim().toLowerCase(Locale.ROOT) : "";
    }

    private void load() {
        access = access();
        boolean ok = allowed();
        if (!ok) {
            found = all = Collections.emptyList();
            show(false);
        }
        dirty = false;
        thumbs.retryBroken();
        io.execute(() -> {
            List<Video> v = ok ? Library.load(getContentResolver()) : new ArrayList<>();
            Novex novex = new Novex(this);
            if (!novex.lost().isEmpty()) novex.find();
            List<String> lost = novex.lost();
            v.addAll(novex.list()); // our own files: they need no permission
            handler.post(() -> {
                if (!lost.isEmpty() && started) askWhere(lost);
                found = v;
                withoutHidden();
                if (!selected.isEmpty()) { // some may be deleted now
                    Set<Uri> there = new HashSet<>();
                    for (Video x : v) there.add(x.uri);
                    selected.retainAll(there);
                }
                loaded = true;
                show(false);
            });
        });
    }

    /** The videos of the current screen (folder, search), in the chosen order. */
    private List<Video> visible() {
        String q = query();
        List<Video> out = new ArrayList<>();
        for (Video v : all) {
            if (openFolder != null && !in(openFolder, v)) continue;
            if (!q.isEmpty() && !v.name.toLowerCase(Locale.ROOT).contains(q)) continue;
            out.add(v);
        }
        Map<String, Integer> list = openFolder == null ? null : inPlaylists.get(openFolder);
        if (list != null) out.sort((a, b) -> Integer.compare(list.get(a.uri.toString()), list.get(b.uri.toString())));
        else if (openFolder != null && openFolder == Library.UNFINISHED) out.sort((a, b) -> Long.compare(store.playedAt(b.uri), store.playedAt(a.uri)));
        else Library.sort(out, store.prefs.getInt("sort", 0));
        return out;
    }

    private boolean in(long folder, Video v) {
        if (Library.isPlaylist(folder)) return inPlaylists.containsKey(folder) && inPlaylists.get(folder).containsKey(v.uri.toString());
        return folder == Library.FAVOURITES ? store.favourite(v.uri.toString())
                : folder == Library.UNFINISHED ? store.resumeFrom(v.uri.toString()) > 0 : v.folderId == folder;
    }

    /** One of our own folders, on top of the real ones. */
    private void addMadeUp(List<Row> rows, long id, String name) {
        List<Video> in = new ArrayList<>();
        long bytes = 0;
        for (Video v : all) {
            if (!in(id, v)) continue;
            in.add(v);
            bytes += v.size;
        }
        if (id == Library.UNFINISHED) in.sort((a, b) -> Long.compare(store.playedAt(b.uri), store.playedAt(a.uri))); // the last one is the first picture
        if (!in.isEmpty()) rows.add(new Row(new Video(in.get(0).uri, name, id, name, 0, 0, 0, 0, 0), in, bytes, 0));
    }

    private void show(boolean toTop) {
        List<Video> videos = visible();
        if (openFolder != null && videos.isEmpty() && query().isEmpty() && loaded) { // its last video was deleted
            openFolder = null;
            videos = visible();
        }
        boolean asFolders = folders() && openFolder == null && query().isEmpty();
        List<Row> rows = new ArrayList<>(), own = new ArrayList<>();
        if (openFolder == null && query().isEmpty() && (selected.isEmpty() || sending)) {
            addMadeUp(own, Library.NOVEX, Novex.TITLE);
            if (store.is("unfinished", true)) addMadeUp(own, Library.UNFINISHED, "Continue watching");
            addMadeUp(own, Library.FAVOURITES, "Favorites");
            for (String name : playlists.keySet()) addMadeUp(own, Library.playlist(name), name);
        }
        if (asFolders) {
            Map<Long, List<Video>> groups = new LinkedHashMap<>();
            for (Video v : videos) groups.computeIfAbsent(v.folderId, k -> new ArrayList<>()).add(v);
            groups.remove(Library.NOVEX); // at the top
            for (List<Video> g : groups.values()) {
                long bytes = 0;
                int fresh = 0;
                for (Video v : g) {
                    bytes += v.size;
                    if (store.watched(v.uri) < 0 && store.history()) fresh++; // without a history every video would be new for ever
                }
                rows.add(new Row(g.get(0), g, bytes, fresh));
            }
            // The other orders already come out right: by the first video of each folder.
            int sort = store.prefs.getInt("sort", 0);
            if (sort == Library.BY_NAME) rows.sort((a, b) -> Util.compareNames(a.video.folder, b.video.folder));
            if (sort == Library.BY_SIZE) rows.sort((a, b) -> Long.compare(b.bytes, a.bytes));
        } else {
            for (Video v : videos) rows.add(new Row(v, 0, v.size, Math.max(store.history() ? -1 : 0, store.watched(v.uri)), 0, selected.contains(v.uri), sending || !selected.isEmpty(),
                    store.favourite(v.uri.toString())));
        }
        rows.addAll(0, own);
        Parcelable place = asFolders ? folderListPlace : null;
        if (asFolders) folderListPlace = null;
        if (toTop) adapter.submitList(null); // another list: at once, together with the title. Else the old one is compared with it first, in the background
        adapter.submitList(rows, place != null ? () -> list.getLayoutManager().onRestoreInstanceState(place)
                : toTop ? () -> list.scrollToPosition(0) : null);

        boolean selecting = sending || !selected.isEmpty();
        title.setText(sending && selected.isEmpty() ? "Choose videos to send" : selecting ? selected.size() + " selected"
                : openFolder == null ? "Novex Player" : openFolderName);
        upBtn.setVisibility(openFolder == null && !selecting ? View.GONE : View.VISIBLE);
        for (View v : new View[] {searchBtn, viewBtn, sortBtn, menuBtn}) v.setVisibility(selecting ? View.GONE : View.VISIBLE);
        if (openFolder != null && (openFolder == Library.UNFINISHED || Library.isPlaylist(openFolder))) sortBtn.setVisibility(View.GONE); // these have their own order
        allBtn.setVisibility(selecting && !(sending && asFolders) ? View.VISIBLE : View.GONE);
        moreBtn.setVisibility(selecting && !sending ? View.VISIBLE : View.GONE);
        shareBtn.setVisibility(selecting && !sending ? View.VISIBLE : View.GONE);
        deleteBtn.setVisibility(selecting && !sending && Build.VERSION.SDK_INT >= 30 ? View.VISIBLE : View.GONE);
        tabs.setVisibility(openFolder == null && (!selecting || sending) && query().isEmpty() && !videos.isEmpty() ? View.VISIBLE : View.GONE);
        foldersTab.setSelected(folders());
        videosTab.setSelected(!folders());
        adapter.showSizes(store.prefs.getInt("sort", 0) == Library.BY_SIZE);
        back.setEnabled(selecting || openFolder != null || search.getVisibility() == View.VISIBLE);
        boolean ok = allowed();
        empty.setVisibility(rows.isEmpty() && (loaded || !ok) ? View.VISIBLE : View.GONE);
        allowBtn.setVisibility(ok ? View.GONE : View.VISIBLE);
        emptyText.setText(!ok ? "Allow access to show the videos on this phone"
                : !query().isEmpty() ? "No video with this name"
                : found.isEmpty() ? "No videos found on this phone" : "All folders are hidden. Show them again in Settings > Library");
        lastBtn.setVisibility(selecting || last() == null ? View.GONE : View.VISIBLE);
        boolean nearby = Build.VERSION.SDK_INT >= 29;
        sendBtn.setVisibility(nearby ? View.VISIBLE : View.GONE);
        receiveBtn.setVisibility(nearby && !sending ? View.VISIBLE : View.GONE);
        int n = selected.size();
        ((TextView) findViewById(R.id.sendBtnText)).setText(!sending || n == 0 ? "Send" : n == 1 ? "Send 1 video" : "Send " + n + " videos");
        sendBtn.setSelected(sending);
        sendBtn.setEnabled(!sending || n > 0);
        sendBtn.setAlpha(sendBtn.isEnabled() ? 1 : 0.5f);
        bottom.setVisibility(sending || !selecting && search.getVisibility() != View.VISIBLE && (nearby || last() != null) ? View.VISIBLE : View.GONE);
        adapter.setSending(sending);
    }

    private void toggle(Uri uri) {
        if (!selected.remove(uri)) selected.add(uri);
        show(false);
    }

    private void goUp() {
        if (sending && openFolder != null) { // the chosen ones stay chosen, others may come from another folder
            openFolder = null;
            show(true);
        } else if (sending || !selected.isEmpty()) {
            sending = false;
            selected.clear();
            show(false);
        } else if (search.getVisibility() == View.VISIBLE) {
            toggleSearch();
        } else {
            openFolder = null;
            show(true);
        }
    }

    private void toggleSearch() {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (search.getVisibility() == View.VISIBLE) {
            search.setVisibility(View.GONE);
            search.setText("");
            imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
        } else {
            search.setVisibility(View.VISIBLE);
            search.requestFocus();
            imm.showSoftInput(search, 0);
        }
        show(true);
    }

    private void openRow(Row row) {
        if (!sending && !selected.isEmpty() && row.video.folderId == Library.NOVEX) return;
        if ((sending || !selected.isEmpty()) && !row.isFolder()) {
            toggle(row.video.uri);
        } else if (row.isFolder()) {
            folderListPlace = list.getLayoutManager().onSaveInstanceState();
            openFolder = row.video.folderId;
            if (openFolder == Library.NOVEX && !sending && !store.is("novexAsked", false)) {
                store.set("novexAsked", true);
                novexDialog("More Novex videos?", "Do you have other .novex files on this phone? Choose them or their folder once, and they appear here too.\n\nLater: 3-dot menu > Find Novex videos.");
            }
            openFolderName = row.video.folder;
            show(true);
        } else {
            // The unfinished ones are from everywhere: next goes on in the folder of the video.
            play(row.video.uri, openFolder != null && openFolder == Library.UNFINISHED ? folderOf(row.video) : visible());
        }
    }

    private void play(Uri uri, List<Video> queue) {
        play(uri, queue, openFolder != null && inPlaylists.containsKey(openFolder) && !queue.isEmpty());
    }

    private void play(Uri uri, List<Video> queue, boolean list) {
        Library.queue = queue;
        startActivity(new Intent(this, PlayerActivity.class).setAction(Intent.ACTION_VIEW).setData(uri)
                .putExtra(PlayerActivity.EXTRA_QUEUE, true).putExtra(PlayerActivity.EXTRA_LIST, list ? openFolderName : null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }

    private Video last() {
        String uri = store.prefs.getString("last", null);
        if (uri != null) for (Video v : all) if (v.uri.toString().equals(uri)) return v;
        return null;
    }

    private void playLast() {
        Video last = last();
        if (last == null) return;
        List<Video> seen = visible();
        boolean here = openFolder != null && inPlaylists.containsKey(openFolder) && seen.contains(last); // go on in the open playlist
        play(last.uri, here ? seen : folderOf(last), here);
    }

    private List<Video> folderOf(Video of) {
        List<Video> q = new ArrayList<>();
        for (Video v : all) if (v.folderId == of.folderId) q.add(v);
        Library.sort(q, store.prefs.getInt("sort", 0));
        return q;
    }

    private void pick() {
        try {
            picker.launch(new String[] {"video/*", "application/octet-stream"}); // the second one for Novex-only videos
        } catch (ActivityNotFoundException e) {
            toast("No file picker app on this phone");
        }
    }

    private void menu() {
        Panel p = panel = new Panel(this, "Novex Player", false);
        Options o = p.rows;
        o.section("Open");
        o.row(R.drawable.op_file, "Open file", null, this::pick);
        o.row(R.drawable.op_lock, "Find Novex videos", "Show .novex files from other places", null, this::novexFolders);
        o.row(R.drawable.op_link, "Network stream", "Play a video from a link", null, this::streams);
        if (Build.VERSION.SDK_INT >= 29) o.row(R.drawable.op_receive, "Receive from Novex nearby", "Videos from another phone, without internet", null, () -> startActivity(new Intent(this, ReceiveActivity.class)));
        o.section("View");
        o.toggle(R.drawable.op_timer, "Duration", "Video lengths, also in the player", !store.hideTimes(), on -> {
            store.setHideTimes(!on);
            adapter.hideTimes(!on);
        });
        o.section("More");
        if (Build.VERSION.SDK_INT >= 30) o.row(R.drawable.op_lock, "Private folder", "Videos behind a PIN", null, () -> startActivity(new Intent(this, PrivateActivity.class)));
        if (Build.VERSION.SDK_INT >= 30 && allowed()) o.row(R.drawable.op_delete, "Recycle bin", null, this::readBin);
        o.row(R.drawable.op_link, "Share the app", null, () -> send(new Intent(Intent.ACTION_SEND).setType("text/plain"), "Novex Player: " + APP_LINK));
        if (partial()) o.row(R.drawable.op_add, "Allow access to more videos", null, this::askPermission);
        else if (!allowed()) o.row(R.drawable.op_add, "Allow access to the videos on this phone", null, () -> {
            askedByButton = true;
            askPermission();
        });
        o.row(R.drawable.op_settings, "Settings", null, () -> startActivity(new Intent(this, SettingsActivity.class)));
        p.show();
    }

    private void novexFolders() {
        Panel p = panel = new Panel(this, "Find Novex videos", false);
        List<Uri> folders = Novex.folders(this);
        p.rows.row(R.drawable.op_file, "Choose files", "From anywhere on the phone", null, this::chooseNovex);
        p.rows.row(R.drawable.op_folder, "Choose a folder", "New .novex files there appear by themselves. Android does not allow the whole phone or all of Download, only folders inside", null, this::chooseFolder);
        if (!folders.isEmpty()) {
            p.rows.row(R.drawable.op_repeat, "Look again", null, this::findNovex);
            p.rows.section("Folders");
        }
        for (Uri f : folders) {
            p.rows.row(R.drawable.op_folder, Novex.folderName(f).replace("/", " / "), "Tap to remove", null, () -> new AlertDialog.Builder(this).setTitle("Remove this folder?")
                    .setMessage("Its videos are no longer shown in Novex Player. Nothing is deleted.").setPositiveButton("Remove", (d, w) -> {
                        Novex.forgetFolder(this, f);
                        load();
                    }).setNegativeButton("Cancel", null).show());
        }
        p.show();
    }

    private void chooseNovex() {
        try {
            novexPicker.launch(new String[] {"*/*"}); // not every phone calls a .novex file the same
        } catch (ActivityNotFoundException e) {
            toast("This phone has no app to choose files");
        }
    }

    private void chooseFolder() {
        try {
            folderPicker.launch(null);
        } catch (ActivityNotFoundException e) {
            toast("This phone has no app to choose a folder");
        }
    }

    /** Another app moved or deleted some. Where to, Android does not tell. Asked once for each. */
    private void askWhere(List<String> lost) {
        if (lostDialog != null && lostDialog.isShowing()) return;
        store.set("novexAsked", true);
        io.execute(() -> new Novex(this).dontAsk());
        String one = lost.get(0);
        lostDialog = novexDialog(lost.size() == 1 ? "Where is this video?" : "Where are these videos?", (lost.size() == 1 ? "\"" + one + "\" is" : "\"" + one + "\" and " + (lost.size() - 1) + " more are")
                + " not in the old place any more.\n\nMoved? Choose the file or its new folder, and it is back in Novex.\nDeleted? Then tap \"Not now\".");
    }

    private AlertDialog novexDialog(String heading, String text) {
        return new AlertDialog.Builder(this).setTitle(heading).setMessage(text).setPositiveButton("Choose file", (d, w) -> chooseNovex())
                .setNeutralButton("Choose folder", (d, w) -> chooseFolder()).setNegativeButton("Not now", null).show();
    }

    private void findNovex() {
        toast("Looking for Novex videos...");
        io.execute(() -> {
            int n = new Novex(this).find();
            handler.post(() -> {
                toast(n == 0 ? "No new Novex videos found" : n == 1 ? "1 Novex video found" : n + " Novex videos found");
                load();
            });
        });
    }

    private void choose(String heading, List<String> names, List<Runnable> acts) {
        new AlertDialog.Builder(this).setTitle(heading)
                .setItems(names.toArray(new String[0]), (d, i) -> acts.get(i).run()).show();
    }

    /** A one-line text question. */
    private void ask(String heading, String hint, String value, int type, java.util.function.Consumer<String> ok) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(type);
        e.setText(value);
        int p = (int) (20 * getResources().getDisplayMetrics().density);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(p, p / 2, p, 0);
        box.addView(e);
        new AlertDialog.Builder(this).setTitle(heading).setView(box)
                .setPositiveButton("OK", (d, w) -> ok.accept(e.getText().toString().trim()))
                .setNegativeButton("Cancel", null).show();
        e.requestFocus();
    }

    /** The links used before, or straight to the question when there are none. */
    private void streams() {
        String links = store.prefs.getString("stream", "");
        if (links.isEmpty()) {
            askStream();
            return;
        }
        List<String> names = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        names.add("+ New link");
        acts.add(this::askStream);
        for (String l : links.split("\n")) {
            names.add(l);
            acts.add(() -> openStream(l));
        }
        names.add("Clear the list of links");
        acts.add(() -> store.prefs.edit().remove("stream").apply());
        choose("Network stream", names, acts);
    }

    private void openStream(String link) {
        store.prefs.edit().putString("stream", Util.remember(store.prefs.getString("stream", ""), link)).apply();
        play(Uri.parse(link), Collections.emptyList());
    }

    private void askStream() {
        ask("Video link", "https://...", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, s -> {
                    int at = s.indexOf("://"); // phones like to write "Https"
                    if (at > 0) s = s.substring(0, at).toLowerCase(Locale.ROOT) + s.substring(at);
                    if (!s.startsWith("http://") && !s.startsWith("https://")) {
                        toast("The link must start with http:// or https://");
                        return;
                    }
                    openStream(s);
                });
    }

    // ---------------------------------------------------------------- playlists

    private void readPlaylists() {
        playlists = store.playlists();
        inPlaylists.clear();
        for (Map.Entry<String, List<String>> e : playlists.entrySet()) {
            Map<String, Integer> places = new HashMap<>();
            for (String uri : e.getValue()) places.put(uri, places.size());
            inPlaylists.put(Library.playlist(e.getKey()), places);
        }
    }

    private void savePlaylists() {
        store.setPlaylists(playlists);
        readPlaylists();
        show(false);
    }

    private void addToPlaylist(List<Uri> uris) {
        List<String> names = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        names.add("+ New playlist");
        acts.add(() -> askPlaylistName("New playlist", "", name -> addTo(name, uris)));
        for (String name : playlists.keySet()) {
            names.add(name);
            acts.add(() -> addTo(name, uris));
        }
        choose("Add to playlist", names, acts);
    }

    private void askPlaylistName(String heading, String old, java.util.function.Consumer<String> ok) {
        ask(heading, "Name", old, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, s -> {
            if (s.isEmpty()) toast("Please type a name");
            else ok.accept(s);
        });
    }

    void addTo(String name, List<Uri> uris) {
        List<String> list = playlists.computeIfAbsent(name, k -> new ArrayList<>());
        int before = list.size();
        for (Uri u : uris) if (!list.contains(u.toString())) list.add(u.toString());
        int added = list.size() - before;
        selected.clear();
        savePlaylists();
        toast(added == 0 ? "Already in \"" + name + "\"" : added + (added == 1 ? " video" : " videos") + " added to \"" + name + "\"");
    }

    private void renamePlaylist(String old) {
        askPlaylistName("Playlist name", old, name -> {
            if (name.equals(old)) return;
            if (playlists.containsKey(name)) {
                toast("A playlist with this name already exists");
                return;
            }
            Map<String, List<String>> all = new LinkedHashMap<>(); // the same order as before
            for (Map.Entry<String, List<String>> e : playlists.entrySet()) all.put(e.getKey().equals(old) ? name : e.getKey(), e.getValue());
            playlists = all;
            savePlaylists();
        });
    }

    /** One place up or down among the videos that are there: deleted and hidden ones stay in the list, but nobody sees them. */
    void move(String list, Video v, int by) {
        List<Video> seen = visible();
        int at = seen.size() - 1;
        while (at >= 0 && !seen.get(at).uri.equals(v.uri)) at--; // the library may have been read anew since the menu was opened
        int to = at + by;
        List<String> uris = playlists.get(list);
        if (uris == null || at < 0 || to < 0 || to >= seen.size()) return;
        String uri = v.uri.toString();
        int there = uris.indexOf(seen.get(to).uri.toString());
        uris.remove(uri);
        uris.add(there, uri);
        savePlaylists();
    }

    // ---------------------------------------------------------------- recycle bin

    @RequiresApi(30)
    private void readBin() {
        io.execute(() -> {
            List<Video> in = Library.trashed(getContentResolver());
            handler.post(() -> { if (!isFinishing()) showBin(in); });
        });
    }

    @RequiresApi(30)
    void showBin(List<Video> in) {
        if (in.isEmpty()) {
            toast("The recycle bin is empty");
            return;
        }
        String[] names = new String[in.size()];
        boolean[] on = new boolean[in.size()];
        long now = System.currentTimeMillis() / 1000;
        for (int i = 0; i < names.length; i++) {
            Video v = in.get(i);
            names[i] = v.name + "\n" + Util.size(v.size) + (v.date > now ? "  •  " + (v.date - now + 86_399) / 86_400 + " days left" : "");
        }
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Recycle bin").setMultiChoiceItems(names, on, (x, i, c) -> on[i] = c)
                .setPositiveButton("Restore", null).setNeutralButton("Delete forever", null).setNegativeButton("Close", null).show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> bin(d, in, on, false));
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> bin(d, in, on, true));
    }

    @RequiresApi(30)
    private void bin(AlertDialog d, List<Video> in, boolean[] on, boolean forEver) {
        List<Uri> uris = new ArrayList<>();
        for (int i = 0; i < on.length; i++) if (on[i]) uris.add(in.get(i).uri);
        if (uris.isEmpty()) {
            toast("Select a video first");
            return;
        }
        if (tooMany(uris)) return;
        d.dismiss();
        askWrite(forEver ? MediaStore.createDeleteRequest(getContentResolver(), uris)
                : MediaStore.createTrashRequest(getContentResolver(), uris, false), () -> toast(forEver ? "Deleted" : "Restored"));
    }

    private boolean tooMany(List<Uri> uris) {
        if (uris.size() <= MANY) return false;
        toast("No more than " + MANY + " at once");
        return true;
    }

    private void folderMenu(Video v) {
        if (Library.isPlaylist(v.folderId)) {
            List<String> names = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            names.add("Rename");
            acts.add(() -> renamePlaylist(v.folder));
            names.add("Delete playlist (the videos stay on the phone)");
            acts.add(() -> {
                playlists.remove(v.folder);
                savePlaylists();
            });
            choose(v.folder, names, acts);
            return;
        }
        Panel p = panel = new Panel(this, v.folder, false);
        String place = v.folderId == Library.NOVEX ? "All Novex-only videos, from different folders. Where a video is: see its Details" : Library.places.get(v.folderId);
        if (place != null) p.rows.row(R.drawable.op_info, v.folderId == Library.NOVEX ? "What is in here" : "Location", place.replace("/", " / "), null, () -> {});
        List<Video> in = new ArrayList<>(all);
        in.removeIf(x -> x.folderId != v.folderId);
        if (v.folderId == Library.NOVEX) p.rows.row(R.drawable.op_add, "Find more on this phone", "Show .novex files from other places", null, this::novexFolders);
        else copyAndMove(p.rows, in, "Copy all to another folder", "Move all to another folder");
        p.rows.row(R.drawable.op_hidden, "Hide this folder", "Only in this app. Nothing is deleted", null, () -> {
            store.hideFolder(v.folderId, v.folder);
            withoutHidden();
            show(false);
            toast("Hidden in this app only. Show it again in Settings > Library");
        });
        p.show();
    }

    void videoMenu(Video v) {
        boolean novex = v.folderId == Library.NOVEX, liked = store.favourite(v.uri.toString());
        Panel p = panel = new Panel(this, v.name, false);
        Options o = p.rows;
        o.section("Share");
        o.row(R.drawable.ic_share, "Share", "With WhatsApp or another app", null, () -> {
            if (novex) shareNovex(v);
            else share(new ArrayList<>(Collections.singletonList(v.uri)));
        });
        if (Build.VERSION.SDK_INT >= 29) {
            o.row(R.drawable.op_send, SEND, "Without internet, with a QR code", null, () -> sendNearby(Collections.singletonList(v)));
            if (!novex) o.row(R.drawable.op_lock, "Make a Novex-only copy", "Other players cannot open it", null, () -> askSeal(v));
        }
        o.section("Organize");
        o.row(R.drawable.op_star, liked ? "Remove from favorites" : "Add to favorites", null, () -> {
            store.setFavourite(v.uri.toString(), !liked);
            show(false);
        });
        String list = openFolder != null && inPlaylists.containsKey(openFolder) ? openFolderName : null;
        if (list != null) {
            List<Video> seen = visible();
            if (seen.indexOf(v) > 0) o.row(R.drawable.op_sort, "Move up in playlist", null, () -> move(list, v, -1));
            if (seen.indexOf(v) < seen.size() - 1) o.row(R.drawable.op_sort, "Move down in playlist", null, () -> move(list, v, 1));
            o.row(R.drawable.op_close, "Remove from this playlist", null, () -> {
                playlists.get(list).remove(v.uri.toString());
                if (playlists.get(list).isEmpty()) playlists.remove(list); // an empty one is not shown, so nobody could remove it
                savePlaylists();
            });
        }
        o.row(R.drawable.op_playlist, "Add to playlist", null, () -> addToPlaylist(Collections.singletonList(v.uri)));
        if (!novex) copyAndMove(o, Collections.singletonList(v), "Copy to folder", "Move to folder");
        if (!novex && Build.VERSION.SDK_INT >= 30) { // before Android 11 there is no system dialog that allows this safely
            o.row(R.drawable.op_privacy, "Move to private folder", "Behind a PIN", null, () -> makePrivate(new ArrayList<>(Collections.singletonList(v.uri))));
        }
        if (!novex) o.row(R.drawable.ic_all, "Select several", null, () -> toggle(v.uri));
        o.section("File");
        o.row(R.drawable.op_info, "Details", "Where the file is, length and size", null, () -> {
            if (novex) io.execute(() -> {
                String[] at = Novex.inside(v.uri) ? null : new Novex(this).where(v);
                handler.post(() -> details(v, at));
            });
            else details(v, new String[] {Library.places.getOrDefault(v.folderId, v.folder), v.name});
        });
        if (novex && Novex.inside(v.uri) && Build.VERSION.SDK_INT >= 29) o.row(R.drawable.op_move, "Move to Download", "So your file manager can see it", null, () -> bringOut(v));
        if (novex) {
            o.row(R.drawable.op_edit, "Rename", null, () -> ask("Rename", "New name", v.name, InputType.TYPE_CLASS_TEXT, s -> {
                if (!s.isEmpty()) novex(n -> n.rename(v, s));
            }));
            o.row(R.drawable.op_delete, "Delete", null, () -> new AlertDialog.Builder(this).setTitle("Delete \"" + v.name + "\"?")
                    .setMessage("This Novex-only video is deleted forever. The recycle bin does not get it.")
                    .setPositiveButton("Delete", (d, w) -> novex(n -> {
                        if (!n.delete(v)) handler.post(() -> toast("The video could not be deleted"));
                    })).setNegativeButton("Cancel", null).show());
        } else if (Build.VERSION.SDK_INT >= 30) {
            o.row(R.drawable.op_edit, "Rename", null, () -> rename(v));
            o.row(R.drawable.op_delete, "Delete", null, () -> delete(Collections.singletonList(v.uri)));
        }
        p.show();
    }

    /** "at": the folder and the name of the file, or null when it lies inside the app. */
    private void details(Video v, String[] at) {
        if (isDestroyed()) return;
        boolean out = at == null && Build.VERSION.SDK_INT >= 29;
        String where = at != null ? "Location: " + at[0].replace("/", " / ") + "\nFile: " + at[1]
                : "Location: inside Novex Player\nFile managers cannot see it there." + (out ? " Move it to Download to find it in your file manager." : "");
        if (at != null && v.folderId == Library.NOVEX) where += "\nIn a file manager, open this folder. The file is not listed under \"Videos\", because only Novex can play it.";
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(v.name).setMessage(where + "\n\nLength: " + Util.time(v.duration) + "\nSize: " + Util.size(v.size)
                + "\nResolution: " + v.width + " x " + v.height).setPositiveButton("OK", null);
        if (out) b.setNeutralButton("Move to Download", (d, w) -> bringOut(v));
        b.show();
    }

    @RequiresApi(29)
    private void bringOut(Video v) {
        if (Copier.busy() || Sealer.busy() || Saver.busy()) toast("Something else is being saved. Please wait");
        else copyTo(Collections.singletonList(v), Novex.FOLDER);
    }

    private List<Video> chosen() {
        List<Video> out = new ArrayList<>(all);
        out.removeIf(x -> !selected.contains(x.uri));
        return out;
    }

    private void selectionMenu() {
        Panel p = panel = new Panel(this, selected.size() + " selected", false);
        ArrayList<Uri> uris = new ArrayList<>(selected);
        copyAndMove(p.rows, chosen(), "Copy to folder", "Move to folder");
        p.rows.row(R.drawable.op_playlist, "Add to playlist", null, () -> addToPlaylist(uris));
        if (Build.VERSION.SDK_INT >= 30) p.rows.row(R.drawable.op_privacy, "Move to private folder", "Behind a PIN", null, () -> makePrivate(uris));
        p.show();
    }

    // ---------------------------------------------------------------- copy and move

    private AlertDialog copying;
    private final Copier.Listener copies = new Copier.Listener() {
        @Override public void progress(int percent) { if (copying != null) copying.setMessage(percent + "%"); }
        @Override public void over(String message) {
            if (copying != null) copying.dismiss();
            copying = null;
            readPlaylists(); // a Novex-only video has a new address now
            load();
        }
    };

    private void copyAndMove(Options o, List<Video> which, String copy, String move) {
        if (Build.VERSION.SDK_INT >= 29) o.row(R.drawable.op_copy, copy, null, () -> askFolder(which, true));
        if (Build.VERSION.SDK_INT >= 30) o.row(R.drawable.op_move, move, null, () -> askFolder(which, false));
    }

    /** Only the folders where Android lets an app put videos. */
    @RequiresApi(29)
    private void askFolder(List<Video> which, boolean copy) {
        if (which.isEmpty()) return;
        if (which.size() > MANY) {
            toast("No more than " + MANY + " at once");
            return;
        }
        if (copy && (Copier.busy() || Sealer.busy() || Saver.busy())) {
            toast("Something else is being saved. Please wait");
            return;
        }
        Set<Long> from = new HashSet<>();
        for (Video v : which) {
            from.add(v.folderId);
            String place = Library.places.get(v.folderId);
            if (!copy && place != null && place.startsWith("SD card")) {
                toast("Videos on the SD card can be copied, not moved");
                return;
            }
        }
        Map<Long, String> names = new HashMap<>();
        for (Video v : all) if (from.size() > 1 || !from.contains(v.folderId)) names.put(v.folderId, v.folder);
        List<Long> ids = new ArrayList<>(names.keySet());
        ids.removeIf(id -> Library.target(Library.places.get(id), copy) == null);
        ids.sort((a, b) -> Util.compareNames(names.get(a), names.get(b)));
        Panel p = panel = new Panel(this, copy ? "Copy to" : "Move to", false);
        java.util.function.Consumer<String> go = to -> {
            if (copy) copyTo(which, to);
            else moveTo(which, to);
        };
        p.rows.row(R.drawable.op_add, "New folder", "In Movies", null, () -> ask("New folder", "Name", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, s -> {
            String name = s.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replaceAll("^[. ]+|[. ]+$", ""); // a dot in front would hide it
            if (name.isEmpty() || name.length() > 60) toast("Please type a short name");
            else go.accept("Movies/" + name);
        }));
        for (long id : ids) {
            String place = Library.places.get(id);
            p.rows.row(R.drawable.op_folder, names.get(id), place.replace("/", " / "), null, () -> go.accept(Library.target(place, copy)));
        }
        p.show();
    }

    @RequiresApi(29)
    private void copyTo(List<Video> which, String folder) {
        Copier.start(this, which, folder);
        selected.clear();
        show(false);
        if (Copier.busy()) showCopying();
    }

    /** "Hide" only takes the window away: the copying goes on. */
    @RequiresApi(29)
    private void showCopying() {
        if (copying != null && copying.isShowing()) return;
        copying = new AlertDialog.Builder(this).setTitle("Copying").setMessage(Copier.percent() + "%")
                .setPositiveButton("Hide", null).setNegativeButton("Stop", (d, w) -> Copier.cancel()).setCancelable(false).show();
    }

    /** The files stay the same ones for Android, so favorites, playlists and places are kept. */
    private void moveTo(List<Video> which, String folder) {
        if (Build.VERSION.SDK_INT < 30) return;
        List<Uri> uris = new ArrayList<>();
        for (Video v : which) uris.add(v.uri);
        askWrite(MediaStore.createWriteRequest(getContentResolver(), uris), () -> {
            selected.clear();
            show(false);
            io.execute(() -> {
                ContentValues c = new ContentValues();
                c.put(MediaStore.Video.Media.RELATIVE_PATH, folder);
                int good = 0;
                for (Uri u : uris) {
                    try {
                        good += getContentResolver().update(u, c, null, null) > 0 ? 1 : 0;
                    } catch (RuntimeException e) {
                        // the others may still work
                    }
                }
                String text = (good == uris.size() ? good == 1 ? "1 video" : good + " videos" : good + " of " + uris.size()) + " moved to " + folder
                        + (good == uris.size() ? "" : ". Try to copy the others");
                handler.post(() -> {
                    toast(text);
                    load();
                });
            });
        });
    }

    private void share(ArrayList<Uri> uris) {
        if (tooMany(uris)) return;
        Intent i = uris.size() == 1 ? new Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.get(0))
                : new Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        startActivity(Intent.createChooser(i.setType("video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null));
    }

    // ---------------------------------------------------------------- Novex-only videos

    private AlertDialog working;
    private final Sealer.Listener sealing = new Sealer.Listener() {
        @Override public void progress(int percent) { if (working != null) working.setMessage(percent + "%"); }
        @Override public void over(Uri file, String name) {
            if (working != null) working.dismiss();
            working = null;
            if (file == null) return;
            load();
            sealed(file, name);
        }
    };

    /** Something with the files, and then the list anew. */
    private void novex(java.util.function.Consumer<Novex> work) {
        io.execute(() -> {
            work.accept(new Novex(this));
            handler.post(this::load);
        });
    }

    private static final String SEND = "Send to Novex on a phone nearby";

    @RequiresApi(29)
    private void sendNearby(List<Video> which) {
        if (which.isEmpty() || which.size() > MANY) {
            if (!which.isEmpty()) toast("No more than " + MANY + " at once");
            return;
        }
        SendActivity.videos = which;
        sending = false;
        selected.clear();
        show(false);
        startActivity(new Intent(this, SendActivity.class));
    }

    private void shareNovex(Video v) { shareNovex(new Novex(this).shared(v), v.name); }

    /** With the link: whoever gets the video needs the app. Some apps leave out the text next to a file, so there is also "Share the app" in the menu. */
    private void shareNovex(Uri file, String name) {
        send(new Intent(Intent.ACTION_SEND).setType("application/octet-stream").putExtra(Intent.EXTRA_STREAM, file).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                "\"" + name + "\" plays only in Novex Player. Get the app here: " + APP_LINK);
    }

    private void send(Intent i, String text) { startActivity(Intent.createChooser(i.putExtra(Intent.EXTRA_TEXT, text), null)); }

    @RequiresApi(29)
    void askSeal(Video v) {
        if (Sealer.busy()) {
            showWork(); // it was hidden
            return;
        }
        if (Saver.busy() || Copier.busy()) {
            toast("Something else is being saved. Please wait");
            return;
        }
        int p = (int) (20 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(p, p / 2, p, 0);
        SwitchCompat lock = new SwitchCompat(this);
        lock.setText("Protect with a password");
        lock.setPadding(0, p / 2, 0, p / 2);
        TextView what = new TextView(this);
        box.addView(what);
        box.addView(lock);
        EditText[] twice = {new EditText(this), new EditText(this)};
        for (int i = 0; i < 2; i++) {
            twice[i].setHint(i == 0 ? "Password" : "The same password again");
            twice[i].setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            twice[i].setVisibility(View.GONE);
            box.addView(twice[i]);
        }
        lock.setOnCheckedChangeListener((b, on) -> {
            for (EditText e : twice) e.setVisibility(on ? View.VISIBLE : View.GONE);
            what.setText(on ? "Only Novex Player can play the copy, and only with this password. A forgotten password cannot be recovered, so keep the original video."
                    : "A copy that only Novex Player can play, on any phone. Other players cannot open it. Everybody who gets the file and has Novex Player can watch it.");
            if (on) twice[0].requestFocus();
        });
        lock.setChecked(true);
        lock.setChecked(!Sealed.hasAppKey()); // built without the key: only with a password
        if (!Sealed.hasAppKey()) lock.setVisibility(View.GONE);
        ScrollView scroll = new ScrollView(this); // the keyboard leaves little room
        scroll.addView(box);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Novex-only copy").setView(scroll).setPositiveButton("Make copy", null).setNegativeButton("Cancel", null).show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> { // stays open until it is right
            if (!lock.isChecked()) {
                d.dismiss();
                make(v, null);
                return;
            }
            String a = Sealed.tidy(twice[0].getText().toString());
            twice[0].setError(a.length() < Sealed.SHORTEST ? "At least " + Sealed.SHORTEST + " characters" : null);
            twice[1].setError(a.equals(Sealed.tidy(twice[1].getText().toString())) ? null : "Not the same password");
            if (twice[0].getError() != null || twice[1].getError() != null) return;
            d.dismiss();
            make(v, a);
        });
    }

    @RequiresApi(29)
    private void make(Video v, String password) {
        Sealer.start(this, v, password);
        if (Sealer.busy()) showWork();
    }

    /** "Hide" only takes the window away: the copy goes on. */
    @RequiresApi(29)
    private void showWork() {
        if (working != null && working.isShowing()) return;
        working = new AlertDialog.Builder(this).setTitle("Making Novex-only copy").setMessage(Sealer.percent() + "%")
                .setPositiveButton("Hide", null).setNegativeButton("Stop", (d, w) -> Sealer.cancel()).setCancelable(false).show();
    }

    private void sealed(Uri file, String name) {
        new AlertDialog.Builder(this).setTitle("Novex-only copy is ready").setMessage(name + "\n\nIt is in \"Novex videos\" now, and as a file in Download/Novex Player.")
                .setPositiveButton("Share", (d, w) -> shareNovex(file, name.substring(0, name.length() - Sealed.ENDING.length())))
                .setNeutralButton("Play", (d, w) -> play(file, Collections.emptyList())).setNegativeButton("Close", null).show();
    }

    @RequiresApi(30)
    private void makePrivate(ArrayList<Uri> uris) {
        if (tooMany(uris)) return;
        selected.clear();
        startActivity(new Intent(this, PrivateActivity.class).putParcelableArrayListExtra(PrivateActivity.EXTRA_ADD, uris));
    }

    private void delete(List<Uri> uris) {
        if (Build.VERSION.SDK_INT < 30 || uris.isEmpty() || tooMany(uris)) return;
        Runnable then = () -> {
            selected.clear();
            show(false);
        };
        List<String> names = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        names.add("Recycle bin (can be restored for 30 days)");
        acts.add(() -> askWrite(MediaStore.createTrashRequest(getContentResolver(), uris, true), then));
        names.add("Delete forever");
        acts.add(() -> askWrite(MediaStore.createDeleteRequest(getContentResolver(), uris), then));
        choose(uris.size() == 1 ? "Delete video" : "Delete " + uris.size() + " videos", names, acts);
    }

    private void rename(Video v) {
        if (Build.VERSION.SDK_INT < 30) return;
        int dot = v.name.lastIndexOf('.');
        String ext = dot > 0 ? v.name.substring(dot) : "";
        ask("Rename", "New name", dot > 0 ? v.name.substring(0, dot) : v.name, InputType.TYPE_CLASS_TEXT, s -> {
            if (s.isEmpty() || (s + ext).equals(v.name)) return;
            askWrite(MediaStore.createWriteRequest(getContentResolver(), Collections.singletonList(v.uri)), () -> io.execute(() -> {
                ContentValues c = new ContentValues();
                c.put(MediaStore.Video.Media.DISPLAY_NAME, s + ext);
                try {
                    getContentResolver().update(v.uri, c, null, null);
                } catch (RuntimeException e) {
                    handler.post(() -> toast("The video could not be renamed"));
                }
            }));
        });
    }

    /** Android itself asks the user; the list then refreshes through the content observer. */
    private void askWrite(PendingIntent request, Runnable then) {
        afterWriteAllowed = then;
        writer.launch(new IntentSenderRequest.Builder(request.getIntentSender()).build());
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
