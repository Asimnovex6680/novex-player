package com.asim.videoplayer;

import android.app.PendingIntent;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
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
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The private folder: first the lock, then its videos. It locks again as soon as the app leaves the screen, see {@link Vault}.
 * From Android 11 on: before, Android has no dialog that lets us delete the original safely.
 */
@RequiresApi(30)
public class PrivateActivity extends AppCompatActivity {
    /** Videos of the library to move in, as soon as the folder is open. */
    static final String EXTRA_ADD = "add";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Vault vault;
    private Store store;
    private Thumbs thumbs;
    private RowAdapter adapter;
    private GridLayoutManager columns;
    private List<Video> videos = Collections.emptyList();
    private final Set<Uri> selected = new LinkedHashSet<>();
    private List<Uri> add = Collections.emptyList(); // waits for the lock
    private List<Uri> originals = Collections.emptyList(); // copied in: Android still has to delete these
    private boolean started, listed, busy, mayAskFinger;
    private int night; // the colours this screen was made with
    private volatile boolean stop; // the user does not want to wait for the copies any more
    private AlertDialog dialog;
    private Panel panel;

    private String typed = "", first; // first: the new PIN, typed once
    private boolean choosing, checking; // choosing a new PIN; a PIN is being checked
    private String said; // instead of the usual line above the dots
    private CancellationSignal finger;

    private View lock, empty, allBtn, outBtn, deleteBtn, menuBtn, fingerBtn;
    private TextView title, lockTitle, lockText, dots;
    private RecyclerView list;
    private ActivityResultLauncher<IntentSenderRequest> deleter;

    private final Runnable showWait = this::showLock; // counts the seconds down
    private final OnBackPressedCallback back = new OnBackPressedCallback(false) {
        @Override public void handleOnBackPressed() { goUp(); }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        night = night();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE); // no screenshots, no picture among the recent apps
        setContentView(R.layout.activity_private);
        vault = new Vault(this);
        store = new Store(this);
        thumbs = new Thumbs(this);
        if (state == null) {
            Vault.lock(); // everybody who comes in needs the PIN
            ArrayList<Uri> to = getIntent().getParcelableArrayListExtra(EXTRA_ADD);
            if (to != null) add = to;
        }
        choosing = !vault.hasPin();
        lock = findViewById(R.id.lock);
        empty = findViewById(R.id.empty);
        title = findViewById(R.id.title);
        allBtn = findViewById(R.id.allBtn);
        outBtn = findViewById(R.id.outBtn);
        deleteBtn = findViewById(R.id.deleteBtn);
        menuBtn = findViewById(R.id.menuBtn);
        fingerBtn = findViewById(R.id.fingerBtn);
        lockTitle = findViewById(R.id.lockTitle);
        lockText = findViewById(R.id.lockText);
        dots = findViewById(R.id.dots);
        list = findViewById(R.id.list);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root), (v, in) -> {
            Insets i = in.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        makePad(findViewById(R.id.pad));

        adapter = new RowAdapter(thumbs, new RowAdapter.Clicks() {
            @Override public void open(Row row) {
                if (selected.isEmpty()) play(row.video);
                else toggle(row.video.uri);
            }
            @Override public void menu(Row row) { videoMenu(row.video); }
            @Override public void hold(Row row) { toggle(row.video.uri); }
        });
        columns = new GridLayoutManager(this, 1);
        list.setLayoutManager(columns);
        list.setHasFixedSize(true);
        adapter.grid = store.is("grid", false);
        thumbs.setBig(adapter.grid);
        fitColumns();
        list.setAdapter(adapter);

        deleter = registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), r -> asked());
        findViewById(R.id.upBtn).setOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
        allBtn.setOnClickListener(v -> {
            boolean every = selected.size() == videos.size();
            selected.clear();
            if (!every) for (Video x : videos) selected.add(x.uri);
            show();
        });
        outBtn.setOnClickListener(v -> giveBack(chosen()));
        deleteBtn.setOnClickListener(v -> delete(chosen()));
        menuBtn.setOnClickListener(v -> menu());
        fingerBtn.setOnClickListener(v -> askFinger());
        getOnBackPressedDispatcher().addCallback(this, back);
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        recolour();
        adapter.hideTimes(store.hideTimes());
        mayAskFinger = true;
        if (Vault.isOpen()) opened();
        else locked();
    }

    @Override protected void onResume() {
        super.onResume();
        thumbs.pause(false);
        if (mayAskFinger && !Vault.isOpen() && !choosing && vault.fingerprint()) askFinger();
        mayAskFinger = false; // once: the question itself may pause this screen
    }

    @Override protected void onPause() {
        super.onPause();
        thumbs.pause(true);
    }

    @Override protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (Vault.leaving()) locked();
    }

    @Override protected void onStop() {
        super.onStop();
        started = false;
        handler.removeCallbacks(showWait);
        if (!Vault.isOpen()) locked(); // nothing may be seen for a moment when we come back
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        stop = true;
        if (isFinishing()) Vault.lock();
        if (finger != null) finger.cancel();
        close();
        handler.removeCallbacksAndMessages(null);
        thumbs.close();
    }

    @Override public void onConfigurationChanged(@NonNull Configuration c) {
        super.onConfigurationChanged(c);
        fitColumns();
        if (panel != null && panel.isShowing()) panel.place();
        recolour();
    }

    private int night() { return getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK; }

    /** The phone went dark or light. A new screen has the right colours, but it would stop the copies and forget what is to be moved: that comes first. */
    private void recolour() {
        if (night() != night && !busy && add.isEmpty() && originals.isEmpty() && (dialog == null || !dialog.isShowing())) recreate();
    }

    private void fitColumns() { columns.setSpanCount(adapter.grid ? Math.max(2, getResources().getConfiguration().screenWidthDp / 180) : 1); }

    private void goUp() {
        if (choosing) { // a new PIN, and now rather not
            choosing = false;
            first = null;
            typed = "";
            opened();
        } else {
            selected.clear();
            show();
        }
    }

    // ---------------------------------------------------------------- the lock

    private void makePad(LinearLayout pad) {
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "OK"};
        float dp = getResources().getDisplayMetrics().density;
        LinearLayout row = null;
        for (int i = 0; i < keys.length; i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setBaselineAligned(false); // "OK" is smaller
                pad.addView(row);
            }
            String key = keys[i];
            Button b = new Button(this, null, 0);
            b.setText(key);
            b.setAllCaps(false);
            b.setGravity(Gravity.CENTER);
            b.setTextColor(getColor(key.equals("OK") ? R.color.accent_text : R.color.text));
            b.setTextSize(key.equals("OK") ? 17 : 22);
            b.setBackgroundResource(R.drawable.key_bg);
            if (key.equals("⌫")) b.setContentDescription("Delete last digit");
            b.setOnClickListener(v -> press(key));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, (int) (54 * dp), 1);
            p.setMargins((int) (5 * dp), (int) (4 * dp), (int) (5 * dp), (int) (4 * dp));
            row.addView(b, p);
        }
    }

    void press(String key) {
        if (checking || !choosing && vault.waitMs() > 0) return;
        said = null;
        if (key.equals("⌫")) typed = typed.isEmpty() ? "" : typed.substring(0, typed.length() - 1);
        else if (!key.equals("OK")) typed = typed.length() < Vault.LONGEST ? typed + key : typed;
        else if (typed.length() < Vault.SHORTEST) said = "The PIN has at least " + Vault.SHORTEST + " digits";
        else if (choosing) choose(typed);
        else check(typed);
        showLock();
    }

    private void choose(String pin) {
        typed = "";
        if (first == null) {
            first = pin;
            return;
        }
        if (!first.equals(pin)) {
            first = null;
            said = "The two were not the same. Choose a PIN once more";
            return;
        }
        checking = true;
        Vault.io.execute(() -> {
            boolean fresh = !vault.hasPin();
            vault.setPin(pin);
            handler.post(() -> {
                checking = false;
                choosing = false;
                first = null;
                if (!fresh) toast("The PIN was changed");
                if (fresh && started && Finger.there(this)) offerFinger(); // one question after the other
                else unlock();
            });
        });
    }

    private void check(String pin) {
        checking = true;
        Vault.io.execute(() -> {
            boolean ok = vault.check(pin);
            handler.post(() -> {
                checking = false;
                typed = "";
                if (ok) unlock();
                else {
                    said = "Wrong PIN";
                    showLock();
                }
            });
        });
    }

    private void unlock() {
        if (!started) { // the screen went dark in this very moment
            locked();
            return;
        }
        if (finger != null) finger.cancel();
        said = null;
        Vault.unlock(this);
        opened();
    }

    private void askFinger() {
        if (finger != null) finger.cancel();
        CancellationSignal mine = finger = new CancellationSignal();
        boolean asked = Finger.ask(this, mine, answer -> {
            if (finger == mine) finger = null;
            if (isDestroyed() || Vault.isOpen()) return;
            if ("".equals(answer)) unlock();
            else if (answer != null) {
                said = answer;
                showLock();
            }
        });
        if (asked) return;
        finger = null;
        vault.setFingerprint(false);
        said = "The fingerprints of this phone were changed. Please use your PIN";
        showLock();
    }

    private void offerFinger() {
        show(new AlertDialog.Builder(this).setTitle("Use your fingerprint too?")
                .setMessage("Opens the private folder without typing the PIN. It also helps if you ever forget the PIN: you can then open the folder and choose a new one.")
                .setPositiveButton("Yes", (d, w) -> useFinger(true, this::unlock)).setNegativeButton("Only the PIN", (d, w) -> unlock())).setCancelable(false);
    }

    /** Only after the finger was really recognised once. */
    private void useFinger(boolean on, Runnable then) {
        if (!on) {
            vault.setFingerprint(false);
            return;
        }
        if (!Finger.newKey() || !Finger.ask(this, new CancellationSignal(), answer -> {
            if (isDestroyed()) return;
            vault.setFingerprint("".equals(answer));
            toast("".equals(answer) ? "The fingerprint opens the private folder now" : "Only the PIN opens the private folder");
            then.run();
        })) {
            toast("The fingerprint cannot be used on this phone");
            then.run();
        }
    }

    /** Shows the lock and forgets what was on the screen. */
    private void locked() {
        typed = "";
        first = null;
        said = null;
        choosing = !vault.hasPin();
        listed = false;
        videos = Collections.emptyList();
        selected.clear();
        if (!busy) close();
        adapter.submitList(null);
        showLock();
    }

    private void showLock() {
        handler.removeCallbacks(showWait);
        long wait = choosing ? 0 : vault.waitMs();
        lock.setVisibility(View.VISIBLE);
        for (View v : new View[] {empty, allBtn, outBtn, deleteBtn, menuBtn}) v.setVisibility(View.GONE);
        title.setText("Private folder");
        back.setEnabled(choosing && Vault.isOpen());
        lockTitle.setText(!choosing ? "Enter your PIN" : first != null ? "Type the PIN once more" : vault.hasPin() ? "Choose a new PIN" : "Choose a PIN");
        lockText.setText(wait > 0 ? "Too many wrong tries. Wait " + Util.time(wait + 999) : said != null ? said : checking ? "One moment..."
                : choosing ? Vault.SHORTEST + " to " + Vault.LONGEST + " digits. Remember it well: nobody can tell you a forgotten PIN, not even we" : "");
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < typed.length(); i++) b.append('●');
        dots.setText(b);
        dots.setContentDescription(typed.length() + " digits typed");
        fingerBtn.setVisibility(!choosing && vault.fingerprint() ? View.VISIBLE : View.GONE);
        if (wait > 0 && started) handler.postDelayed(showWait, 1000);
    }

    // ---------------------------------------------------------------- the videos

    /** The folder is open: on with what waited for it. */
    private void opened() {
        lock.setVisibility(View.GONE);
        show();
        if (busy) return;
        if (!add.isEmpty()) {
            List<Uri> now = add;
            add = Collections.emptyList();
            explain(() -> moveIn(now));
        } else if (!originals.isEmpty()) {
            askToDelete();
        } else {
            load(false);
        }
    }

    /** Reads the folder. First every move is ended, also one that was cut short some time ago. */
    private void load(boolean tell) {
        Vault.io.execute(() -> {
            int moved = vault.settle();
            List<Video> now = vault.list();
            handler.post(() -> {
                if (tell) toast(moved == 0 ? "Nothing was moved. The videos are still in the library" : moved == 1 ? "1 video is private now" : moved + " videos are private now");
                if (!Vault.isOpen()) return;
                Library.sort(now, store.prefs.getInt("sort", 0));
                videos = now;
                listed = true;
                Set<Uri> there = new HashSet<>();
                for (Video v : now) there.add(v.uri);
                selected.retainAll(there);
                show();
            });
        });
    }

    private void show() {
        if (!Vault.isOpen() || choosing) return;
        List<Row> rows = new ArrayList<>();
        for (Video v : videos) rows.add(new Row(v, 0, v.size, Math.max(0, store.watched(v.uri)), 0, selected.contains(v.uri), !selected.isEmpty(), false));
        adapter.submitList(rows);
        boolean some = !selected.isEmpty();
        title.setText(some ? selected.size() + " selected" : "Private folder");
        for (View v : new View[] {allBtn, outBtn, deleteBtn}) v.setVisibility(some ? View.VISIBLE : View.GONE);
        menuBtn.setVisibility(some ? View.GONE : View.VISIBLE);
        empty.setVisibility(listed && rows.isEmpty() ? View.VISIBLE : View.GONE);
        back.setEnabled(some);
    }

    private void toggle(Uri uri) {
        if (!selected.remove(uri)) selected.add(uri);
        show();
    }

    private List<Video> chosen() {
        List<Video> out = new ArrayList<>();
        for (Video v : videos) if (selected.contains(v.uri)) out.add(v);
        return out;
    }

    private void play(Video v) {
        Library.queue = videos;
        startActivity(new Intent(this, PrivatePlayerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION) // not "leaving"
                .setData(v.uri).putExtra(PlayerActivity.EXTRA_QUEUE, true));
    }

    private void videoMenu(Video v) {
        List<Video> one = Collections.singletonList(v);
        String[] names = {"Move back to library", "Delete forever", "Select several", "Details"};
        Runnable[] acts = {() -> giveBack(one), () -> delete(one), () -> toggle(v.uri), () -> show(new AlertDialog.Builder(this).setTitle(v.name)
                .setMessage("Length: " + Util.time(v.duration) + "\nSize: " + Util.size(v.size) + "\nResolution: " + v.width + " x " + v.height).setPositiveButton("OK", null))};
        show(new AlertDialog.Builder(this).setTitle(v.name).setItems(names, (d, i) -> acts[i].run()));
    }

    private void menu() {
        close();
        Panel p = panel = new Panel(this, "Private folder", false);
        p.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        p.rows.section("Lock");
        p.rows.row(R.drawable.op_lock, "Change PIN", null, () -> {
            choosing = true;
            first = null;
            typed = "";
            showLock();
        });
        if (Finger.there(this)) p.rows.toggle(R.drawable.op_fingerprint, "Fingerprint", "Opens the folder without the PIN", vault.fingerprint(), on -> {
            close(); // the switch would say yes before the finger does
            useFinger(on, () -> {});
        });
        p.rows.section("More");
        p.rows.row(R.drawable.op_info, "About this folder", null, () -> show(about().setPositiveButton("OK", null)));
        p.show();
    }

    private AlertDialog.Builder about() {
        return new AlertDialog.Builder(this).setTitle("About the private folder").setMessage(
                "Videos in here are kept inside Novex Player. The gallery and other apps do not see them.\n\n"
                + "• Uninstalling Novex Player or clearing its storage deletes these videos. Move them back to the library first.\n\n"
                + "• A forgotten PIN cannot be recovered.\n\n"
                + "• They are not part of any backup, also not of Google Photos.\n\n"
                + "• The place where a video was recorded (GPS) is not kept.");
    }

    // ---------------------------------------------------------------- moving

    private void explain(Runnable then) {
        if (vault.told()) {
            then.run();
            return;
        }
        AlertDialog d = show(about().setTitle("Before you move a video").setPositiveButton("Continue", (x, w) -> {
            vault.setTold();
            then.run();
        }).setNegativeButton("Cancel", (x, w) -> load(false)));
        d.setCancelable(false);
    }

    private void moveIn(List<Uri> uris) {
        Library.forget(this);
        work("Moving to the private folder", () -> {
            Set<Uri> wanted = new HashSet<>(uris);
            List<Video> all = Library.load(getContentResolver());
            all.removeIf(v -> !wanted.contains(v.uri));
            return all;
        }, vault::add, (done, failed) -> {
            originals = done;
            if (failed > 0) toast(failed == 1 ? "1 video could not be copied and stays in the library" : failed + " videos could not be copied and stay in the library");
            if (done.isEmpty()) load(false);
            else if (started && Vault.isOpen()) askToDelete();
            // else as soon as the folder is open again
        });
    }

    /** The copies are ready. Only Android may delete the originals, and it asks the user. */
    private void askToDelete() {
        PendingIntent p = MediaStore.createDeleteRequest(getContentResolver(), originals);
        Vault.away(true);
        deleter.launch(new IntentSenderRequest.Builder(p.getIntentSender()).build());
    }

    /** The user has said yes or no. Which of the two is not asked: it is seen by the originals being gone. */
    void asked() {
        Vault.away(false);
        originals = Collections.emptyList();
        load(true);
        recolour();
    }

    private void giveBack(List<Video> which) {
        selected.clear();
        work("Moving back to the library", () -> which, vault::giveBack, (done, failed) -> {
            toast(failed > 0 ? failed + (failed == 1 ? " video" : " videos") + " could not be moved and stay here"
                    : done.isEmpty() ? "Nothing was moved" : "Moved to Movies/Novex Player");
            if (Vault.isOpen()) load(false);
        });
    }

    private void delete(List<Video> which) {
        show(new AlertDialog.Builder(this).setTitle(which.size() == 1 ? "Delete this video?" : "Delete " + which.size() + " videos?")
                .setMessage("They are deleted forever. The recycle bin does not get them.").setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (d, w) -> {
                    selected.clear();
                    Vault.io.execute(() -> { for (Video v : which) vault.delete(v); });
                    load(false);
                }));
    }

    private interface Find { List<Video> find(); }
    private interface Step { void run(Video v, Vault.Progress p) throws IOException; }
    private interface End { void end(List<Uri> done, int failed); }

    /** Copies one video after the other behind a dialog with a bar. What was finished before "Stop" counts. */
    private void work(String heading, Find find, Step step, End end) {
        busy = true;
        stop = false;
        float dp = getResources().getDisplayMetrics().density;
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        FrameLayout box = new FrameLayout(this);
        box.setPadding((int) (24 * dp), (int) (16 * dp), (int) (24 * dp), 0);
        box.addView(bar);
        AlertDialog d = show(new AlertDialog.Builder(this).setTitle(heading).setMessage("0%").setView(box).setNegativeButton("Stop", (x, w) -> stop = true));
        d.setCancelable(false);
        d.setCanceledOnTouchOutside(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Vault.io.execute(() -> {
            List<Video> which = find.find();
            List<Uri> done = new ArrayList<>();
            long all = 1;
            for (Video v : which) all += v.size;
            long total = all, room = vault.room(which);
            long[] sum = {0, -1};
            int failed = 0;
            for (Video v : room > 0 ? which : Collections.<Video>emptyList()) {
                if (stop) break;
                try {
                    step.run(v, n -> {
                        sum[0] += n;
                        long part = Math.min(1000, sum[0] * 1000 / total);
                        if (part != sum[1]) handler.post(() -> {
                            bar.setProgress((int) part);
                            d.setMessage(part / 10 + "%");
                        });
                        sum[1] = part;
                        return !stop;
                    });
                    done.add(v.uri);
                } catch (IOException e) {
                    if (!stop) failed++;
                }
            }
            int bad = failed;
            handler.post(() -> {
                busy = false;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                close();
                if (room <= 0) toast("Not enough storage: " + Util.size(-room) + " more are needed");
                end.end(done, bad);
                recolour();
            });
        });
    }

    // ---------------------------------------------------------------- dialogs

    private AlertDialog show(AlertDialog.Builder b) {
        close();
        AlertDialog d = b.create();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.show();
        dialog = d;
        return d;
    }

    private void close() {
        if (dialog != null) dialog.dismiss();
        if (panel != null) panel.dismiss();
        dialog = null;
        panel = null;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
