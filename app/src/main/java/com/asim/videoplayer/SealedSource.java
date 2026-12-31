package com.asim.videoplayer;

import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSourceException;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import java.io.EOFException;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Map;

/**
 * Lets the player read {@link Sealed} videos, decrypted in memory only. All other files go through as they are.
 * What a file is, its first bytes tell and not its name: WhatsApp and others give it another one.
 */
@OptIn(markerClass = UnstableApi.class)
final class SealedSource implements DataSource {
    private final DataSource file;
    private Sealed sealed; // null: an ordinary file
    private byte[] some; // read already, not given out yet: from at to end
    private int at, end;
    private byte[] raw;
    private long block, left;
    private Uri uri;

    static DataSource.Factory factory(DataSource.Factory files) { return () -> new SealedSource(files.createDataSource()); }

    private SealedSource(DataSource file) { this.file = file; }

    @Override public long open(@NonNull DataSpec spec) throws IOException {
        at = end = 0;
        uri = spec.uri;
        sealed = Sealed.known(spec.uri);
        if (sealed == null) return openPlain(spec);
        if (spec.position > sealed.length) throw new DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE);
        left = sealed.length - spec.position;
        if (spec.length != C.LENGTH_UNSET) left = Math.min(left, spec.length);
        if (left == 0) return 0;
        block = spec.position / Sealed.BLOCK;
        file.open(spec.buildUpon().setPosition(Sealed.placeOf(block)).setLength(C.LENGTH_UNSET).build());
        some = new byte[Sealed.BLOCK];
        raw = new byte[Sealed.BLOCK + Sealed.TAG];
        nextBlock();
        at = (int) (spec.position % Sealed.BLOCK);
        return left;
    }

    /** Every video is read from its beginning first, so that is where to look. */
    private long openPlain(DataSpec spec) throws IOException {
        long length = file.open(spec);
        String scheme = spec.uri.getScheme();
        if (spec.position != 0 || scheme != null && scheme.startsWith("http")) return length;
        some = new byte[Sealed.MAGIC + 1];
        for (int n; end < some.length && (n = file.read(some, end, some.length - end)) != C.RESULT_END_OF_INPUT; ) end += n;
        if (!Sealed.is(some)) return length;
        end = 0;
        file.close();
        throw new Sealed.Locked(spec.uri, some);
    }

    private void nextBlock() throws IOException {
        int want = sealed.bytesIn(block) + Sealed.TAG;
        for (int have = 0, n; have < want; have += n) {
            if ((n = file.read(raw, have, want - have)) == C.RESULT_END_OF_INPUT) throw new EOFException("cut off");
        }
        try {
            end = sealed.unseal(block++, raw, want, some);
        } catch (GeneralSecurityException e) {
            throw new IOException("damaged", e);
        }
        at = 0;
    }

    @Override public int read(@NonNull byte[] to, int offset, int length) throws IOException {
        if (length == 0) return 0;
        if (sealed != null) {
            if (left == 0) return C.RESULT_END_OF_INPUT;
            if (at == end) nextBlock();
            length = (int) Math.min(length, left);
        } else if (at == end) {
            return file.read(to, offset, length);
        }
        int n = Math.min(length, end - at);
        System.arraycopy(some, at, to, offset, n);
        at += n;
        left -= n;
        return n;
    }

    @Override public void close() throws IOException {
        some = raw = null; // nothing decrypted stays behind
        at = end = 0;
        file.close();
    }

    @Override public void addTransferListener(@NonNull TransferListener l) { file.addTransferListener(l); }
    @Nullable @Override public Uri getUri() { return sealed != null ? uri : file.getUri(); }
    @NonNull @Override public Map<String, List<String>> getResponseHeaders() { return file.getResponseHeaders(); }
}
