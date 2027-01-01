package com.asim.videoplayer;

import static android.os.Looper.getMainLooper;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import androidx.media3.common.Player;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowToast;

/** The private folder: nothing may get lost, and nothing may be seen without the PIN. */
@RunWith(RobolectricTestRunner.class)
@Config(qualifiers = "w400dp-h800dp-port")
public class PrivateTest {
    private static final String BASE = "content://media/external/video/media/";

    private final Context context = ApplicationProvider.getApplicationContext();
    private final File privates = new File(context.getFilesDir(), "private");
    private Vault vault;
    private Store store;
    private ActivityController<PrivateActivity> ctl;
    private PrivateActivity a;
    private byte[] film;

    /** A pretend MediaStore with real files: number = name of the file. */
    public static class Media extends android.content.ContentProvider {
        static File dir;
        static String asked = "";
        static boolean full; // writing does not work
        static File file(Uri u) { return new File(dir, u.getLastPathSegment()); }

        @Override public boolean onCreate() { return true; }
        @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws java.io.FileNotFoundException {
            if (mode.contains("w") && full) throw new java.io.FileNotFoundException("full");
            return ParcelFileDescriptor.open(file(u), ParcelFileDescriptor.parseMode(mode));
        }
        @Override public android.database.Cursor query(Uri u, String[] cols, String s, String[] args, String o) {
            android.database.MatrixCursor c = new android.database.MatrixCursor(cols);
            File[] files = dir.listFiles();
            Arrays.sort(files);
            for (File f : files) c.addRow(new Object[] {Long.parseLong(f.getName()), f.getName() + ".mkv", 5L, "Camera", 1_200_000L, f.length(), 1L, 640, 360});
            return c;
        }
        @Override public android.os.Bundle call(String method, String arg, android.os.Bundle in) {
            asked = method + " " + ((android.content.ClipData) in.getParcelable("clip_data")).getItemCount();
            android.os.Bundle out = new android.os.Bundle();
            out.putParcelable("result", android.app.PendingIntent.getActivity(getContext(), 0, new Intent("ask"), android.app.PendingIntent.FLAG_IMMUTABLE));
            return out;
        }
        @Override public String getType(Uri u) { return null; }
        static android.content.ContentValues put;
        @Override public Uri insert(Uri u, android.content.ContentValues v) {
            put = new android.content.ContentValues(v);
            return Uri.parse(BASE + "77");
        }
        @Override public int delete(Uri u, String s, String[] args) { return file(u).delete() ? 1 : 0; }
        @Override public int update(Uri u, android.content.ContentValues v, String s, String[] args) { return 1; }
    }

    @Before public void before() throws Exception {
        Vault.lock();
        vault = new Vault(context);
        store = new Store(context);
        Media.dir = new File(context.getCacheDir(), "media");
        Media.dir.mkdirs();
        Media.asked = "";
        Media.full = false;
        try (InputStream in = getClass().getResourceAsStream("/long.mp4")) { film = in.readAllBytes(); }
        for (int i = 1; i <= 3; i++) Files.write(new File(Media.dir, "" + i).toPath(), film);
        shadowOf((android.app.Application) context).grantPermissions(android.Manifest.permission.READ_MEDIA_VIDEO);
        Robolectric.setupContentProvider(Media.class, "media");
        org.robolectric.shadows.ShadowStatFs.registerStats(privates, 1 << 20, 1 << 20, 1 << 20);
    }

    @After public void after() {
        if (a != null && !a.isDestroyed()) ctl.pause().stop().destroy();
        Vault.lock();
    }

    private static void until(BooleanSupplier ok) throws Exception {
        for (int i = 0; i < 1000 && !ok.getAsBoolean(); i++) {
            shadowOf(getMainLooper()).idleFor(Duration.ofMillis(10));
            Thread.sleep(5);
        }
        assertTrue("timed out", ok.getAsBoolean());
    }

    private void open(int... add) {
        Intent i = new Intent(context, PrivateActivity.class);
        ArrayList<Uri> uris = new ArrayList<>();
        for (int n : add) uris.add(Uri.parse(BASE + n));
        if (add.length > 0) i.putParcelableArrayListExtra(PrivateActivity.EXTRA_ADD, uris);
        ctl = Robolectric.buildActivity(PrivateActivity.class, i);
        a = ctl.setup().get();
    }

    private boolean shown(int id) { return a.findViewById(id).getVisibility() == View.VISIBLE; }

    private String text(int id) { return ((TextView) a.findViewById(id)).getText().toString(); }

    private void type(String pin) {
        LinearLayout pad = a.findViewById(R.id.pad);
        for (String key : (pin + "K").split("")) {
            for (int r = 0; r < 4; r++) {
                for (int c = 0; c < 3; c++) {
                    Button b = (Button) ((LinearLayout) pad.getChildAt(r)).getChildAt(c);
                    if (b.getText().toString().equals(key.equals("K") ? "OK" : key)) b.performClick();
                }
            }
        }
    }

    private void newPin() throws Exception {
        type("1357");
        type("1357");
        until(() -> ShadowDialog.getLatestDialog() != null && dialog().isShowing()); // the pretend phone has a fingerprint reader
        assertFalse(Vault.isOpen());
        dialog().getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
        until(Vault::isOpen);
    }

    private static AlertDialog dialog() { return (AlertDialog) ShadowDialog.getLatestDialog(); }

    private static void choose(String item) {
        android.widget.ListView l = dialog().getListView();
        for (int i = 0; i < l.getCount(); i++) {
            if (String.valueOf(l.getItemAtPosition(i)).startsWith(item)) {
                l.performItemClick(l.getAdapter().getView(i, null, l), i, i);
                return;
            }
        }
        throw new AssertionError("no " + item);
    }

    private int rows() { return ((RecyclerView) a.findViewById(R.id.list)).getAdapter().getItemCount(); }

    private View row(int i) throws Exception {
        RecyclerView l = a.findViewById(R.id.list);
        View root = a.findViewById(R.id.root);
        until(() -> {
            root.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 800, 1600);
            return l.findViewHolderForAdapterPosition(i) != null;
        });
        return l.findViewHolderForAdapterPosition(i).itemView;
    }

    /** Android's own question about the originals. */
    private void answer(boolean yes, int... originals) throws Exception {
        until(() -> Media.asked.equals("create_delete_request " + originals.length));
        if (yes) for (int n : originals) new File(Media.dir, "" + n).delete();
        a.asked();
    }

    private void moveIn(int... which) throws Exception {
        open(which);
        newPin();
        assertTrue("told what can happen first", ((TextView) dialog().findViewById(android.R.id.message)).getText().toString().contains("Uninstalling"));
        dialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        answer(true, which);
        until(() -> rows() == which.length);
    }

    @Test public void thePin() {
        assertFalse(vault.hasPin());
        vault.setPin("2468");
        assertFalse(context.getSharedPreferences("private", 0).getAll().toString().contains("2468"));
        for (int i = 0; i < 4; i++) assertFalse(vault.check("1111"));
        assertEquals(0, vault.waitMs());
        assertTrue(vault.check("2468"));
        for (int i = 0; i < 5; i++) assertFalse("counted from the start again", vault.check("1111"));
        assertEquals(30_000, vault.waitMs(), 1000);
        assertFalse("not even the right one now", vault.check("2468"));
        SystemClock.sleep(31_000);
        assertEquals(0, vault.waitMs());
        assertFalse(vault.check("1111"));
        assertEquals("longer each time", 60_000, vault.waitMs(), 1000);
        SystemClock.sleep(61_000);
        assertTrue(vault.check("2468"));
        assertEquals(0, vault.waitMs());
        assertEquals(3_600_000, Vault.waitAfter(50));
    }

    @Test public void restartingThePhoneDoesNotShortenTheWait() {
        vault.setPin("2468");
        context.getSharedPreferences("private", 0).edit().putLong("wait", 60_000).putLong("waitFrom", SystemClock.elapsedRealtime() + 9_000_000).commit();
        assertEquals(60_000, vault.waitMs());
        SystemClock.sleep(40_000);
        assertEquals(20_000, vault.waitMs(), 100);
    }

    @Test public void choosingAPinAndOpeningWithIt() throws Exception {
        open();
        assertEquals("Choose a PIN", text(R.id.lockTitle));
        type("12");
        assertTrue(text(R.id.lockText).contains("at least 4"));
        a.press("⌫");
        a.press("⌫");
        type("1357");
        assertEquals("Type the PIN once more", text(R.id.lockTitle));
        type("1358");
        assertEquals("Choose a PIN", text(R.id.lockTitle));
        assertFalse(Vault.isOpen());
        newPin();
        assertFalse(shown(R.id.lock));
        until(() -> shown(R.id.empty));
        ctl.pause().stop();
        assertFalse("locked as soon as it is not seen", Vault.isOpen());
        ctl.restart().start().resume();
        assertTrue(shown(R.id.lock));
        assertFalse(shown(R.id.empty) || shown(R.id.menuBtn));
        type("9999");
        until(() -> text(R.id.lockText).equals("Wrong PIN"));
        type("1357");
        until(Vault::isOpen);
        assertFalse(shown(R.id.lock));
        assertTrue("no screenshots", (a.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
    }

    @Test public void movesInWithEverythingThatIsKnown() throws Exception {
        String old = BASE + 1;
        store.savePosition(old, 300_000, 1_200_000);
        store.setBookmarks(old, new TreeSet<>(Arrays.asList(5000L)));
        store.setSoundDelay(old, 200);
        store.setFavourite(old, true);
        store.prefs.edit().putString("last", old).commit();
        moveIn(1, 2);
        assertEquals("2 videos are private now", ShadowToast.getTextOfLatestToast());
        assertEquals(1, Media.dir.list().length);
        assertEquals(2, privates.list().length);
        for (File f : privates.listFiles()) assertTrue("every byte", Arrays.equals(film, Files.readAllBytes(f.toPath())));
        Video one = null;
        for (Video v : vault.list()) if (v.name.equals("1.mkv")) one = v;
        String key = one.uri.toString();
        assertEquals(300_000, store.resumeFrom(key));
        assertEquals(0, store.resumeFrom(old));
        assertEquals(1, store.bookmarks(key).size());
        assertEquals(200, store.soundDelay(key));
        assertFalse(store.favourite(old));
        assertNull(store.prefs.getString("last", null));
        assertEquals(1_200_000, one.duration);
    }

    @Test public void sayingNoLeavesNothingBehind() throws Exception {
        open(1);
        newPin();
        dialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        answer(false, 1);
        until(() -> String.valueOf(ShadowToast.getTextOfLatestToast()).startsWith("Nothing was moved"));
        assertEquals(0, privates.list().length);
        assertEquals(3, Media.dir.list().length);
        assertEquals(0, rows());
    }

    @Test public void aMoveThatWasCutShortIsEndedLater() throws Exception {
        List<Video> all = Library.load(context.getContentResolver());
        vault.add(all.get(0), n -> true);
        vault.add(all.get(1), n -> true);
        Files.write(new File(privates, "x.part").toPath(), film);
        new File(Media.dir, "1").delete(); // Android had deleted this one, then the app was closed
        assertEquals(1, vault.settle());
        List<Video> in = vault.list();
        assertEquals(1, in.size());
        assertEquals("1.mkv", in.get(0).name);
        assertEquals("no rest of a copy", 1, privates.list().length);
        assertEquals("nothing more to do", 0, vault.settle());
        assertEquals(1, vault.list().size());
    }

    @Test public void stoppedOrBrokenCopiesLeaveNothing() {
        Video v = Library.load(context.getContentResolver()).get(0);
        for (int i = 0; i < 2; i++) {
            boolean gone = i == 1;
            if (gone) new File(Media.dir, "1").delete();
            try {
                vault.add(v, n -> gone);
                throw new AssertionError("must fail");
            } catch (IOException e) {
                assertEquals(0, privates.list().length);
                assertEquals(0, vault.settle());
            }
        }
    }

    @Test public void movesBack() throws Exception {
        moveIn(1);
        String key = vault.list().get(0).uri.toString();
        store.savePosition(key, 300_000, 1_200_000);
        Media.full = true;
        row(0).findViewById(R.id.more).performClick();
        choose("Move back to library");
        until(() -> String.valueOf(ShadowToast.getTextOfLatestToast()).contains("could not be moved"));
        assertEquals("it stays", 1, privates.list().length);
        Media.full = false;
        row(0).performLongClick();
        assertEquals("1 selected", text(R.id.title));
        a.findViewById(R.id.outBtn).performClick();
        until(() -> String.valueOf(ShadowToast.getTextOfLatestToast()).startsWith("Moved to Movies"));
        until(() -> shown(R.id.empty));
        assertEquals(0, privates.list().length);
        assertTrue(Arrays.equals(film, Files.readAllBytes(new File(Media.dir, "77").toPath())));
        assertEquals("1.mkv", Media.put.getAsString("_display_name"));
        assertEquals(300_000, store.resumeFrom(BASE + 77));
        assertEquals("video/mp4", Vault.mime("no ending"));
    }

    @Test public void deletesForever() throws Exception {
        moveIn(1, 2);
        row(0).findViewById(R.id.more).performClick();
        choose("Delete forever");
        dialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        until(() -> rows() == 1);
        assertEquals(1, privates.list().length);
    }

    @Test public void thePlayerOfThePrivateFolder() throws Exception {
        store.set("background", true);
        moveIn(1);
        row(0).performClick();
        Intent i = shadowOf(a).getNextStartedActivity();
        while (i != null && (i.getComponent() == null || !i.getComponent().getClassName().equals(PrivatePlayerActivity.class.getName()))) i = shadowOf(a).getNextStartedActivity();
        assertNotNull(i);
        try (ActivityController<PrivatePlayerActivity> c = Robolectric.buildActivity(PrivatePlayerActivity.class, i)) {
            ctl.pause();
            PrivatePlayerActivity p = c.setup().get();
            ctl.stop();
            assertTrue(Vault.isOpen());
            assertTrue((p.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
            Player player = ((PlayerView) p.findViewById(R.id.playerView)).getPlayer();
            until(() -> player.getPlaybackState() == Player.STATE_READY);
            assertEquals("1.mkv", ((TextView) p.findViewById(R.id.title)).getText().toString());
            assertNull("not the last video of the library", store.prefs.getString("last", null));
            assertEquals(View.INVISIBLE, p.findViewById(R.id.saveAudioBtn).getVisibility());
            assertEquals(View.GONE, p.findViewById(R.id.pipBtn).getVisibility());
            p.findViewById(R.id.moreBtn).performClick();
            for (String no : new String[] {"Background audio", "Take screenshot", "Save A-B clip", "Save audio", "Picture-in-picture", "Favorite"}) {
                ArrayList<View> found = new ArrayList<>();
                ShadowDialog.getLatestDialog().getWindow().getDecorView().findViewsWithText(found, no, View.FIND_VIEWS_WITH_TEXT);
                assertTrue(no, found.isEmpty());
            }
            player.seekTo(200_000);

            Vault.away(true); // choosing a subtitle file
            c.pause().stop();
            c.restart().start().resume();
            assertTrue(Vault.isOpen());
            assertFalse(p.isFinishing());
            Vault.away(true);
            c.pause().stop();
            SystemClock.sleep(200_000); // that takes too long
            c.restart().start().resume();
            assertFalse(Vault.isOpen());
            assertTrue(p.isFinishing());
        }
        assertEquals("goes on there next time", 200_000, store.resumeFrom(vault.list().get(0).uri.toString()), 3000);
    }

    @Test public void homeButtonLocksAndSilencesThePlayer() throws Exception {
        moveIn(1);
        Library.queue = vault.list();
        try (ActivityController<PrivatePlayerActivity> c = Robolectric.buildActivity(PrivatePlayerActivity.class, new Intent().setData(Library.queue.get(0).uri))) {
            ctl.pause();
            PrivatePlayerActivity p = c.setup().get();
            ctl.stop();
            Player player = ((PlayerView) p.findViewById(R.id.playerView)).getPlayer();
            c.pause().stop();
            assertFalse(Vault.isOpen());
            assertFalse(player.getPlayWhenReady());
            c.restart().start();
            assertFalse(player.getPlayWhenReady());
            assertTrue(p.isFinishing());
        }
    }

    private void phoneGoes(int night) {
        android.content.res.Configuration c = new android.content.res.Configuration(a.getResources().getConfiguration());
        c.uiMode = c.uiMode & ~android.content.res.Configuration.UI_MODE_NIGHT_MASK | night;
        ctl.configurationChange(c);
        shadowOf(getMainLooper()).idle();
    }

    @Test public void newColoursNeitherLockNorStopACopy() throws Exception {
        open(1);
        newPin();
        PrivateActivity before = a;
        dialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        phoneGoes(android.content.res.Configuration.UI_MODE_NIGHT_YES);
        assertFalse("copying", before.isDestroyed() || before.isChangingConfigurations());
        answer(true, 1);
        until(() -> before.isDestroyed());
        a = ctl.get();
        assertTrue(a != before);
        assertTrue("nobody has left", Vault.isOpen());
        until(() -> rows() == 1);
        assertFalse(shown(R.id.lock));
        assertEquals(android.graphics.Color.WHITE, ((TextView) a.findViewById(R.id.title)).getCurrentTextColor());
        ctl.pause().stop();
        assertFalse("but leaving still locks", Vault.isOpen());
        ctl.restart().start().resume();
    }

    @Test public void homeButtonLocksBeforeTheAppIsStopped() throws Exception {
        moveIn(1);
        Library.queue = vault.list();
        try (ActivityController<PrivatePlayerActivity> c = Robolectric.buildActivity(PrivatePlayerActivity.class, new Intent().setData(Library.queue.get(0).uri))) {
            ctl.pause();
            PrivatePlayerActivity p = c.setup().get();
            ctl.stop();
            Vault.away(true);
            c.userLeaving();
            assertTrue("a subtitle file is chosen", Vault.isOpen() && !p.isFinishing());
            Vault.away(false);
            c.userLeaving();
            assertFalse(Vault.isOpen());
            assertTrue(p.isFinishing());
            assertFalse(((PlayerView) p.findViewById(R.id.playerView)).getPlayer().getPlayWhenReady());
        }
        org.robolectric.RuntimeEnvironment.setQualifiers("notnight"); // here all screens share the colours, and the player is dark
        ctl.restart().start().resume();
        assertTrue(shown(R.id.lock));
        type("1357");
        until(() -> Vault.isOpen() && rows() == 1);
        ctl.userLeaving();
        assertTrue(shown(R.id.lock));
        assertEquals(0, rows());
    }

    @Test public void nobodyGetsInFromOutside() throws Exception {
        moveIn(1);
        Uri u = vault.list().get(0).uri;
        ctl.pause().stop();
        for (Uri x : new Uri[] {u, Uri.parse("file://" + context.getFilesDir() + "/subs/../private/" + u.getLastPathSegment())}) {
            try (ActivityController<PlayerActivity> c = Robolectric.buildActivity(PlayerActivity.class, new Intent(Intent.ACTION_VIEW, x))) {
                assertTrue(c.setup().get().isFinishing());
            }
        }
        try (ActivityController<PrivatePlayerActivity> c = Robolectric.buildActivity(PrivatePlayerActivity.class, new Intent().setData(u))) {
            assertTrue("Android brought it back without the PIN", c.setup().get().isFinishing());
        }
        android.content.pm.PackageManager pm = context.getPackageManager();
        for (Class<?> k : new Class<?>[] {PrivateActivity.class, PrivatePlayerActivity.class}) {
            assertFalse(pm.getActivityInfo(new android.content.ComponentName(context, k), 0).exported);
        }
    }

    @Test public void libraryLeadsHere() throws Exception {
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class)) {
            store.prefs.edit().putBoolean("folders", false).commit();
            MainActivity m = c.setup().get();
            RecyclerView l = m.findViewById(R.id.list);
            View root = m.findViewById(R.id.root);
            until(() -> {
                root.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY));
                root.layout(0, 0, 800, 1600);
                return l.getChildCount() == 3;
            });
            l.getChildAt(0).performLongClick();
            l.getChildAt(1).performClick();
            m.findViewById(R.id.moreBtn).performClick();
            java.util.ArrayList<View> line = new java.util.ArrayList<>();
            org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView().findViewsWithText(line, "Move to private folder", View.FIND_VIEWS_WITH_TEXT);
            ((View) line.get(0).getParent().getParent()).performClick();
            Intent i = shadowOf(m).getNextStartedActivity();
            assertEquals(PrivateActivity.class.getName(), i.getComponent().getClassName());
            assertEquals(2, i.getParcelableArrayListExtra(PrivateActivity.EXTRA_ADD).size());
        }
    }
}
