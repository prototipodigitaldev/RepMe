package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.graphics.Outline;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;

import java.util.ArrayList;
import java.util.List;

/**
 * Resultados del buscador cuando se abre desde Música, todo en un solo RecyclerView vertical:
 * canal del artista, fila de Listas, fila de Álbumes, título «Canciones» y las canciones (filas compactas).
 * Cada sección es opcional: si está vacía no ocupa ninguna posición. Llegan por separado (tres búsquedas en paralelo),
 * por eso se avisa con inserciones puntuales y no con notifyDataSetChanged, para que no haya saltos.
 */
final class MusicSearchAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    interface Listener {
        void onArtist(Video channel);

        /** Una lista o un álbum de las filas horizontales. */
        void onList(Video list);

        void onSong(Video song);

        void onLongClick(Video video);
    }

    private static final int T_ARTIST = 0;
    private static final int T_LISTS = 1;
    private static final int T_ALBUMS = 2;
    private static final int T_HEADER = 3;
    private static final int T_SONG = 4;

    private final List<Video> mSongs;
    private final Listener mListener;
    private final List<Video> mLists = new ArrayList<>();
    private final List<Video> mAlbums = new ArrayList<>();
    private Video mArtist;
    // Las dos filas horizontales comparten tarjetas: un solo pool
    private final RecyclerView.RecycledViewPool mCardPool = new RecyclerView.RecycledViewPool();
    private final int mCardSize;
    private final int mThumbPx;
    private final int mArtistPx;

    MusicSearchAdapter(List<Video> songs, int screenWidth, float density, Listener listener) {
        mSongs = songs;
        mListener = listener;
        mCardSize = Math.round(screenWidth * 0.37f); // se ven 2 y media, como en la sección Música
        mThumbPx = Math.round(48 * density);
        mArtistPx = Math.round(72 * density);
    }

    // ---- Secciones ----

    void setArtist(Video artist) {
        boolean had = mArtist != null;
        mArtist = artist;
        if (artist == null && !had) {
            return;
        }
        if (!had) {
            notifyItemInserted(0);
        } else if (artist == null) {
            notifyItemRemoved(0);
        } else {
            notifyItemChanged(0);
        }
    }

    void setLists(List<Video> lists) {
        // Lo que ya está en Álbumes no se repite en Listas
        setRow(mLists, withoutDuplicates(lists, mAlbums), mArtist != null ? 1 : 0);
    }

    void setAlbums(List<Video> albums) {
        int artistPos = mArtist != null ? 1 : 0;
        List<Video> rest = withoutDuplicates(mLists, albums);
        if (rest.size() != mLists.size()) {
            setRow(mLists, rest, artistPos);
        }
        setRow(mAlbums, albums, artistPos + (mLists.isEmpty() ? 0 : 1));
    }

    /** Copia de items sin los que tienen la misma lista (playlistId) que alguno de other. */
    private static List<Video> withoutDuplicates(List<Video> items, List<Video> other) {
        List<Video> out = new ArrayList<>(items.size());
        outer:
        for (Video v : items) {
            if (v.playlistId != null) {
                for (Video o : other) {
                    if (v.playlistId.equals(o.playlistId)) {
                        continue outer;
                    }
                }
            }
            out.add(v);
        }
        return out;
    }

    private void setRow(List<Video> target, List<Video> items, int position) {
        boolean had = !target.isEmpty();
        target.clear();
        target.addAll(items);
        if (!had && !target.isEmpty()) {
            notifyItemInserted(position);
        } else if (had && target.isEmpty()) {
            notifyItemRemoved(position);
        } else if (had) {
            notifyItemChanged(position);
        }
    }

    /** Nueva búsqueda: se vacían las secciones (las canciones las vacía quien llama en su lista). */
    @SuppressWarnings("NotifyDataSetChanged")
    void clearSections() {
        mArtist = null;
        mLists.clear();
        mAlbums.clear();
        notifyDataSetChanged();
    }

    /** Se vació la lista de canciones. */
    @SuppressWarnings("NotifyDataSetChanged")
    void onSongsCleared() {
        notifyDataSetChanged();
    }

    /** Se agregaron {@code added} canciones al final de la lista (ya están en ella). */
    void onSongsAdded(int added) {
        int oldSize = mSongs.size() - added;
        if (oldSize == 0) {
            // Aparece también el título «Canciones»
            notifyItemRangeInserted(songsHeaderPos(), added + 1);
        } else {
            notifyItemRangeInserted(songsHeaderPos() + 1 + oldSize, added);
        }
    }

    private int songsHeaderPos() {
        return (mArtist != null ? 1 : 0) + (mLists.isEmpty() ? 0 : 1) + (mAlbums.isEmpty() ? 0 : 1);
    }

    // ---- Adaptador ----

    @Override
    public int getItemCount() {
        return songsHeaderPos() + (mSongs.isEmpty() ? 0 : 1 + mSongs.size());
    }

    @Override
    public int getItemViewType(int position) {
        int p = position;
        if (mArtist != null) {
            if (p == 0) {
                return T_ARTIST;
            }
            p--;
        }
        if (!mLists.isEmpty()) {
            if (p == 0) {
                return T_LISTS;
            }
            p--;
        }
        if (!mAlbums.isEmpty()) {
            if (p == 0) {
                return T_ALBUMS;
            }
            p--;
        }
        return p == 0 ? T_HEADER : T_SONG;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        switch (viewType) {
            case T_ARTIST:
                return new ArtistHolder(inflater.inflate(R.layout.item_search_artist, parent, false));
            case T_LISTS:
            case T_ALBUMS:
                return new RowHolder(inflater.inflate(R.layout.item_music_row, parent, false));
            case T_HEADER:
                TextView header = (TextView) inflater.inflate(R.layout.item_search_header, parent, false);
                header.setText(R.string.mobile_msearch_songs);
                return new RecyclerView.ViewHolder(header) { };
            default:
                return new SongHolder(inflater.inflate(R.layout.item_search_song, parent, false));
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (holder instanceof ArtistHolder) {
            bindArtist((ArtistHolder) holder);
        } else if (holder instanceof RowHolder) {
            boolean lists = holder.getItemViewType() == T_LISTS;
            RowHolder h = (RowHolder) holder;
            h.title.setText(lists ? R.string.mobile_msearch_lists : R.string.mobile_msearch_albums);
            h.cards.items = lists ? mLists : mAlbums;
            h.cards.notifyDataSetChanged();
        } else if (holder instanceof SongHolder) {
            // Primera canción = posición del título + 1
            bindSong((SongHolder) holder, mSongs.get(position - songsHeaderPos() - 1));
        }
    }

    @Override
    public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
        // Se cancela la carga de imagen pendiente de la vista que se recicla
        if (holder instanceof ArtistHolder) {
            Glide.with(((ArtistHolder) holder).photo).clear(((ArtistHolder) holder).photo);
        } else if (holder instanceof SongHolder) {
            Glide.with(((SongHolder) holder).thumb).clear(((SongHolder) holder).thumb);
        }
    }

    private void bindArtist(ArtistHolder h) {
        final Video channel = mArtist;
        h.name.setText(channel.getTitle());
        CharSequence subs = channel.getSecondTitle();
        // La API entrega el texto armado en inglés («2.26M subscribers»): solo se cambia la palabra al idioma de la app
        Context context = h.itemView.getContext();
        h.subs.setText(subs != null ? subs.toString()
                .replace(" subscribers", " " + context.getString(R.string.mobile_subscribers_word))
                .replace(" subscriber", " " + context.getString(R.string.mobile_subscriber_word)) : null);
        Glide.with(h.photo)
                .load(channel.getCardImageUrl())
                .override(mArtistPx, mArtistPx)
                .circleCrop()
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .into(h.photo);
        h.itemView.setOnClickListener(v -> mListener.onArtist(channel));
        h.itemView.setOnLongClickListener(null);
    }

    private void bindSong(SongHolder h, Video song) {
        h.title.setText(SongRow.songTitle(h.itemView.getContext(), song));
        String artist = SongRow.songSubtitle(song); // solo el artista, sin vistas ni fecha
        boolean noArtist = artist == null || artist.isEmpty() || "null".equals(artist);
        if (noArtist) {
            // Sin artista (Shorts, etc.): se oculta la línea en vez de mostrar «Canción» sola
            h.subtitle.setVisibility(View.GONE);
        } else {
            h.subtitle.setVisibility(View.VISIBLE);
            h.subtitle.setText(h.itemView.getContext().getString(R.string.mobile_msearch_song) + " • " + artist);
        }
        Glide.with(h.thumb)
                .load(song.getCardImageUrl())
                .override(mThumbPx, mThumbPx)
                .centerCrop()
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .into(h.thumb);
        h.itemView.setOnClickListener(v -> mListener.onSong(song));
        h.more.setOnClickListener(v -> mListener.onLongClick(song));
        h.itemView.setOnLongClickListener(v -> {
            mListener.onLongClick(song);
            return true;
        });
    }

    private static final class ArtistHolder extends RecyclerView.ViewHolder {
        final ImageView photo;
        final TextView name;
        final TextView subs;

        ArtistHolder(View v) {
            super(v);
            photo = v.findViewById(R.id.artist_photo);
            name = v.findViewById(R.id.artist_name);
            subs = v.findViewById(R.id.artist_subs);
        }
    }

    private static final class SongHolder extends RecyclerView.ViewHolder {
        final ImageView thumb;
        final TextView title;
        final TextView subtitle;
        final ImageButton more;

        SongHolder(View v) {
            super(v);
            thumb = v.findViewById(R.id.song_thumb);
            title = v.findViewById(R.id.song_title);
            subtitle = v.findViewById(R.id.song_subtitle);
            more = v.findViewById(R.id.song_row_more);
            final float radius = v.getResources().getDisplayMetrics().density * 6;
            thumb.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                }
            });
            thumb.setClipToOutline(true);
        }
    }

    private final class RowHolder extends RecyclerView.ViewHolder {
        final TextView title;
        final CardAdapter cards = new CardAdapter();

        RowHolder(View v) {
            super(v);
            title = v.findViewById(R.id.music_row_title);
            RecyclerView list = v.findViewById(R.id.music_row_list);
            list.setLayoutManager(new LinearLayoutManager(v.getContext(), LinearLayoutManager.HORIZONTAL, false));
            list.setRecycledViewPool(mCardPool);
            list.setAdapter(cards);
        }
    }

    /** Tarjeta cuadrada de una lista o álbum (mismo diseño que las filas de la sección Música). */
    private final class CardAdapter extends RecyclerView.Adapter<CardAdapter.Holder> {
        List<Video> items = new ArrayList<>();

        final class Holder extends RecyclerView.ViewHolder {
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
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(mCardSize, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(Math.round(density * 10));
            view.setLayoutParams(lp);
            Holder holder = new Holder(view);
            holder.thumb.getLayoutParams().height = mCardSize;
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
            holder.title.setText(video.getTitle());
            holder.subtitle.setText(video.getSecondTitle());
            Glide.with(holder.thumb)
                    .load(video.getCardImageUrl())
                    .override(mCardSize, mCardSize)
                    .centerCrop()
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .into(holder.thumb);
            holder.itemView.setOnClickListener(v -> mListener.onList(video));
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
}
