package com.asim.videoplayer;

import android.net.Uri;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** One line on the main screen: a video, or a folder shown by its first video. */
final class Row {
    final Video video;
    final int count; // videos in the folder, 0 for a plain video
    final long bytes;
    final int watched;
    final int fresh; // videos in the folder never opened
    final boolean selected, selecting, favourite;
    final List<Uri> pictures; // of a folder: some of its videos

    Row(Video video, int count, long bytes, int watched, int fresh, boolean selected, boolean selecting, boolean favourite) {
        this.video = video;
        this.count = count;
        this.bytes = bytes;
        this.watched = watched;
        this.fresh = fresh;
        this.selected = selected;
        this.selecting = selecting;
        this.favourite = favourite;
        pictures = Collections.singletonList(video.uri);
    }

    /** A folder. */
    Row(Video first, List<Video> in, long bytes, int fresh) {
        video = first;
        count = in.size();
        this.bytes = bytes;
        this.fresh = fresh;
        watched = 0;
        selected = selecting = favourite = false;
        pictures = new ArrayList<>();
        for (Video v : in.subList(0, Math.min(4, count))) pictures.add(v.uri);
    }

    boolean isFolder() { return count > 0; }
}
