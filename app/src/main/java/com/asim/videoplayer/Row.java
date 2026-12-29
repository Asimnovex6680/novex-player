package com.asim.videoplayer;

/** One line on the main screen: a video, or a folder shown by its first video. */
final class Row {
    final Video video;
    final int count; // videos in the folder, 0 for a plain video
    final long bytes;
    final int watched;
    final int fresh; // videos in the folder never opened
    final boolean selected, selecting, favourite;

    Row(Video video, int count, long bytes, int watched, int fresh, boolean selected, boolean selecting, boolean favourite) {
        this.video = video;
        this.count = count;
        this.bytes = bytes;
        this.watched = watched;
        this.fresh = fresh;
        this.selected = selected;
        this.selecting = selecting;
        this.favourite = favourite;
    }

    boolean isFolder() { return count > 0; }
}
