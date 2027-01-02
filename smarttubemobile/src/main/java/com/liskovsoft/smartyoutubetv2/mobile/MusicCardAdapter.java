package com.liskovsoft.smartyoutubetv2.mobile;

import android.graphics.Outline;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;

import java.util.ArrayList;
import java.util.List;

/**
 * Tarjetas cuadradas (mismo diseño que las filas de la sección Música) de listas y álbumes; en la página de un género
 * también canciones y videos. En rejilla ocupan todo el ancho de su columna.
 */
final class MusicCardAdapter extends RecyclerView.Adapter<MusicCardAdapter.Holder> {
    List<Video> items = new ArrayList<>();
    private final MusicSearchAdapter.Listener mListener;
    private final boolean mGrid;
    private final boolean mPlaysVideos; // tocar una con video la reproduce en vez de abrirla como lista
    private int mSize; // en rejilla sale del ancho real de la columna
    private RecyclerView mParent;

    MusicCardAdapter(int size, boolean grid, boolean playsVideos, MusicSearchAdapter.Listener listener) {
        mSize = size;
        mGrid = grid;
        mPlaysVideos = playsVideos;
        mListener = listener;
    }

    @Override
    public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) {
        mParent = recyclerView;
    }

    // Ancho de columna menos los márgenes de la tarjeta (5dp a cada lado)
    private int columnSize() {
        int width = mParent.getWidth() - mParent.getPaddingLeft() - mParent.getPaddingRight();
        int columns = ((GridLayoutManager) mParent.getLayoutManager()).getSpanCount();
        return width / columns - 2 * Math.round(mParent.getResources().getDisplayMetrics().density * 5);
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ImageView thumb;
        final TextView title;
        final TextView subtitle;

        Holder(View v) {
            super(v);
            thumb = v.findViewById(R.id.music_card_thumb);
            title = v.findViewById(R.id.music_card_title);
            subtitle = v.findViewById(R.id.music_card_subtitle);
        }
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_music_card, parent, false);
        final float density = parent.getResources().getDisplayMetrics().density;
        RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                mGrid ? ViewGroup.LayoutParams.MATCH_PARENT : mSize, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (mGrid) {
            int gap = Math.round(density * 5);
            lp.setMargins(gap, gap, gap, gap);
        } else {
            lp.setMarginEnd(Math.round(density * 10));
        }
        view.setLayoutParams(lp);
        Holder holder = new Holder(view);
        final float radius = density * 8;
        holder.thumb.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
        holder.thumb.setClipToOutline(true);
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        final Video video = items.get(position);
        if (mGrid) {
            mSize = columnSize();
        }
        if (holder.thumb.getLayoutParams().height != mSize) {
            holder.thumb.getLayoutParams().height = mSize;
            holder.thumb.requestLayout();
        }
        holder.title.setText(video.getTitle());
        holder.subtitle.setText(video.getSecondTitle());
        Glide.with(holder.thumb)
                .load(video.getCardImageUrl())
                .override(mSize, mSize)
                .centerCrop()
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .into(holder.thumb);
        holder.itemView.setOnClickListener(v -> {
            if (mPlaysVideos && video.videoId != null) {
                mListener.onSong(video);
            } else {
                mListener.onList(video);
            }
        });
        holder.itemView.setOnLongClickListener(v -> {
            mListener.onLongClick(video);
            return true;
        });
    }

    @Override
    public void onViewRecycled(@NonNull Holder holder) {
        Glide.with(holder.thumb).clear(holder.thumb);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }
}
