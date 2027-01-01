package com.asim.videoplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaDataSource;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import java.io.EOFException;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.security.GeneralSecurityException;

/** Makes the thumbnail of a {@link Sealed} video. Only of one without a password: of the others nothing is known. */
final class SealedPicture extends MediaDataSource {
    private final Sealed sealed;
    private final FileChannel file;
    private final byte[] plain = new byte[Sealed.BLOCK], raw = new byte[Sealed.BLOCK + Sealed.TAG];
    private long block = -1; // the one in plain

    SealedPicture(Sealed sealed, FileChannel file) {
        this.sealed = sealed;
        this.file = file;
    }

    static Bitmap of(Context c, Uri uri, int width, int height) throws IOException {
        Sealed s = Sealed.read(c, uri, null);
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try (ParcelFileDescriptor d = c.getContentResolver().openFileDescriptor(uri, "r"); FileInputStream in = new FileInputStream(d.getFileDescriptor())) {
            r.setDataSource(new SealedPicture(s, in.getChannel()));
            return Build.VERSION.SDK_INT >= 27 ? r.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, width, height) : r.getFrameAtTime();
        } finally {
            r.release();
        }
    }

    /** Length, width and height. Zeros when a password is needed, or the file is not a video. */
    static long[] about(Context c, Uri uri) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try (ParcelFileDescriptor d = c.getContentResolver().openFileDescriptor(uri, "r"); FileInputStream in = new FileInputStream(d.getFileDescriptor())) {
            r.setDataSource(new SealedPicture(Sealed.read(c, uri, null), in.getChannel()));
            return new long[] {number(r, MediaMetadataRetriever.METADATA_KEY_DURATION), number(r, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH), number(r, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)};
        } catch (IOException | RuntimeException e) {
            return new long[3];
        } finally {
            try {
                r.release();
            } catch (IOException | RuntimeException e) {
                // nothing to save
            }
        }
    }

    private static long number(MediaMetadataRetriever r, int key) {
        String s = r.extractMetadata(key);
        return s == null ? 0 : Long.parseLong(s);
    }

    @Override public synchronized int readAt(long position, byte[] to, int offset, int size) throws IOException {
        if (position >= sealed.length) return -1;
        size = (int) Math.min(size, sealed.length - position);
        for (int done = 0; done < size; ) {
            load((position + done) / Sealed.BLOCK);
            int at = (int) ((position + done) % Sealed.BLOCK), n = Math.min(size - done, sealed.bytesIn(block) - at);
            System.arraycopy(plain, at, to, offset + done, n);
            done += n;
        }
        return size;
    }

    private void load(long wanted) throws IOException {
        if (block == wanted) return;
        block = -1;
        ByteBuffer b = ByteBuffer.wrap(raw, 0, sealed.bytesIn(wanted) + Sealed.TAG);
        for (long from = Sealed.placeOf(wanted); b.hasRemaining(); ) if (file.read(b, from + b.position()) < 0) throw new EOFException();
        try {
            sealed.unseal(wanted, raw, b.position(), plain);
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
        block = wanted;
    }

    @Override public long getSize() { return sealed.length; }

    @Override public void close() {}
}
