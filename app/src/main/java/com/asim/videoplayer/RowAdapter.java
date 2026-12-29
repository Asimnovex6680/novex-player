package com.asim.videoplayer;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

final class RowAdapter extends ListAdapter<Row, RowAdapter.Holder> {
    interface Clicks {
        void open(Row row);
        void menu(Row row);
        void hold(Row row);
    }

    private static final DiffUtil.ItemCallback<Row> DIFF = new DiffUtil.ItemCallback<Row>() {
        @Override public boolean areItemsTheSame(@NonNull Row a, @NonNull Row b) {
            if (a.isFolder() != b.isFolder()) return false;
            return a.isFolder() ? a.video.folderId == b.video.folderId : a.video.uri.equals(b.video.uri);
        }

        @Override public boolean areContentsTheSame(@NonNull Row a, @NonNull Row b) {
            return a.count == b.count && a.bytes == b.bytes && a.watched == b.watched
                    && a.fresh == b.fresh && a.selected == b.selected && a.selecting == b.selecting && a.favourite == b.favourite
                    && a.video.uri.equals(b.video.uri) && a.video.name.equals(b.video.name) && a.video.folder.equals(b.video.folder)
                    && a.video.duration == b.video.duration && a.video.width == b.video.width && a.video.height == b.video.height;
        }
    };

    private final Thumbs thumbs;
    private final Clicks clicks;
    boolean grid; // after a change the list needs the adapter set again
    private boolean hideTimes;

    RowAdapter(Thumbs thumbs, Clicks clicks) {
        super(DIFF);
        this.thumbs = thumbs;
        this.clicks = clicks;
    }

    void hideTimes(boolean on) {
        if (hideTimes == on) return;
        hideTimes = on;
        notifyItemRangeChanged(0, getItemCount());
    }

    final class Holder extends RecyclerView.ViewHolder {
        final ImageView thumb;
        final TextView name, sub, duration;
        final ProgressBar watched;
        final View more;

        Holder(View v) {
            super(v);
            thumb = v.findViewById(R.id.thumb);
            thumb.setClipToOutline(true);
            name = v.findViewById(R.id.name);
            sub = v.findViewById(R.id.sub);
            duration = v.findViewById(R.id.duration);
            watched = v.findViewById(R.id.watched);
            more = v.findViewById(R.id.more);
            v.setOnClickListener(x -> { Row r = row(); if (r != null) clicks.open(r); });
            v.setOnLongClickListener(x -> {
                Row r = row();
                if (r != null) clicks.hold(r);
                return true;
            });
            more.setOnClickListener(x -> { Row r = row(); if (r != null) clicks.menu(r); });
        }

        private Row row() {
            int p = getBindingAdapterPosition();
            return p < 0 ? null : getItem(p);
        }
    }

    @Override public int getItemViewType(int position) { return grid ? R.layout.item_grid : R.layout.item_row; }

    @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
        return new Holder(LayoutInflater.from(parent.getContext()).inflate(type, parent, false));
    }

    @Override public void onBindViewHolder(@NonNull Holder h, int position) {
        Row r = getItem(position);
        Video v = r.video;
        h.itemView.setActivated(r.selected);
        if (r.isFolder()) {
            h.thumb.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            h.thumb.setTag(null);
            h.thumb.setImageResource(v.folderId == Library.FAVOURITES ? R.drawable.ic_star : v.folderId == Library.UNFINISHED ? R.drawable.ic_history
                    : Library.isPlaylist(v.folderId) ? R.drawable.ic_playlist : R.drawable.ic_folder);
            h.name.setText(v.folder);
            h.sub.setText(r.count + (r.count == 1 ? " video  •  " : " videos  •  ") + Util.size(r.bytes)
                    + (r.fresh > 0 ? "  •  " + r.fresh + " new" : ""));
            h.duration.setVisibility(View.GONE);
            h.watched.setVisibility(View.GONE);
            h.more.setVisibility(Library.madeUp(v.folderId) && !Library.isPlaylist(v.folderId) ? View.GONE : View.VISIBLE);
            return;
        }
        h.thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbs.into(h.thumb, v.uri);
        h.name.setText(v.name);
        String res = v.height > 0 && v.width > 0 ? Math.min(v.width, v.height) + "p  •  " : "";
        h.sub.setText((r.favourite ? "★  " : "") + (r.watched < 0 ? "NEW  •  " : "") + res + Util.size(v.size));
        h.duration.setText(Util.time(v.duration));
        h.duration.setVisibility(v.duration > 0 && !hideTimes ? View.VISIBLE : View.GONE);
        h.watched.setVisibility(r.watched > 0 ? View.VISIBLE : View.GONE);
        h.watched.setProgress(Math.max(0, r.watched));
        h.more.setVisibility(r.selecting ? View.GONE : View.VISIBLE);
    }
}
