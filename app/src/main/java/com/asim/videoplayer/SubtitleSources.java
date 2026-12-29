package com.asim.videoplayer;

import android.content.Context;
import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.exoplayer.LoadingInfo;
import androidx.media3.exoplayer.SeekParameters;
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider;
import androidx.media3.exoplayer.source.MediaPeriod;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.source.SampleStream;
import androidx.media3.exoplayer.source.TrackGroupArray;
import androidx.media3.exoplayer.source.WrappingMediaSource;
import androidx.media3.exoplayer.trackselection.ExoTrackSelection;
import androidx.media3.exoplayer.upstream.Allocator;
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.text.DefaultSubtitleParserFactory;
import androidx.media3.extractor.text.SubtitleExtractor;
import java.io.IOException;
import java.util.Collections;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Plays subtitle files next to the video. Media3 does this too, but it keeps the old source when only the
 * subtitles of an item change (so a file added later never showed), and knows nothing about the delay.
 */
@OptIn(markerClass = UnstableApi.class)
final class SubtitleSources implements MediaSource.Factory {
    private static final long BEFORE_US = 10_000_000; // also lines that began a while ago and are still shown

    private final MediaSource.Factory videos;
    private final DefaultDataSource.Factory files;
    private final LongSupplier delayUs;

    SubtitleSources(Context c, MediaSource.Factory videos, LongSupplier delayUs) {
        this.videos = videos;
        this.delayUs = delayUs;
        files = new DefaultDataSource.Factory(c);
    }

    @NonNull @Override public MediaSource createMediaSource(@NonNull MediaItem item) {
        MediaSource all = videos.createMediaSource(item.buildUpon().setSubtitleConfigurations(Collections.emptyList()).build());
        all.updateMediaItem(item);
        if (item.localConfiguration != null && !item.localConfiguration.subtitleConfigurations.isEmpty()) {
            MediaItem.SubtitleConfiguration s = item.localConfiguration.subtitleConfigurations.get(0);
            all = new MergingMediaSource(all, new Shifted(source(s)));
        }
        return new WrappingMediaSource(all) {
            @Override public boolean canUpdateMediaItem(@NonNull MediaItem to) {
                MediaItem now = getMediaItem();
                return super.canUpdateMediaItem(to) && now.localConfiguration != null && to.localConfiguration != null
                        && Objects.equals(now.localConfiguration.mimeType, to.localConfiguration.mimeType)
                        && now.localConfiguration.subtitleConfigurations.equals(to.localConfiguration.subtitleConfigurations);
            }
        };
    }

    private MediaSource source(MediaItem.SubtitleConfiguration s) {
        Format f = new Format.Builder().setSampleMimeType(s.mimeType).setLabel(s.label).setLanguage(s.language)
                .setSelectionFlags(s.selectionFlags).build();
        Uri uri = s.uri;
        return new ProgressiveMediaSource.Factory(files, () -> new Extractor[] {
                new SubtitleExtractor(new DefaultSubtitleParserFactory().create(f), f)}).createMediaSource(MediaItem.fromUri(uri));
    }

    @NonNull @Override public int[] getSupportedTypes() { return videos.getSupportedTypes(); }

    @NonNull @Override public MediaSource.Factory setDrmSessionManagerProvider(@NonNull DrmSessionManagerProvider p) {
        videos.setDrmSessionManagerProvider(p);
        return this;
    }

    @NonNull @Override public MediaSource.Factory setLoadErrorHandlingPolicy(@NonNull LoadErrorHandlingPolicy p) {
        videos.setLoadErrorHandlingPolicy(p);
        return this;
    }

    private final class Shifted extends WrappingMediaSource {
        Shifted(MediaSource s) { super(s); }

        @NonNull @Override public MediaPeriod createPeriod(@NonNull MediaPeriodId id, @NonNull Allocator a, long startUs) {
            return new Period(super.createPeriod(id, a, startUs));
        }

        @Override public void releasePeriod(@NonNull MediaPeriod p) { super.releasePeriod(((Period) p).of); }
    }

    /** The subtitle file, read from the place that belongs to the video's place with the delay. */
    private final class Period implements MediaPeriod, MediaPeriod.Callback {
        final MediaPeriod of;
        private Callback callback;

        Period(MediaPeriod of) { this.of = of; }

        private long there(long us) { return Math.max(0, us - delayUs.getAsLong() - BEFORE_US); }

        @Override public void prepare(@NonNull Callback c, long us) {
            callback = c;
            of.prepare(this, there(us));
        }

        @Override public void onPrepared(@NonNull MediaPeriod p) { callback.onPrepared(this); }
        @Override public void onContinueLoadingRequested(@NonNull MediaPeriod p) { callback.onContinueLoadingRequested(this); }
        @Override public void maybeThrowPrepareError() throws IOException { of.maybeThrowPrepareError(); }
        @NonNull @Override public TrackGroupArray getTrackGroups() { return of.getTrackGroups(); }

        @Override public long selectTracks(@NonNull ExoTrackSelection[] sel, @NonNull boolean[] keep, @NonNull SampleStream[] streams, @NonNull boolean[] reset, long us) {
            of.selectTracks(sel, keep, streams, reset, there(us));
            return us;
        }

        @Override public void discardBuffer(long us, boolean toKey) { of.discardBuffer(there(us), toKey); }
        @Override public long readDiscontinuity() { return C.TIME_UNSET; }

        @Override public long seekToUs(long us) {
            of.seekToUs(there(us));
            return us;
        }

        @Override public long getAdjustedSeekPositionUs(long us, @NonNull SeekParameters p) { return us; }
        @Override public long getBufferedPositionUs() { return of.getBufferedPositionUs(); }
        @Override public long getNextLoadPositionUs() { return of.getNextLoadPositionUs(); }

        @Override public boolean continueLoading(@NonNull LoadingInfo i) {
            return of.continueLoading(i.buildUpon().setPlaybackPositionUs(there(i.playbackPositionUs)).build());
        }

        @Override public boolean isLoading() { return of.isLoading(); }
        @Override public void reevaluateBuffer(long us) { of.reevaluateBuffer(there(us)); }
    }
}
