package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.MultiTransformation;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.resource.bitmap.CenterCrop;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.mediaserviceinterfaces.data.ShortsSound;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.youtubeapi.service.YouTubeMediaItemService;

import java.util.ArrayList;
import java.util.List;

import io.reactivex.disposables.Disposable;

/**
 * Pantalla del sonido de un Short: portada, nombre, autor y cuadrícula de los Shorts que lo usan. Es una vista sobre el
 * reproductor (no una Activity) para que el Short quede donde estaba. Se crea al abrir y se suelta entera al cerrar;
 * pausar, reanudar y abrir el Short elegido es cosa de ShortsController.
 */
class ShortsSoundScreen {
    interface Listener {
        void onPick(List<Video> videos, int index);
        void onBack();
    }

    private static final int MIN_COLUMNS = 3;
    private static final int COLUMN_DP = 130; // acostado (más ancho) entran más columnas
    private static final int TYPE_HEADER = 0;
    private static final int TYPE_STATUS = 1; // cargando o error, mientras no hay videos
    private static final int TYPE_VIDEO = 2;

    private final ViewGroup mParent;
    private final ShortsSound mSound;
    private final Listener mListener;
    private final View mView;
    private final RecyclerView mList;
    private final GridLayoutManager mLayoutManager;
    private final Adapter mAdapter = new Adapter();
    private final ArrayList<Video> mVideos = new ArrayList<>();
    private boolean mFailed;
    private Disposable mAction;

    ShortsSoundScreen(ViewGroup parent, ShortsSound sound, Listener listener) {
        mParent = parent;
        mSound = sound;
        mListener = listener;
        Context context = parent.getContext();
        mView = LayoutInflater.from(context).inflate(R.layout.view_shorts_sound, parent, false);
        mView.findViewById(R.id.sound_back).setOnClickListener(v -> mListener.onBack());
        mList = mView.findViewById(R.id.sound_list);
        mLayoutManager = new GridLayoutManager(context, columns(context));
        mLayoutManager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                return mAdapter.getItemViewType(position) == TYPE_VIDEO ? 1 : mLayoutManager.getSpanCount();
            }
        });
        mList.setLayoutManager(mLayoutManager);
        mList.setAdapter(mAdapter);
        parent.addView(mView);
        load();
    }

    /** Al girar cambian las columnas y el alto de las tarjetas. */
    void relayout() {
        mLayoutManager.setSpanCount(columns(mView.getContext()));
        mList.setAdapter(mAdapter); // recrea las tarjetas con la medida nueva
    }

    void close() {
        RxHelper.disposeActions(mAction);
        mList.setAdapter(null); // pasa por onViewRecycled: Glide suelta las imágenes
        mParent.removeView(mView);
    }

    private static int columns(Context context) {
        return Math.max(MIN_COLUMNS, context.getResources().getConfiguration().screenWidthDp / COLUMN_DP);
    }

    private void load() {
        RxHelper.disposeActions(mAction);
        mFailed = false;
        mAdapter.notifyDataSetChanged();
        mAction = YouTubeMediaItemService.instance().getShortsSoundVideosObserve(mSound.getVideosToken()).subscribe(
                this::show,
                error -> {
                    mFailed = true;
                    mAdapter.notifyDataSetChanged();
                });
    }

    private void show(List<MediaItem> items) {
        mVideos.clear();
        for (MediaItem item : items) {
            mVideos.add(Video.from(item));
        }
        mAdapter.notifyDataSetChanged();
    }

    private static void loadImage(ImageView view, String url, int width, int height, int radiusDp) {
        int radius = Math.round(radiusDp * view.getResources().getDisplayMetrics().density);
        Glide.with(view)
                .load(url)
                .override(width, height)
                .transform(new MultiTransformation<>(new CenterCrop(), new RoundedCorners(radius)))
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .into(view);
    }

    private class Adapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override
        public int getItemCount() {
            return 1 + (mVideos.isEmpty() ? 1 : mVideos.size());
        }

        @Override
        public int getItemViewType(int position) {
            return position == 0 ? TYPE_HEADER : mVideos.isEmpty() ? TYPE_STATUS : TYPE_VIDEO;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            int layout = viewType == TYPE_HEADER ? R.layout.item_sound_header
                    : viewType == TYPE_STATUS ? R.layout.item_sound_status : R.layout.item_sound_video;
            View view = LayoutInflater.from(parent.getContext()).inflate(layout, parent, false);
            return new RecyclerView.ViewHolder(view) {};
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            View view = holder.itemView;
            switch (holder.getItemViewType()) {
                case TYPE_HEADER:
                    ((TextView) view.findViewById(R.id.sound_name)).setText(mSound.getName());
                    ((TextView) view.findViewById(R.id.sound_author)).setText(mSound.getAuthor());
                    ImageView cover = view.findViewById(R.id.sound_cover);
                    int size = cover.getLayoutParams().width;
                    String url = mSound.getCoverUrl() != null ? mSound.getCoverUrl() : mSound.getIconUrl();
                    loadImage(cover, url, size, size, 8);
                    break;
                case TYPE_STATUS:
                    view.findViewById(R.id.sound_loading).setVisibility(mFailed ? View.GONE : View.VISIBLE);
                    view.findViewById(R.id.sound_error).setVisibility(mFailed ? View.VISIBLE : View.GONE);
                    View retry = view.findViewById(R.id.sound_retry);
                    retry.setVisibility(mFailed ? View.VISIBLE : View.GONE);
                    retry.setOnClickListener(v -> load());
                    break;
                default:
                    bindVideo(view, position - 1);
                    break;
            }
        }

        private void bindVideo(View view, int index) {
            Video video = mVideos.get(index);
            int width = mList.getWidth() / mLayoutManager.getSpanCount();
            int height = width * 16 / 9;
            ViewGroup.LayoutParams params = view.getLayoutParams();
            if (params.height != height) {
                params.height = height;
                view.setLayoutParams(params);
            }
            loadImage(view.findViewById(R.id.sound_video_thumb), video.getCardImageUrl(), width, height, 6);
            ((TextView) view.findViewById(R.id.sound_video_views)).setText(video.secondTitle);
            view.setContentDescription(video.getTitle());
            view.setOnClickListener(v -> mListener.onPick(mVideos, index));
        }

        @Override
        public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
            ImageView image = holder.itemView.findViewById(holder.getItemViewType() == TYPE_HEADER
                    ? R.id.sound_cover : R.id.sound_video_thumb);
            if (image != null) {
                Glide.with(image).clear(image);
            }
        }
    }
}
