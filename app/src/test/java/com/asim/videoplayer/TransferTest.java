package com.asim.videoplayer;

import static android.os.Looper.getMainLooper;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.net.Uri;
import android.view.View;
import android.widget.TextView;
import androidx.test.core.app.ApplicationProvider;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.file.Files;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import javax.net.SocketFactory;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;

/** From phone to phone, here from this computer to itself. The Wi-Fi between them cannot be tested without phones. */
@RunWith(RobolectricTestRunner.class)
public class TransferTest {
    private static final List<String> HERE = Collections.singletonList("127.0.0.1");

    private final Context context = ApplicationProvider.getApplicationContext();
    private final Transfer.Offer offer = Transfer.Offer.make();
    private final AtomicInteger stored = new AtomicInteger();
    private final byte[] film = new byte[3_000_123];
    private byte[] closed;
    private List<Video> videos;
    private Transfer.Sender sender;

    @Before public void before() throws Exception {
        org.robolectric.shadows.ShadowStatFs.registerStats(context.getFilesDir(), 1 << 30, 1 << 30, 1 << 30);
        new Random(3).nextBytes(film);
        Sealed.appKey = new byte[32];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Sealed.create(null, 200_000).write(new ByteArrayInputStream(film, 0, 200_000), out, n -> true);
        closed = out.toByteArray();
        File a = new File(context.getFilesDir(), "a"), b = new File(context.getFilesDir(), "b");
        Files.write(a.toPath(), film);
        Files.write(b.toPath(), closed);
        videos = Arrays.asList(new Video(Uri.fromFile(a), "../Ordinary.mp4", 5, "Camera", 1000, film.length, 1, 640, 360),
                new Video(Uri.fromFile(b), "Episode 1", Library.NOVEX, "", 2000, closed.length, 1, 1280, 720));
        SealedTest.Media.made = new File(context.getFilesDir(), "arrived");
        SealedTest.Media.video = SealedTest.Media.made;
        SealedTest.Media.made.createNewFile();
        SealedTest.Media.novex = new File(context.getFilesDir(), "arrived.novex");
        SealedTest.Media.novex.createNewFile();
        Robolectric.setupContentProvider(SealedTest.Media.class, "media");
        sender = new Transfer.Sender(context, offer, videos, (i, c, n, d, s) -> {}, stored::incrementAndGet);
        offer.hosts = HERE;
    }

    @After public void after() {
        sender.close();
        SealedTest.Media.novex = null;
    }

    private static void until(BooleanSupplier ok) throws Exception {
        for (int i = 0; i < 1500 && !ok.getAsBoolean(); i++) {
            shadowOf(getMainLooper()).idleFor(Duration.ofMillis(10));
            Thread.sleep(5);
        }
        assertTrue("timed out", ok.getAsBoolean());
    }

    private void arrived() throws Exception {
        assertArrayEquals(film, Files.readAllBytes(SealedTest.Media.made.toPath()));
        assertEquals(".._Ordinary.mp4", SealedTest.Media.put.getAsString("_display_name"));
        assertEquals("Movies/Novex Player", SealedTest.Media.put.getAsString("relative_path"));
        assertEquals(0, (int) SealedTest.Media.put.getAsInteger("is_pending"));
        List<Video> kept = new Novex(context).list();
        assertEquals(1, kept.size());
        assertEquals("Episode 1", kept.get(0).name);
        assertEquals(2000, kept.get(0).duration);
        assertEquals("content://media/external/downloads/10", kept.get(0).uri.toString()); // where a file manager sees it
        assertArrayEquals(closed, Files.readAllBytes(SealedTest.Media.novex.toPath()));
    }

    @Test public void bothKindsArrive() throws Exception {
        AtomicInteger last = new AtomicInteger();
        for (int again = 1; again <= 2; again++) { // the second time it is there already
            try (Transfer.Receiver r = new Transfer.Receiver(context, Transfer.Offer.read(offer.text()), (i, c, n, d, s) -> last.set((int) (d * 100 / s)))) {
                assertTrue(r.find(SocketFactory.getDefault(), HERE));
                assertEquals(2, r.receive());
                assertEquals(2, r.count);
            }
            arrived();
            assertEquals(100, last.get());
            int want = 2 * again;
            until(() -> stored.get() == want);
        }
    }

    @Test public void nobodyElseGetsAnything() throws Exception {
        Transfer.Offer other = Transfer.Offer.read(offer.text());
        other.key[0]++;
        try (Transfer.Receiver r = new Transfer.Receiver(context, other, (i, c, n, d, s) -> {})) {
            assertFalse(r.find(SocketFactory.getDefault(), HERE));
        }
        try (Socket s = new Socket("127.0.0.1", offer.port)) {
            OutputStream out = s.getOutputStream();
            out.write(new byte[36]);
            out.flush();
            assertEquals(-1, s.getInputStream().read());
        }
        assertEquals(0, stored.get());
    }

    @Test public void readsOnlyItsOwnCodes() {
        offer.wifi = "AndroidShare \"1\"";
        offer.wifiPassword = "p;a:ss";
        Transfer.Offer o = Transfer.Offer.read(offer.text());
        assertEquals(offer.wifi, o.wifi);
        assertEquals(offer.wifiPassword, o.wifiPassword);
        assertEquals(HERE, o.hosts);
        assertEquals(offer.port, o.port);
        assertArrayEquals(offer.key, o.key);
        for (String s : new String[] {null, "", "https://example.com", "NOVEX1:", "NOVEX1:{}", "NOVEX1:{\"h\":[],\"n\":1,\"k\":\"AA\"}"}) assertNull(Transfer.Offer.read(s));
    }

    @Test public void theReceivingScreen() throws Exception {
        try (ActivityController<ReceiveActivity> c = Robolectric.buildActivity(ReceiveActivity.class)) {
            ReceiveActivity a = c.setup().get();
            TextView text = a.findViewById(R.id.text);
            a.scanned("https://example.com");
            assertTrue(text.getText().toString().startsWith("This is not a code"));
            a.scanned(offer.text());
            until(() -> text.getText().toString().startsWith("2 videos received"));
            assertEquals(View.VISIBLE, a.findViewById(R.id.button).getVisibility());
            arrived();
            sender.close();
            a.scanned(offer.text()); // nobody there any more, and no Wi-Fi to join
            until(() -> text.getText().toString().startsWith("The other phone was not found"));
        }
    }

    /** A player that asks for the location is suspicious, and Google Play wants a reason for it. */
    @Test public void neverAsksForTheLocation() throws Exception {
        String[] all = context.getPackageManager().getPackageInfo(context.getPackageName(), android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions;
        for (String p : all) assertFalse(p, p.contains("LOCATION"));
        assertTrue(java.util.Arrays.asList(all).contains(android.Manifest.permission.NEARBY_WIFI_DEVICES));
    }

    /** Before Android 13: no permission to ask for, and the code at once when there is a Wi-Fi or hotspot. */
    @org.robolectric.annotation.Config(sdk = 30) @Test public void sendingFromAnOlderPhone() throws Exception {
        SendActivity.videos = videos;
        try (ActivityController<SendActivity> c = Robolectric.buildActivity(SendActivity.class)) {
            SendActivity a = c.setup().get();
            assertNull(shadowOf(a).getLastRequestedPermission());
            boolean found = !SendActivity.addresses().isEmpty();
            String said = ((TextView) a.findViewById(R.id.text)).getText().toString();
            assertEquals(found ? View.VISIBLE : View.GONE, a.findViewById(R.id.code).getVisibility());
            assertTrue(said, said.contains("hotspot"));
            assertTrue(said, said.startsWith(found ? "2 videos" : "Connect both phones"));
        }
        SendActivity.videos = Collections.emptyList();
    }

    @Test public void theSendingScreen() throws Exception {
        SendActivity.videos = videos;
        shadowOf((android.app.Application) context).grantPermissions(android.Manifest.permission.NEARBY_WIFI_DEVICES);
        try (ActivityController<SendActivity> c = Robolectric.buildActivity(SendActivity.class)) {
            SendActivity a = c.setup().get();
            TextView text = a.findViewById(R.id.text);
            until(() -> a.findViewById(R.id.code).getVisibility() == View.VISIBLE || a.findViewById(R.id.button).getVisibility() == View.VISIBLE);
            assertEquals(text.getText().toString(), a.findViewById(R.id.code).getVisibility() == View.VISIBLE, text.getText().toString().startsWith("2 videos"));
            assertEquals("no code without an address", SendActivity.addresses().isEmpty(), a.findViewById(R.id.code).getVisibility() != View.VISIBLE);
            a.findViewById(R.id.bar).setVisibility(View.VISIBLE); // on the way
            a.getOnBackPressedDispatcher().onBackPressed();
            androidx.appcompat.app.AlertDialog ask = (androidx.appcompat.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertFalse("asks first", a.isFinishing());
            ask.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick();
            shadowOf(android.os.Looper.getMainLooper()).idle();
            assertFalse(ask.isShowing() || a.isFinishing());
            a.findViewById(R.id.bar).setVisibility(View.GONE); // over
            a.findViewById(R.id.upBtn).performClick();
            assertTrue(a.isFinishing());
        }
        SendActivity.videos = Collections.emptyList();
    }
}
