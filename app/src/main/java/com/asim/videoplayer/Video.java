package com.asim.videoplayer;

import android.net.Uri;

final class Video {
    final Uri uri;
    final String name, folder;
    final long folderId, duration, size, date;
    final int width, height;

    Video(Uri uri, String name, long folderId, String folder, long duration, long size, long date, int width, int height) {
        this.uri = uri;
        this.name = name;
        this.folderId = folderId;
        this.folder = folder;
        this.duration = duration;
        this.size = size;
        this.date = date;
        this.width = width;
        this.height = height;
    }
}
