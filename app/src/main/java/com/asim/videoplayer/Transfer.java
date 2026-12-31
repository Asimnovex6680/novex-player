package com.asim.videoplayer;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Base64;
import androidx.annotation.RequiresApi;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.SocketFactory;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Videos from phone to phone. The sender listens, the receiver asks: 32 bytes that prove it has read the QR code, and a number: -1 for the list, or
 * which video. The answer is encrypted like a {@link Sealed} file, with the key from the QR code, so nobody else in the same Wi-Fi can read or change
 * anything. When a video is safely stored, the receiver sends one byte back.
 */
@RequiresApi(29)
final class Transfer {
    private static final String MARK = "NOVEX1:";
    private static final int LIST = -1, MOST_LIST = 4 << 20, CONNECT_MS = 2500, SILENCE_MS = 20_000;

    private Transfer() {}

    /** What the QR code says. */
    static final class Offer {
        String wifi, wifiPassword; // null: both phones are in the same Wi-Fi already
        boolean wpa3;
        List<String> hosts = new ArrayList<>(); // where the sender may be found
        int port;
        byte[] key = new byte[32];

        static Offer make() {
            Offer o = new Offer();
            new SecureRandom().nextBytes(o.key);
            return o;
        }

        String text() {
            try {
                return MARK + new JSONObject().put("w", wifi).put("p", wifiPassword).put("3", wpa3).put("h", new JSONArray(hosts)).put("n", port)
                        .put("k", Base64.encodeToString(key, Base64.NO_WRAP | Base64.NO_PADDING));
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
        }

        /** Null when it is some other QR code. */
        static Offer read(String text) {
            if (text == null || !text.startsWith(MARK)) return null;
            try {
                JSONObject j = new JSONObject(text.substring(MARK.length()));
                Offer o = new Offer();
                o.wifi = j.has("w") ? j.getString("w") : null;
                o.wifiPassword = j.optString("p");
                o.wpa3 = j.optBoolean("3");
                JSONArray h = j.getJSONArray("h");
                for (int i = 0; i < h.length(); i++) if (h.getString(i).matches("[0-9.]{7,15}")) o.hosts.add(h.getString(i)); // numbers only: no name is looked up
                o.port = j.getInt("n");
                o.key = Base64.decode(j.getString("k"), Base64.NO_WRAP | Base64.NO_PADDING);
                return o.key.length == 32 && o.port > 0 && o.port < 65536 ? o : null;
            } catch (JSONException | IllegalArgumentException e) {
                return null;
            }
        }

        private byte[] proof() throws IOException {
            try {
                Mac m = Mac.getInstance("HmacSHA256");
                m.init(new SecretKeySpec(key, "HmacSHA256"));
                return m.doFinal("novex receiver".getBytes(StandardCharsets.US_ASCII));
            } catch (GeneralSecurityException e) {
                throw new IOException(e);
            }
        }
    }

    /** Called from other threads, and often. */
    interface Progress { void at(int index, int count, String name, long done, long size); }

    // ---------------------------------------------------------------- sending

    static final class Sender implements Closeable {
        private final Context context;
        private final Offer offer;
        private final List<Video> videos;
        private final Progress progress;
        private final Runnable stored; // the receiver has one more
        private final ServerSocket door = new ServerSocket(0);
        private final Set<Socket> guests = Collections.synchronizedSet(new HashSet<>());

        Sender(Context c, Offer offer, List<Video> videos, Progress progress, Runnable stored) throws IOException {
            context = c.getApplicationContext();
            this.offer = offer;
            this.videos = videos;
            this.progress = progress;
            this.stored = stored;
            offer.port = door.getLocalPort();
            new Thread(this::listen).start();
        }

        private void listen() {
            while (!door.isClosed()) {
                try {
                    Socket s = door.accept();
                    if (guests.size() > 8) { // somebody plays with us
                        s.close();
                        continue;
                    }
                    guests.add(s);
                    new Thread(() -> serve(s)).start();
                } catch (IOException e) {
                    // closed, or this guest has gone already
                }
            }
        }

        private void serve(Socket s) {
            try (Socket guest = s) {
                guest.setSoTimeout(SILENCE_MS);
                DataInputStream in = new DataInputStream(guest.getInputStream());
                byte[] proof = new byte[32];
                in.readFully(proof);
                if (!MessageDigest.isEqual(proof, offer.proof())) return;
                int which = in.readInt();
                OutputStream out = new BufferedOutputStream(guest.getOutputStream(), 1 << 17);
                if (which == LIST) {
                    byte[] list = list();
                    Sealed.with(offer.key, list.length).write(new ByteArrayInputStream(list), out, n -> true);
                    out.flush();
                    return;
                }
                if (which < 0 || which >= videos.size()) return;
                Video v = videos.get(which);
                try (ParcelFileDescriptor f = context.getContentResolver().openFileDescriptor(v.uri, "r"); FileInputStream video = new FileInputStream(f.getFileDescriptor())) {
                    long size = f.getStatSize();
                    Sealed.with(offer.key, size).write(video, out, n -> {
                        progress.at(which, videos.size(), v.name, n, size);
                        return true;
                    });
                }
                out.flush();
                guest.setSoTimeout(120_000); // a slow memory card
                if (in.read() == 1) stored.run();
            } catch (IOException | GeneralSecurityException | RuntimeException e) {
                // the other phone sees it too, and asks again
            } finally {
                guests.remove(s);
            }
        }

        private byte[] list() throws IOException {
            JSONArray all = new JSONArray();
            try {
                for (Video v : videos) {
                    all.put(new JSONObject().put("name", v.name).put("size", SeekFixer.size(context, v.uri)).put("duration", v.duration)
                            .put("width", v.width).put("height", v.height).put("novex", v.folderId == Library.NOVEX));
                }
            } catch (JSONException e) {
                throw new IOException(e);
            }
            return all.toString().getBytes(StandardCharsets.UTF_8);
        }

        @Override public void close() {
            try {
                door.close();
                for (Socket s : guests.toArray(new Socket[0])) s.close();
            } catch (IOException e) {
                // it is closed then
            }
        }
    }

    // ---------------------------------------------------------------- receiving

    static final class Receiver implements Closeable {
        private final Context context;
        private final Offer offer;
        private final Progress progress;
        private SocketFactory way;
        private String host;
        private volatile Socket open;
        private volatile boolean closed;
        volatile int count; // how many the other phone wants to send

        Receiver(Context c, Offer offer, Progress progress) {
            context = c.getApplicationContext();
            this.offer = offer;
            this.progress = progress;
        }

        /** Looks for the sender at these places, through this network. */
        boolean find(SocketFactory way, List<String> hosts) {
            this.way = way;
            for (String h : hosts) {
                if (closed) return false;
                host = h;
                try {
                    list();
                    return true;
                } catch (IOException | JSONException e) {
                    // not here
                }
            }
            return false;
        }

        private DataInputStream ask(int which) throws IOException {
            Socket s = way.createSocket();
            open = s;
            if (closed) throw new IOException("closed");
            s.connect(new InetSocketAddress(host, offer.port), CONNECT_MS);
            s.setSoTimeout(SILENCE_MS);
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
            out.write(offer.proof());
            out.writeInt(which);
            out.flush();
            return new DataInputStream(s.getInputStream());
        }

        private void hangUp() {
            Socket s = open;
            if (s == null) return;
            try {
                s.close();
            } catch (IOException e) {
                // gone anyway
            }
        }

        private JSONArray list() throws IOException, JSONException {
            try {
                DataInputStream in = ask(LIST);
                Sealed s = Sealed.read(in, null, offer.key);
                if (s.length > MOST_LIST) throw new IOException("too long");
                ByteArrayOutputStream all = new ByteArrayOutputStream();
                byte[] some = new byte[1 << 14];
                InputStream inside = s.inside(in);
                for (int n; (n = inside.read(some)) > 0; ) all.write(some, 0, n);
                return new JSONArray(all.toString("UTF-8"));
            } finally {
                hangUp();
            }
        }

        /** All of them, one after the other. Returns how many are stored; the message of a Refused is for the user. */
        int receive() throws IOException {
            JSONArray all;
            try {
                all = list();
            } catch (JSONException e) {
                throw new IOException(e);
            }
            int stored = 0;
            count = all.length();
            for (int i = 0; i < all.length() && !closed; i++) {
                JSONObject v = all.optJSONObject(i);
                if (v == null) continue;
                long size = v.optLong("size");
                if (context.getFilesDir().getUsableSpace() < size + (200L << 20)) throw new Sealed.Refused("Not enough storage on this phone");
                for (int left = 3; left > 0 && !closed; left--) { // Wi-Fi may stumble
                    try {
                        store(i, all.length(), v, size);
                        stored++;
                        break;
                    } catch (IOException | RuntimeException e) {
                        android.util.Log.w("Transfer", "not received", e);
                    } finally {
                        hangUp();
                    }
                }
            }
            return stored;
        }

        private void store(int i, int count, JSONObject v, long size) throws IOException {
            String name = v.optString("name", "Video").replaceAll("[\\\\/\\p{Cntrl}]", "_");
            DataInputStream in = ask(i);
            Sealed s = Sealed.read(in, null, offer.key);
            if (s.length != size || size <= 0) throw new IOException("another size");
            InputStream inside = s.inside(in), counted = new InputStream() {
                private long done;

                @Override public int read() throws IOException {
                    byte[] one = new byte[1];
                    return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
                }

                @Override public int read(byte[] to, int offset, int n) throws IOException {
                    n = inside.read(to, offset, n);
                    if (n > 0) progress.at(i, count, name, done += n, size);
                    return n;
                }
            };
            if (v.optBoolean("novex")) new Novex(context).receive(counted, size, name, v.optLong("duration"), v.optInt("width"), v.optInt("height"));
            else intoGallery(counted, size, name);
            try {
                open.getOutputStream().write(1);
            } catch (IOException e) {
                // stored is stored, even if the other phone does not hear it
            }
        }

        private void intoGallery(InputStream in, long size, String name) throws IOException {
            ContentResolver cr = context.getContentResolver();
            ContentValues c = new ContentValues();
            c.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            c.put(MediaStore.MediaColumns.MIME_TYPE, Vault.mime(name));
            c.put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/Novex Player");
            c.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri to = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c);
            if (to == null) throw new IOException("not made");
            try {
                try (ParcelFileDescriptor d = cr.openFileDescriptor(to, "w"); FileOutputStream out = new FileOutputStream(d.getFileDescriptor())) {
                    byte[] some = new byte[1 << 16];
                    long done = 0;
                    for (int n; (n = in.read(some)) > 0; done += n) out.write(some, 0, n);
                    if (done != size) throw new IOException("incomplete");
                    out.getFD().sync();
                }
                c.clear();
                c.put(MediaStore.MediaColumns.IS_PENDING, 0);
                if (cr.update(to, c, null, null) < 1) throw new IOException("not shown");
            } catch (IOException | RuntimeException e) {
                try {
                    cr.delete(to, null, null);
                } catch (RuntimeException ignored) {
                    // Android removes what stays pending by itself
                }
                throw e;
            }
        }

        @Override public void close() {
            closed = true;
            hangUp();
        }
    }
}
