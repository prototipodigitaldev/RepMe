package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.reactivex.disposables.CompositeDisposable;
import io.reactivex.disposables.Disposable;
import io.reactivex.Scheduler;
import io.reactivex.Single;
import io.reactivex.schedulers.Schedulers;

/**
 * Lo que muestra el buscador de Música con el campo vacío: las tarjetas de géneros y, encima, la página del género que
 * se toca. Lo maneja SearchFragment; las respuestas tardías se sueltan con su suscripción.
 */
final class MusicGenreScreen implements GenreCovers.Listener {
    // Colores de las tarjetas, por posición: los de la PC
    private static final int[] COLORS = {0xFFD0104C, 0xFF006450, 0xFF8400E7, 0xFF1E3264, 0xFFB05500, 0xFF477591,
            0xFF7358A8, 0xFF117A09, 0xFFC4310C, 0xFF503750, 0xFF8C4A32};
    // El módulo no trae RxAndroid
    private static final Scheduler MAIN = Schedulers.from(new Handler(Looper.getMainLooper())::post);

    private final Context mContext;
    private final MusicSearchAdapter.Listener mListener;
    private final View mCards;
    private final RecyclerView mCardList;
    private final Status mCardStatus;
    private final View mPage;
    private final RecyclerView mPageList;
    private final Status mPageStatus;
    private final View mInput;
    private final TextView mTitle;
    private final CardsAdapter mCardsAdapter = new CardsAdapter();
    private final CompositeDisposable mListBag = new CompositeDisposable();
    @Nullable
    private Disposable mPageRequest;
    @Nullable
    private MusicCardAdapter mGridAdapter; // solo en la página de un género propio
    private final GridLayoutManager mCardsLayout;
    // Paginado de esa rejilla: lo que sigue (null: no hay más) y el pedido en curso
    @Nullable
    private String mNext;
    @Nullable
    private Disposable mMoreRequest;
    private boolean mLoaded;
    private boolean mLoading;
    private boolean mResumed;

    /** onDrag: al arrastrar las tarjetas (el teclado estorba). */
    MusicGenreScreen(View root, MusicSearchAdapter.Listener listener, Runnable onDrag) {
        mContext = root.getContext();
        mListener = listener;
        mCards = root.findViewById(R.id.search_categories);
        mCardList = root.findViewById(R.id.genre_cards);
        mCardStatus = new Status(root.findViewById(R.id.genre_cards_status), this::loadList);
        mPage = root.findViewById(R.id.search_genre);
        mPageList = root.findViewById(R.id.genre_page);
        mPageStatus = new Status(root.findViewById(R.id.genre_page_status), null);
        mInput = root.findViewById(R.id.search_input);
        mTitle = root.findViewById(R.id.search_genre_title);

        mCardsLayout = new GridLayoutManager(mContext, columns());
        mCardsLayout.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                return mCardsAdapter.getItemViewType(position) == 0 ? mCardsLayout.getSpanCount() : 1;
            }
        });
        mCardList.setLayoutManager(mCardsLayout);
        mCardList.setAdapter(mCardsAdapter);
        mCardList.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                    onDrag.run();
                }
            }
        });
        mPageList.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy > 0 && mGridAdapter != null
                        && ((GridLayoutManager) rv.getLayoutManager()).findLastVisibleItemPosition()
                        >= mGridAdapter.getItemCount() - 7) {
                    loadMore();
                }
            }
        });
        GenreCovers.attach(mContext, this);
    }

    /** Las tarjetas solo se ven con el campo vacío; al escribir se suelta también la página abierta. */
    void show(boolean show) {
        if (!show) {
            close();
        }
        mCards.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show && !mLoaded && !mLoading) {
            loadList();
        }
        updateCovers();
    }

    void setResumed(boolean resumed) {
        mResumed = resumed;
        updateCovers();
    }

    void destroy() {
        mListBag.clear();
        cancelPage();
        GenreCovers.detach(this);
    }

    // Al girar cambian las columnas; el LayoutManager conserva la posición
    @SuppressWarnings("NotifyDataSetChanged")
    void onConfigurationChanged() {
        mCardsLayout.setSpanCount(columns());
        mCardsAdapter.notifyDataSetChanged(); // las carátulas se piden del tamaño nuevo
        if (mGridAdapter != null) {
            ((GridLayoutManager) mPageList.getLayoutManager()).setSpanCount(columns());
            mGridAdapter.notifyDataSetChanged();
        }
    }

    private int columns() {
        return mContext.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE ? 4 : 2;
    }

    private void updateCovers() {
        GenreCovers.setActive(mResumed && mCards.getVisibility() == View.VISIBLE && mPage.getVisibility() != View.VISIBLE);
    }

    private void loadList() {
        mLoading = true;
        mCardStatus.loading();
        mListBag.add(Single.fromCallable(() -> {
            List<MusicGenres.Section> sections = MusicGenres.list(mContext);
            return sections != null ? sections : new ArrayList<MusicGenres.Section>();
        }).subscribeOn(Schedulers.io()).observeOn(MAIN).subscribe(sections -> {
            mLoading = false;
            if (sections.isEmpty()) {
                mCardStatus.error();
                return;
            }
            mLoaded = true;
            mCardStatus.hide();
            mCardsAdapter.set(sections);
        }, error -> {
            mLoading = false;
            mCardStatus.error();
        }));
    }

    // ---- Página de un género ----

    boolean isOpen() {
        return mPage.getVisibility() == View.VISIBLE;
    }

    /** Vuelve a las tarjetas, que siguen donde estaban. */
    void close() {
        if (!isOpen()) {
            return;
        }
        cancelPage();
        mPage.setVisibility(View.GONE);
        mPageList.setAdapter(null);
        mGridAdapter = null;
        mCardList.setVisibility(View.VISIBLE);
        mTitle.setVisibility(View.GONE);
        mInput.setVisibility(View.VISIBLE);
        updateCovers();
    }

    private void open(MusicGenres.Genre genre) {
        mPage.setVisibility(View.VISIBLE);
        mCardList.setVisibility(View.INVISIBLE);
        mInput.setVisibility(View.GONE);
        mTitle.setText(genre.name);
        mTitle.setVisibility(View.VISIBLE);
        updateCovers();
        load(genre);
    }

    private void cancelPage() {
        if (mPageRequest != null) {
            mPageRequest.dispose();
            mPageRequest = null;
        }
        if (mMoreRequest != null) {
            mMoreRequest.dispose();
            mMoreRequest = null;
        }
        mNext = null;
    }

    private void load(MusicGenres.Genre genre) {
        cancelPage();
        mPageStatus.retry = () -> load(genre);
        mPageStatus.loading();
        final String hl = MusicGenres.hl(mContext);
        mPageRequest = Single.fromCallable(() -> {
            List<MusicGenres.Row> rows = MusicGenres.page(genre, hl, null);
            return rows != null ? rows : new ArrayList<MusicGenres.Row>();
        }).subscribeOn(Schedulers.io()).observeOn(MAIN)
                .subscribe(this::showPage, error -> mPageStatus.error());
    }

    // Una petición a la vez; si falla o no trae nada nuevo, no se insiste
    private void loadMore() {
        if (mNext == null || mMoreRequest != null) {
            return;
        }
        final String token = mNext;
        final String hl = MusicGenres.hl(mContext);
        mNext = null;
        mMoreRequest = Single.fromCallable(() -> MusicGenres.more(token, hl))
                .subscribeOn(Schedulers.io()).observeOn(MAIN)
                .subscribe(this::addPage, error -> mMoreRequest = null); // Rx no admite null: un fallo llega como error
    }

    private void addPage(MusicGenres.Row row) {
        mMoreRequest = null;
        List<Video> items = mGridAdapter.items;
        Set<String> ids = new HashSet<>();
        for (Video v : items) {
            ids.add(v.playlistId);
        }
        int start = items.size();
        for (Video v : row.items) {
            if (ids.add(v.playlistId)) {
                items.add(v);
            }
        }
        if (items.size() > start) {
            mNext = row.next;
            mGridAdapter.notifyItemRangeInserted(start, items.size() - start);
        }
    }

    private void showPage(List<MusicGenres.Row> rows) {
        if (rows.isEmpty()) {
            mPageStatus.error();
            return;
        }
        mPageStatus.hide();
        if (rows.get(0).title == null) {
            mGridAdapter = new MusicCardAdapter(0, true, true, mListener);
            mGridAdapter.items = rows.get(0).items;
            mNext = rows.get(0).next;
            mPageList.setLayoutManager(new GridLayoutManager(mContext, columns()));
            mPageList.setPadding(dp(11), 0, dp(11), dp(8));
            mPageList.setAdapter(mGridAdapter);
        } else {
            mPageList.setLayoutManager(new LinearLayoutManager(mContext));
            mPageList.setPadding(0, 0, 0, dp(8));
            mPageList.setAdapter(new RowsAdapter(rows));
        }
    }

    private int dp(int value) {
        return Math.round(value * mContext.getResources().getDisplayMetrics().density);
    }

    // ---- Carátulas ----

    @Override
    public void onCover(String genreId, String url) {
        for (int i = 0; i < mCardList.getChildCount(); i++) {
            RecyclerView.ViewHolder holder = mCardList.getChildViewHolder(mCardList.getChildAt(i));
            if (holder instanceof CardHolder && genreId.equals(((CardHolder) holder).genre.id)) {
                loadCover(((CardHolder) holder).card, url);
            }
        }
    }

    // Se pide a Google la imagen del tamaño de la carátula, no la original
    private void loadCover(GenreCardView card, String url) {
        int width = mCardList.getWidth() > 0 ? mCardList.getWidth() : mContext.getResources().getDisplayMetrics().widthPixels;
        int px = Math.round(width / mCardsLayout.getSpanCount() * 0.38f);
        int options = url.lastIndexOf('=');
        if (options > 0 && url.contains(".googleusercontent.com/") && url.startsWith("=w", options)) {
            url = url.substring(0, options) + "=w" + px + "-h" + px + "-l90-rj";
        }
        Glide.with(card.cover)
                .load(url)
                .override(px, px)
                .centerCrop()
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .into(card.cover);
    }

    // ---- Adaptadores ----

    private final class CardHolder extends RecyclerView.ViewHolder {
        final GenreCardView card;
        MusicGenres.Genre genre;

        CardHolder(GenreCardView card) {
            super(card);
            this.card = card;
            card.setOnClickListener(v -> open(genre));
        }
    }

    /** Encabezado de sección (texto) o tarjeta de género. */
    private final class CardsAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final List<Object> mEntries = new ArrayList<>();
        private final List<Integer> mColors = new ArrayList<>();

        @SuppressWarnings("NotifyDataSetChanged")
        void set(List<MusicGenres.Section> sections) {
            mEntries.clear();
            mColors.clear();
            int n = 0;
            for (MusicGenres.Section section : sections) {
                mEntries.add(section.title);
                mColors.add(0);
                for (MusicGenres.Genre genre : section.items) {
                    mEntries.add(genre);
                    mColors.add(COLORS[n++ % COLORS.length]);
                }
            }
            notifyDataSetChanged();
        }

        @Override
        public int getItemCount() {
            return mEntries.size();
        }

        @Override
        public int getItemViewType(int position) {
            return mEntries.get(position) instanceof String ? 0 : 1;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == 0) {
                View header = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_search_header, parent, false);
                header.setPadding(dp(6), dp(12), dp(6), dp(6));
                return new RecyclerView.ViewHolder(header) { };
            }
            GenreCardView card = new GenreCardView(parent.getContext());
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(dp(6), dp(6), dp(6), dp(6));
            card.setLayoutParams(lp);
            return new CardHolder(card);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            Object entry = mEntries.get(position);
            if (!(holder instanceof CardHolder)) {
                ((TextView) holder.itemView).setText((String) entry);
                return;
            }
            CardHolder h = (CardHolder) holder;
            h.genre = (MusicGenres.Genre) entry;
            h.card.setBackgroundColor(mColors.get(position));
            h.card.name.setText(h.genre.name);
            h.card.setContentDescription(h.genre.name);
            String url = GenreCovers.known(mContext, h.genre.id);
            if (url != null && !url.isEmpty()) {
                loadCover(h.card, url);
            } else {
                Glide.with(h.card.cover).clear(h.card.cover);
            }
        }

        // La carátula se pide solo con la tarjeta a la vista
        @Override
        public void onViewAttachedToWindow(@NonNull RecyclerView.ViewHolder holder) {
            if (holder instanceof CardHolder && GenreCovers.known(mContext, ((CardHolder) holder).genre.id) == null) {
                GenreCovers.want(((CardHolder) holder).genre);
            }
        }

        @Override
        public void onViewDetachedFromWindow(@NonNull RecyclerView.ViewHolder holder) {
            if (holder instanceof CardHolder) {
                GenreCovers.drop(((CardHolder) holder).genre);
            }
        }

        @Override
        public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
            if (holder instanceof CardHolder) {
                Glide.with(((CardHolder) holder).card.cover).clear(((CardHolder) holder).card.cover);
            }
        }
    }

    /** Las filas de YouTube de un género: título y carrusel. */
    private final class RowsAdapter extends RecyclerView.Adapter<RowHolder> {
        private final List<MusicGenres.Row> mRows;
        private final RecyclerView.RecycledViewPool mPool = new RecyclerView.RecycledViewPool();
        // Se ven 2 tarjetas y media en vertical, como en los resultados; sobre el lado corto, para que al girar no crezcan
        private final int mSize = Math.round(Math.min(mContext.getResources().getDisplayMetrics().widthPixels,
                mContext.getResources().getDisplayMetrics().heightPixels) * 0.37f);

        RowsAdapter(List<MusicGenres.Row> rows) {
            mRows = rows;
        }

        @NonNull
        @Override
        public RowHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            RowHolder holder = new RowHolder(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_music_row, parent, false), new MusicCardAdapter(mSize, false, true, mListener));
            holder.list.setRecycledViewPool(mPool);
            return holder;
        }

        @SuppressWarnings("NotifyDataSetChanged")
        @Override
        public void onBindViewHolder(@NonNull RowHolder holder, int position) {
            holder.title.setText(mRows.get(position).title);
            holder.cards.items = mRows.get(position).items;
            holder.cards.notifyDataSetChanged();
            holder.list.scrollToPosition(0);
        }

        @Override
        public int getItemCount() {
            return mRows.size();
        }
    }

    private static final class RowHolder extends RecyclerView.ViewHolder {
        final TextView title;
        final RecyclerView list;
        final MusicCardAdapter cards;

        RowHolder(View v, MusicCardAdapter cards) {
            super(v);
            this.cards = cards;
            title = v.findViewById(R.id.music_row_title);
            list = v.findViewById(R.id.music_row_list);
            list.setLayoutManager(new LinearLayoutManager(v.getContext(), LinearLayoutManager.HORIZONTAL, false));
            list.setAdapter(cards);
        }
    }

    /** Indicador de carga o aviso con Reintentar. */
    private static final class Status {
        private final View mRoot;
        private final View mProgress;
        private final TextView mMessage;
        private final View mButton;
        Runnable retry;

        Status(View root, @Nullable Runnable retry) {
            mRoot = root;
            mProgress = root.findViewById(R.id.genre_status_progress);
            mMessage = root.findViewById(R.id.genre_status_text);
            mButton = root.findViewById(R.id.genre_status_retry);
            this.retry = retry;
            mButton.setOnClickListener(v -> this.retry.run());
        }

        void loading() {
            mRoot.setVisibility(View.VISIBLE);
            mProgress.setVisibility(View.VISIBLE);
            mMessage.setVisibility(View.GONE);
            mButton.setVisibility(View.GONE);
        }

        void error() {
            mRoot.setVisibility(View.VISIBLE);
            mProgress.setVisibility(View.GONE);
            mMessage.setText(SongDownloads.isConnected(mRoot.getContext())
                    ? R.string.mobile_genres_error : R.string.mobile_download_no_network);
            mMessage.setVisibility(View.VISIBLE);
            mButton.setVisibility(View.VISIBLE);
        }

        void hide() {
            mRoot.setVisibility(View.GONE);
        }
    }
}
