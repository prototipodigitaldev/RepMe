package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.ContentUris;
import android.content.Context;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ListUpdateCallback;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.SimpleItemAnimator;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.FutureTarget;
import com.liskovsoft.googlecommon.common.helpers.ServiceHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerConstants;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.VideoActionPresenter;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import io.reactivex.schedulers.Schedulers;

/**
 * Canciones descargadas: capa dentro de BrowseFragment (downloads_frame). En la misma vista: el primer nivel (pestañas
 * «Artistas» y «Listas»), los discos y canciones sueltas de un artista, y las canciones de un disco o de una lista.
 * Se arma desde SongIndex y SongLists al mostrarse y cuando cambia una descarga; no necesita internet. En el primer
 * nivel, arriba va la sección de lo que se está bajando (SongQueue): título, recuadro, las canciones que faltan, la
 * fila que las despliega si son muchas y el título de lo ya descargado.
 */
public class DownloadsFragment extends Fragment {
    private static final int PORTRAIT_COLUMNS = 2;
    private static final int LANDSCAPE_COLUMNS = 4; // con 2, una tarjeta no cabría entera
    private static final int TYPE_CARD = 0;
    private static final int TYPE_SONG = 1;
    private static final int TYPE_HEADER = 2; // solo dentro de un disco
    private static final int TYPE_QUEUE = 3;
    private static final int TYPE_PENDING = 4;
    private static final int TYPE_MORE = 5;
    private static final int TYPE_SECTION = 6;
    private static final int TYPE_TABS = 7;
    private static final int TYPE_NO_LISTS = 8;
    private static final int TYPE_ARTIST = 9; // tarjeta redonda; tipo aparte para no reciclar formas cruzadas
    private static final int QUEUE_TOP_ROWS = 2; // título de sección y recuadro, antes de las canciones
    private static final int PENDING_ROWS = 3; // sin desplegar
    private static final long PROGRESS_MS = 1_000;
    // Aire de las tarjetas (dp): a los lados, el mismo que las pestañas y los títulos de sección
    private static final int CARD_SIDE = 12;
    private static final int CARD_GAP = 16;
    private static final int CARD_ROW_GAP = 20;
    private static final long SKIP_GUARD_MS = 500;

    private static final class Song {
        final String id;
        final SongIndex.Card card;

        Song(String id, SongIndex.Card card) {
            this.id = id;
            this.card = card;
        }
    }

    /** Un artista (con sus discos), un disco o una lista: lo que se muestra como tarjeta. */
    private static final class Group {
        final String key; // en minúsculas: «ABBA» y «Abba» son el mismo
        final String name;
        final List<Song> songs = new ArrayList<>(); // en el artista, todas; por fecha de descarga
        final List<Group> albums = new ArrayList<>(); // solo en el artista
        boolean playlist; // su color no sale de una carátula
        boolean artist; // su tarjeta es la foto del artista, no una carátula
        boolean unknown; // «Artista desconocido»: no hay a quién buscarle foto

        Group(String key, String name) {
            this.key = key;
            this.name = name;
        }
    }

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final Runnable mReload = this::reload;
    private final Runnable mQueueChanged = () -> {
        refreshQueue();
        reload();
    };
    // El avance no avisa: se consulta solo mientras se ve la barra de la canción que baja
    private final Runnable mProgress = new Runnable() {
        @Override
        public void run() {
            int row = busyRow();
            if (row < 0) {
                return;
            }
            RecyclerView.ViewHolder holder = mList.findViewHolderForAdapterPosition(row);
            if (holder instanceof Adapter.PendingHolder) {
                ((Adapter.PendingHolder) holder).bar.setProgress(SongDownloads.percent());
            }
            mMain.postDelayed(this, PROGRESS_MS);
        }
    };
    // Colores ya sacados de cada carátula, para no volver a decodificarla
    private static final LruCache<String, int[]> COLORS = new LruCache<>(64);
    private final Adapter mAdapter = new Adapter();
    private RecyclerView mList;
    private GridLayoutManager mLayoutManager;
    private TextView mTitle;
    private View mEmpty;
    private List<Group> mArtists; // null: cargando
    private List<Group> mLists = new ArrayList<>(); // la más reciente primero
    private boolean mListsTab;
    private String mListKey; // null: no se está dentro de una lista
    private String mArtistKey; // null: primer nivel
    private String mAlbumKey; // null: no se está dentro de un disco
    // Dónde quedó cada nivel de arriba, para volver al mismo sitio
    private final Parcelable[] mScroll = new Parcelable[2];
    // En el primer nivel las filas de la cola cambian mientras se está dentro de un artista: se recuerda la tarjeta
    // y no la posición. -1: arriba se veía la cola y sirve lo guardado
    private int mTopCard = -1;
    private int mTopOffset;
    private int mLoad; // descarta lecturas viejas
    private String mLoaded; // lo que hay en pantalla: si no cambió, no se redibuja
    private Map<String, Long> mDurations = Collections.emptyMap(); // videoId → ms
    private View mRoot;
    private String mCoverId; // de qué foto, carátula o lista es el degradado; null: fondo liso
    private Group mCoverGroup; // para rehacerlo si después llega la foto del artista
    private int mCoverToken; // descarta colores de una carátula anterior
    private SongQueue.Queue mQueue; // null: no hay lista en curso
    private boolean mExpanded;
    private long mSkippedAt;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.fragment_downloads, container, false);
        mRoot = root;
        mTitle = root.findViewById(R.id.downloads_title);
        mEmpty = root.findViewById(R.id.downloads_empty);
        mList = root.findViewById(R.id.downloads_list);
        mLayoutManager = new GridLayoutManager(requireContext(), columns(getResources().getConfiguration()));
        mLayoutManager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                return isCard(mAdapter.getItemViewType(position)) ? 1 : mLayoutManager.getSpanCount();
            }
        });
        mList.setLayoutManager(mLayoutManager);
        mList.setAdapter(mAdapter);
        mList.addItemDecoration(new CardSpacing());
        // Sin fundido al rebindar las filas de la cola
        ((SimpleItemAnimator) mList.getItemAnimator()).setSupportsChangeAnimations(false);
        root.findViewById(R.id.downloads_back).setOnClickListener(v -> {
            if (!goUp() && getParentFragment() instanceof BrowseFragment) {
                ((BrowseFragment) getParentFragment()).closeDownloads();
            }
        });
        mTitle.setText(R.string.mobile_downloads);
        SongQueue.addListener(mQueueChanged);
        MiniPlayerView.setCoverListener(this::updatePolling);
        return root;
    }

    /** Reparte el aire entre columnas para que todas las carátulas midan lo mismo y queden alineadas con lo de arriba. */
    private final class CardSpacing extends RecyclerView.ItemDecoration {
        @Override
        public void getItemOffsets(@NonNull Rect out, @NonNull View view, @NonNull RecyclerView parent,
                @NonNull RecyclerView.State state) {
            out.setEmpty();
            int position = parent.getChildAdapterPosition(view);
            if (position == RecyclerView.NO_POSITION || !isCard(mAdapter.getItemViewType(position))) {
                return;
            }
            int columns = mLayoutManager.getSpanCount();
            int column = ((GridLayoutManager.LayoutParams) view.getLayoutParams()).getSpanIndex();
            Context context = parent.getContext();
            out.left = MusicSheet.dp(context, CARD_SIDE) + column * (MusicSheet.dp(context, CARD_GAP) - cardInset(columns));
            out.right = cardInset(columns) - out.left;
            out.bottom = MusicSheet.dp(context, CARD_ROW_GAP);
            // Dentro de un artista no hay nada encima de la primera fila más que la barra
            if (mAdapter.headerRows() == 0 && position < columns) {
                out.top = MusicSheet.dp(context, CARD_SIDE);
            }
        }
    }

    private static boolean isCard(int viewType) {
        return viewType == TYPE_CARD || viewType == TYPE_ARTIST;
    }

    /** Lo que cada columna le quita de ancho a su tarjeta, en px. */
    private int cardInset(int columns) {
        Context context = mList.getContext();
        return (2 * MusicSheet.dp(context, CARD_SIDE) + (columns - 1) * MusicSheet.dp(context, CARD_GAP)) / columns;
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshQueue();
        reload(); // también al volver del reproductor, donde se pudo quitar o bajar alguna
    }

    @Override
    public void onPause() {
        super.onPause();
        mMain.removeCallbacks(mProgress);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        SongQueue.removeListener(mQueueChanged);
        MiniPlayerView.setCoverListener(null);
        mMain.removeCallbacks(mProgress);
        mLoad++;
        mLoaded = null;
        mRoot = null;
        mCoverId = null;
        mCoverGroup = null;
        mCoverToken++;
        // No se suelta el adaptador: reciclaría las tarjetas y Glide falla si la actividad ya se está destruyendo
        mList = null;
        mLayoutManager = null;
        mTitle = null;
        mEmpty = null;
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (mLayoutManager != null) {
            mLayoutManager.setSpanCount(columns(newConfig));
            mAdapter.notifyDataSetChanged(); // cambia el lado de las tarjetas
        }
    }

    private static int columns(Configuration config) {
        return config.orientation == Configuration.ORIENTATION_LANDSCAPE ? LANDSCAPE_COLUMNS : PORTRAIT_COLUMNS;
    }

    // ---- Datos ----

    private void reload() {
        if (getContext() == null || mList == null) {
            return;
        }
        final Context app = requireContext().getApplicationContext();
        final String unknown = getString(R.string.mobile_downloads_unknown_artist);
        final int load = ++mLoad;
        // Comprobar cada archivo es acceso al almacenamiento: fuera del hilo principal
        Schedulers.io().scheduleDirect(() -> {
            List<Song> songs = new ArrayList<>();
            for (Map.Entry<String, SongIndex.Card> entry : SongIndex.all(app).entrySet()) {
                // Las que ya no están no se muestran; la ficha se deja como está
                if (SongDownloads.find(app, entry.getKey()) != null) {
                    songs.add(new Song(entry.getKey(), entry.getValue()));
                }
            }
            Collections.sort(songs, (a, b) -> Long.compare(a.card.date, b.card.date));
            StringBuilder signature = new StringBuilder();
            for (Song song : songs) {
                signature.append(song.id).append(' ');
            }
            List<Group> artists = group(songs, unknown);
            List<Group> lists = lists(app, songs);
            for (Group list : lists) {
                signature.append('|').append(list.key).append(list.name);
                for (Song song : list.songs) {
                    signature.append(' ').append(song.id);
                }
            }
            Map<String, Long> durations = durations(app, songs);
            mMain.post(() -> {
                if (load != mLoad || mList == null || signature.toString().equals(mLoaded)) {
                    return;
                }
                mLoaded = signature.toString();
                mArtists = artists;
                mLists = lists;
                mDurations = durations;
                show(null);
            });
        });
    }

    /** Duración de cada canción, con una sola consulta a MediaStore (las de file://, de Android 9, quedan sin ella). */
    private static Map<String, Long> durations(Context app, List<Song> songs) {
        Map<Long, String> rows = new HashMap<>();
        for (Song song : songs) {
            Uri uri = Uri.parse(song.card.uri);
            if ("content".equals(uri.getScheme())) {
                rows.put(ContentUris.parseId(uri), song.id);
            }
        }
        Map<String, Long> result = new HashMap<>();
        if (rows.isEmpty()) {
            return result;
        }
        try (Cursor cursor = app.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Audio.Media._ID, MediaStore.Audio.AudioColumns.DURATION},
                MediaStore.Audio.Media._ID + " IN (" + TextUtils.join(",", rows.keySet()) + ")", null, null)) {
            while (cursor != null && cursor.moveToNext()) {
                result.put(rows.get(cursor.getLong(0)), cursor.getLong(1));
            }
        } catch (RuntimeException e) {
            // Sin duración la fila se ve igual, solo sin ese dato
        }
        return result;
    }

    /** Las listas con alguna canción en el teléfono; las canciones, en el orden de la lista. */
    private static List<Group> lists(Context app, List<Song> songs) {
        Map<String, Song> byId = new HashMap<>(songs.size());
        for (Song song : songs) {
            byId.put(song.id, song);
        }
        List<Group> result = new ArrayList<>();
        for (SongLists.Entry entry : SongLists.all(app)) {
            Group list = new Group(entry.id, entry.title);
            list.playlist = true;
            for (String id : entry.songs) {
                Song song = byId.get(id);
                if (song != null) {
                    list.songs.add(song);
                }
            }
            if (!list.songs.isEmpty()) {
                result.add(list);
            }
        }
        return result;
    }

    private static List<Group> group(List<Song> songs, String unknown) {
        Map<String, Group> artists = new HashMap<>();
        Map<String, Group> albums = new HashMap<>(); // «artista\nálbum»
        for (Song song : songs) {
            String name = clean(song.card.artist);
            boolean nameless = name == null;
            if (nameless) {
                name = unknown;
            }
            String key = name.toLowerCase(Locale.ROOT);
            Group artist = artists.get(key);
            if (artist == null) {
                artist = new Group(key, name);
                artist.artist = true;
                artist.unknown = nameless;
                artists.put(key, artist);
            }
            artist.songs.add(song);
            String title = folder(song.card);
            if (title != null) {
                String albumKey = title.toLowerCase(Locale.ROOT);
                Group album = albums.get(key + '\n' + albumKey);
                if (album == null) {
                    album = new Group(albumKey, title);
                    albums.put(key + '\n' + albumKey, album);
                    artist.albums.add(album);
                }
                album.songs.add(song);
            }
        }
        List<Group> result = new ArrayList<>(artists.values());
        Collator collator = Collator.getInstance();
        collator.setStrength(Collator.PRIMARY); // sin distinguir mayúsculas ni tildes
        Collections.sort(result, (a, b) -> collator.compare(a.name, b.name));
        for (Group artist : result) {
            Collections.sort(artist.albums, (a, b) -> collator.compare(a.name, b.name));
        }
        return result;
    }

    /** El disco bajo el que se agrupa: el álbum o, sin él, la carpeta. Null: ficha vieja, va suelta. */
    @Nullable
    private static String folder(SongIndex.Card card) {
        String album = clean(card.album);
        return album != null ? album : clean(card.folder);
    }

    @Nullable
    private static String clean(String text) {
        String result = text == null ? "" : text.trim();
        return result.isEmpty() || "null".equals(result) ? null : result;
    }

    @Nullable
    private static Group find(@Nullable List<Group> groups, String key) {
        if (groups != null && key != null) {
            for (Group group : groups) {
                if (group.key.equals(key)) {
                    return group;
                }
            }
        }
        return null;
    }

    // ---- Niveles ----

    /** Atrás: sube un nivel. false si ya estaba en el primero (lo cierra BrowseFragment). */
    boolean goUp() {
        if (mList == null || isTopLevel()) {
            return false;
        }
        int level = mAlbumKey != null ? 1 : 0;
        if (mAlbumKey != null) {
            mAlbumKey = null;
        } else {
            mArtistKey = null;
            mListKey = null;
        }
        show(mScroll[level]);
        if (level == 0 && mTopCard >= 0) {
            mLayoutManager.scrollToPositionWithOffset(mAdapter.queueRows() + mTopCard, mTopOffset);
        }
        return true;
    }

    private void open(Group group) {
        int level = mArtistKey == null ? 0 : 1;
        mScroll[level] = mLayoutManager.onSaveInstanceState();
        if (level == 0) {
            rememberTopCard();
            if (mListsTab) {
                mListKey = group.key;
            } else {
                mArtistKey = group.key;
            }
        } else {
            mAlbumKey = group.key;
        }
        show(null);
        mList.scrollToPosition(0);
    }

    private boolean isTopLevel() {
        return mArtistKey == null && mListKey == null;
    }

    /** Lo primero que se ve después de la cola (las pestañas o una tarjeta), contado desde el final de la cola. */
    private void rememberTopCard() {
        int position = mLayoutManager.findFirstVisibleItemPosition();
        View view = mLayoutManager.findViewByPosition(position);
        mTopCard = view != null ? position - mAdapter.queueRows() : -1;
        if (mTopCard >= 0) {
            mTopOffset = mLayoutManager.getDecoratedTop(view) - mList.getPaddingTop()
                    - ((ViewGroup.MarginLayoutParams) view.getLayoutParams()).topMargin;
        }
    }

    /** Arma el nivel actual; si su disco o artista ya no existe (se quitó la última canción), sube. */
    private void show(@Nullable Parcelable scroll) {
        if (mArtists == null) {
            return;
        }
        Group list = find(mLists, mListKey);
        if (list == null) {
            mListKey = null;
        }
        Group artist = find(mArtists, mArtistKey);
        if (artist == null) {
            mArtistKey = null;
        }
        // Una lista abierta se ve y se usa igual que un disco
        Group album = list != null ? list : artist != null ? find(artist.albums, mAlbumKey) : null;
        if (artist == null || album == null) {
            mAlbumKey = null;
        }
        boolean top = artist == null && list == null;
        List<Group> shown = mListsTab ? mLists : mArtists;

        // Si solo cambiaron las tarjetas del primer nivel, se tocan esas y no todas
        List<Group> before = scroll == null && top && mAdapter.topLevel && !mAdapter.cards.isEmpty()
                && !shown.isEmpty() ? new ArrayList<>(mAdapter.cards) : null;
        mAdapter.cards.clear();
        mAdapter.songs.clear();
        mAdapter.album = album;
        mAdapter.topLevel = top;
        mAdapter.setQueue(top ? mQueue : null);
        if (top) {
            mAdapter.cards.addAll(shown);
        } else if (album == null) {
            mAdapter.cards.addAll(artist.albums);
            for (Song song : artist.songs) {
                if (folder(song.card) == null) {
                    mAdapter.songs.add(video(song));
                }
            }
        } else {
            for (Song song : album.songs) {
                mAdapter.songs.add(video(song));
            }
        }
        mTitle.setText(album != null ? album.name : artist != null ? artist.name : getString(R.string.mobile_downloads));
        // En un disco el nombre ya va en grande en la cabecera
        mTitle.setVisibility(album != null ? View.INVISIBLE : View.VISIBLE);
        updateEmpty();
        // De lo que se ve: el disco; dentro de un artista, su primer disco (o su foto si solo hay canciones sueltas);
        // arriba, la primera tarjeta
        updateBackground(album != null ? album : artist != null
                ? (artist.albums.isEmpty() ? artist : artist.albums.get(0)) : first(shown));
        if (before != null) {
            notifyCards(before);
        } else {
            mAdapter.notifyDataSetChanged();
        }
        if (scroll != null) {
            mLayoutManager.onRestoreInstanceState(scroll);
        }
        updatePolling();
    }

    @Nullable
    private static Group first(List<Group> groups) {
        return groups.isEmpty() ? null : groups.get(0);
    }

    /** Cambia solo lo que hay bajo las pestañas: la cola y el desplazamiento se quedan donde están. */
    private void showTab(boolean lists) {
        if (lists == mListsTab) {
            return;
        }
        int start = mAdapter.headerRows();
        int old = mAdapter.getItemCount() - start;
        mListsTab = lists;
        mAdapter.cards.clear();
        mAdapter.cards.addAll(lists ? mLists : mArtists);
        mAdapter.notifyItemRangeRemoved(start, old);
        mAdapter.notifyItemRangeInserted(start, mAdapter.getItemCount() - start);
        mAdapter.notifyItemChanged(start - 1); // las pestañas
        updateBackground(first(mAdapter.cards));
    }

    /** El degradado de esa foto, carátula o lista. Solo se calcula la primera vez que hace falta cada imagen. */
    private void updateBackground(@Nullable Group group) {
        mCoverGroup = group;
        // La misma imagen que la tarjeta: la foto si ya se conoce; si no, la carátula
        String url = group == null || !group.artist || group.unknown
                ? null : ArtistPhotos.known(requireContext(), group.key);
        final String photo = url == null || url.isEmpty() ? null : url;
        String id = group == null ? null : group.playlist ? "lista:" + group.key
                : photo != null ? "foto:" + photo : group.songs.get(0).id;
        if (TextUtils.equals(id, mCoverId)) {
            return;
        }
        mCoverId = id;
        final int token = ++mCoverToken;
        if (id == null) {
            applyColors(null);
            return;
        }
        if (group.playlist) {
            applyColors(DownloadColors.ofList(group.key));
            return;
        }
        int[] known = COLORS.get(id);
        if (known != null) {
            applyColors(known);
            return;
        }
        final Context app = requireContext().getApplicationContext();
        final String coverId = group.songs.get(0).id;
        // El mismo tamaño que pide la tarjeta: así la foto sale de la caché
        final String sized = photo == null ? null : photoUrl(photo, cardSide());
        Schedulers.io().scheduleDirect(() -> {
            int[] colors = sized == null ? null : coverColors(app, sized);
            if (colors != null) {
                COLORS.put(id, colors);
            } else {
                // Sirve sin internet; no todos los videos tienen la grande
                colors = COLORS.get(coverId);
                if (colors == null) {
                    colors = coverColors(app, imageUrl(coverId, "hq720"));
                }
                if (colors == null) {
                    colors = coverColors(app, imageUrl(coverId, "mqdefault"));
                }
                if (colors != null) {
                    COLORS.put(coverId, colors); // no bajo la clave de la foto: esa se reintenta
                }
            }
            final int[] result = colors;
            mMain.post(() -> {
                if (token == mCoverToken) {
                    applyColors(result);
                }
            });
        });
    }

    /**
     * null: no se pudo cargar. Se pide de a una: con el respaldo en Glide (error), get() falla antes de que llegue.
     */
    @Nullable
    private static int[] coverColors(Context app, String url) {
        // Chica y recortada al cuadrado como la tarjeta: las bandas de los lados no cuentan. Sin bitmap de hardware,
        // que no se puede leer
        FutureTarget<Bitmap> cover = Glide.with(app).asBitmap().load(url)
                .disallowHardwareConfig()
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .override(48, 48)
                .centerCrop()
                .submit();
        try {
            return DownloadColors.ofCover(cover.get(20, TimeUnit.SECONDS));
        } catch (Exception e) {
            return null; // sin red ni caché
        } finally {
            Glide.with(app).clear(cover);
        }
    }

    private void applyColors(@Nullable int[] colors) {
        if (mRoot == null) {
            return;
        }
        if (colors == null) {
            mRoot.setBackgroundColor(ContextCompat.getColor(mRoot.getContext(), R.color.nav_bg));
        } else {
            mRoot.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors));
        }
    }

    private void notifyCards(List<Group> before) {
        final List<Group> after = mAdapter.cards;
        final int offset = mAdapter.headerRows();
        DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override
            public int getOldListSize() {
                return before.size();
            }

            @Override
            public int getNewListSize() {
                return after.size();
            }

            @Override
            public boolean areItemsTheSame(int oldPosition, int newPosition) {
                return before.get(oldPosition).key.equals(after.get(newPosition).key);
            }

            @Override
            public boolean areContentsTheSame(int oldPosition, int newPosition) {
                Group a = before.get(oldPosition);
                Group b = after.get(newPosition);
                return a.songs.size() == b.songs.size() && a.songs.get(0).id.equals(b.songs.get(0).id)
                        && a.name.equals(b.name);
            }
        }, false).dispatchUpdatesTo(new ListUpdateCallback() {
            @Override
            public void onInserted(int position, int count) {
                mAdapter.notifyItemRangeInserted(offset + position, count);
            }

            @Override
            public void onRemoved(int position, int count) {
                mAdapter.notifyItemRangeRemoved(offset + position, count);
            }

            @Override
            public void onMoved(int from, int to) {
                mAdapter.notifyItemMoved(offset + from, offset + to);
            }

            @Override
            public void onChanged(int position, int count, Object payload) {
                mAdapter.notifyItemRangeChanged(offset + position, count);
            }
        });
    }

    // ---- Lo que se está bajando ----

    /** Solo toca las filas de la cola: las tarjetas no se recargan ni se mueve el desplazamiento. */
    private void refreshQueue() {
        if (mList == null || getContext() == null) {
            return;
        }
        SongQueue.Queue queue = SongQueue.queue(requireContext());
        int before = mAdapter.queueRows(); // antes de plegar: son las filas que la lista tiene puestas
        if (queue == null || mQueue == null || !TextUtils.equals(queue.status.listId, mQueue.status.listId)) {
            mExpanded = false;
        }
        mQueue = queue;
        showQueueRows(before);
    }

    /** before: las filas que había, contadas antes de cambiar la cola o mExpanded. */
    private void showQueueRows(int before) {
        boolean top = !mList.canScrollVertically(-1);
        mAdapter.setQueue(isTopLevel() ? mQueue : null);
        int after = mAdapter.queueRows();
        mAdapter.notifyItemRangeChanged(0, Math.min(before, after));
        if (after > before) {
            mAdapter.notifyItemRangeInserted(before, after - before);
            if (top) {
                mList.scrollToPosition(0); // si no, el recuadro aparece por encima de lo visible
            }
        } else if (after < before) {
            mAdapter.notifyItemRangeRemoved(after, before - after);
        }
        updateEmpty();
        updatePolling();
    }

    private void updateEmpty() {
        mEmpty.setVisibility(mArtists != null && mArtists.isEmpty() && mAdapter.queueRows() == 0
                ? View.VISIBLE : View.GONE);
    }

    /** La fila de la canción que baja, si se está viendo la pantalla; si no, -1 y no se consulta nada. */
    private int busyRow() {
        if (mList == null || !isResumed() || MiniPlayerView.isCovered() || mAdapter.queue == null
                || mAdapter.queue.busyId == null || (getParentFragment() instanceof BrowseFragment
                && ((BrowseFragment) getParentFragment()).isUploadsShown())) {
            return -1;
        }
        for (int i = 0; i < mAdapter.visiblePending(); i++) {
            if (mAdapter.queue.pending.get(i).id.equals(mAdapter.queue.busyId)) {
                return QUEUE_TOP_ROWS + i; // después del título y del recuadro
            }
        }
        return -1;
    }

    void updatePolling() {
        mMain.removeCallbacks(mProgress);
        if (busyRow() >= 0) {
            mMain.post(mProgress);
        }
    }

    private void skip(String listId, String songId) {
        // Las filas suben al quitar una: un segundo toque seguido caería sobre la siguiente
        long now = SystemClock.elapsedRealtime();
        if (now - mSkippedAt < SKIP_GUARD_MS) {
            return;
        }
        mSkippedAt = now;
        SongQueue.skip(requireContext(), listId, songId);
    }

    // ---- Canciones ----

    private static String imageUrl(String videoId, String name) {
        return "https://i.ytimg.com/vi/" + videoId + "/" + name + ".jpg";
    }

    /** Sin lista: un id inventado acabaría en pedidos a YouTube y en «Compartir». */
    private static Video video(Song song) {
        Video video = Video.from(song.id);
        video.title = song.card.title;
        video.author = clean(song.card.artist);
        video.secondTitle = video.author;
        video.cardImageUrl = imageUrl(song.id, "mqdefault");
        return video;
    }

    /** Lo mismo que ListActions: la lista queda pendiente y el reproductor sigue con ella. */
    private void play(Video video) {
        List<Video> list = new ArrayList<>(mAdapter.songs.size());
        for (int i = 0; i < mAdapter.songs.size(); i++) {
            Video item = mAdapter.songs.get(i);
            item.playlistId = null; // el reproductor le pone un mix al pasar a ella; se quita al volver a empezar
            item.playlistIndex = i;
            list.add(item);
        }
        PlaybackFragment.sPendingSongList = list;
        PlaybackFragment.sPendingSongListId = null;
        PlaybackFragment.sPendingSongGroup = null;
        PlaybackFragment.sOpenedFromMusic = true;
        PlaybackFragment.sOriginFresh = true;
        VideoActionPresenter.instance(requireActivity()).apply(video);
    }

    private static String photoUrl(String url, int side) {
        return url.replaceFirst("=w\\d+-h\\d+", "=w" + side + "-h" + side);
    }

    /** Lado de las tarjetas: el ancho de la columna menos su aire. */
    private int cardSide() {
        int columns = mLayoutManager.getSpanCount();
        int width = mList.getWidth() > 0 ? mList.getWidth() : getResources().getDisplayMetrics().widthPixels;
        return width / columns - cardInset(columns);
    }

    /** La foto del artista; mientras llega, o si no se puede, la carátula de su primera canción. */
    private static void loadPhoto(ImageView image, String url, String coverId, int side) {
        Glide.with(image)
                .load(photoUrl(url, side))
                .override(side, side)
                .centerCrop()
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .thumbnail(Glide.with(image).load(imageUrl(coverId, "mqdefault")).override(side, side).centerCrop())
                .error(Glide.with(image).load(imageUrl(coverId, "mqdefault")).override(side, side).centerCrop())
                .into(image);
    }

    /** Vuelve a pintar la tarjeta de ese artista, si sigue en pantalla. */
    private void onPhoto(String key) {
        if (mList != null && mCoverGroup != null && mCoverGroup.artist && mCoverGroup.key.equals(key)) {
            updateBackground(mCoverGroup);
        }
        if (mList == null || !mAdapter.topLevel || mListsTab) {
            return;
        }
        for (int i = 0; i < mAdapter.cards.size(); i++) {
            if (mAdapter.cards.get(i).key.equals(key)) {
                mAdapter.notifyItemChanged(mAdapter.headerRows() + i);
                return;
            }
        }
    }

    /** Carátula de una canción, con caché en disco para que salga sin internet. */
    private static void loadCover(ImageView image, String id, int side) {
        // No todos los videos tienen la grande; sin red y sin caché queda el fondo
        Glide.with(image)
                .load(imageUrl(id, "hq720"))
                .override(side, side)
                .centerCrop()
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .error(Glide.with(image).load(imageUrl(id, "mqdefault")).override(side, side).centerCrop())
                .into(image);
    }

    private void menu(Video video) {
        SongMenuSheet.Options options = new SongMenuSheet.Options();
        options.onDownloadRemoved = mReload;
        SongMenuSheet.show(requireActivity(), video, options);
    }

    // ---- Filas ----

    private final class Adapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> implements SongRow.Listener {
        // Arriba la cabecera del disco o las filas de la cola; después las tarjetas y debajo las canciones
        Group album; // null: sin cabecera
        SongQueue.Queue queue; // null fuera del primer nivel o sin lista en curso
        boolean topLevel;
        final List<Group> cards = new ArrayList<>();
        final List<Video> songs = new ArrayList<>();

        private final class TabsHolder extends RecyclerView.ViewHolder {
            final TextView artists;
            final TextView lists;

            TabsHolder(View view) {
                super(view);
                artists = view.findViewById(R.id.downloads_tab_artists);
                lists = view.findViewById(R.id.downloads_tab_lists);
                artists.setOnClickListener(v -> showTab(false));
                lists.setOnClickListener(v -> showTab(true));
            }

            void bind() {
                paint(artists, !mListsTab);
                paint(lists, mListsTab);
            }

            private void paint(TextView tab, boolean selected) {
                tab.setSelected(selected); // también lo lee el lector de pantalla
                tab.setBackgroundResource(selected ? R.drawable.bg_pill_light : R.drawable.bg_download_tab);
                tab.setTextColor(selected ? 0xFF0F0F0F : 0xFFFFFFFF);
            }
        }

        private final class CardHolder extends RecyclerView.ViewHolder {
            final ImageView thumb;
            final TextView title;
            final TextView subtitle;

            CardHolder(View view) {
                super(view);
                thumb = view.findViewById(R.id.music_card_thumb);
                title = view.findViewById(R.id.music_card_title);
                subtitle = view.findViewById(R.id.music_card_subtitle);
                // Aquí van más grandes; el layout lo comparten otras pantallas y no se toca
                float extra = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 5,
                        view.getResources().getDisplayMetrics());
                title.setTextSize(TypedValue.COMPLEX_UNIT_PX, title.getTextSize() + extra);
                subtitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, subtitle.getTextSize() + extra);
                subtitle.setTextColor(0xFFCCCCCC); // el gris de siempre se pierde sobre un degradado claro
            }
        }

        private final class HeaderHolder extends RecyclerView.ViewHolder {
            final ImageView cover;
            final TextView name;
            final TextView count;

            HeaderHolder(View view) {
                super(view);
                cover = view.findViewById(R.id.list_cover);
                name = view.findViewById(R.id.list_name);
                count = view.findViewById(R.id.list_count);
                MusicSheet.roundCorners(cover, 12);
                // Un disco descargado no tiene id de lista: no hay qué compartir
                view.findViewById(R.id.list_share).setVisibility(View.INVISIBLE);
                view.findViewById(R.id.list_play).setOnClickListener(v -> {
                    if (!songs.isEmpty()) {
                        play(songs.get(0));
                    }
                });
                view.findViewById(R.id.list_shuffle).setOnClickListener(v -> {
                    if (!songs.isEmpty()) {
                        // Igual que en una lista de Música: modo aleatorio del reproductor y arranca en una al azar
                        PlayerData.instance(requireContext()).setPlaybackMode(PlayerConstants.PLAYBACK_MODE_SHUFFLE);
                        play(songs.get((int) (Math.random() * songs.size())));
                    }
                });
            }
        }

        final class PendingHolder extends RecyclerView.ViewHolder {
            final TextView title;
            final ProgressBar bar;
            final ImageButton skip;

            PendingHolder(View view) {
                super(view);
                title = view.findViewById(R.id.pending_title);
                bar = view.findViewById(R.id.pending_bar);
                skip = view.findViewById(R.id.pending_skip);
            }
        }

        private final class QueueHolder extends RecyclerView.ViewHolder {
            final TextView artist;
            final TextView title;
            final TextView count;
            final TextView line;
            final ProgressBar bar;
            final ImageButton pause;

            QueueHolder(View view) {
                super(view);
                artist = view.findViewById(R.id.queue_artist);
                title = view.findViewById(R.id.queue_title);
                count = view.findViewById(R.id.queue_count);
                line = view.findViewById(R.id.queue_line);
                bar = view.findViewById(R.id.queue_bar);
                pause = view.findViewById(R.id.queue_pause);
                view.findViewById(R.id.queue_stop).setOnClickListener(v -> SongQueue.stop(requireContext()));
            }

            void bind(SongQueue.Queue queue) {
                SongQueue.Status status = queue.status;
                artist.setText(queue.artist);
                artist.setVisibility(queue.artist != null ? View.VISIBLE : View.GONE);
                title.setText(status.title);
                int counted = status.preparing ? View.GONE : View.VISIBLE;
                count.setVisibility(counted);
                bar.setVisibility(counted);
                pause.setVisibility(counted);
                count.setText(getResources().getQuantityString(R.plurals.mobile_downloads_count, status.total,
                        status.finished, status.total));
                bar.setMax(Math.max(status.total, 1));
                bar.setProgress(status.finished);
                // Bajando, la cuenta basta; preparando o en pausa hace falta decir por qué
                line.setVisibility(status.preparing || status.paused ? View.VISIBLE : View.GONE);
                line.setText(status.paused && status.busy ? getString(R.string.mobile_queue_pausing)
                        : status.line(line.getContext()));
                boolean paused = status.paused;
                pause.setImageResource(paused ? R.drawable.ic_mini_play : R.drawable.ic_mini_pause);
                pause.setContentDescription(getString(paused ? R.string.mobile_queue_resume : R.string.mobile_queue_pause));
                pause.setOnClickListener(v -> {
                    if (paused) {
                        SongQueue.resumeFromUi(requireContext());
                    } else {
                        SongQueue.pause();
                    }
                });
            }
        }

        void setQueue(@Nullable SongQueue.Queue queue) {
            this.queue = queue;
        }

        int visiblePending() {
            if (queue == null) {
                return 0;
            }
            return mExpanded ? queue.pending.size() : Math.min(queue.pending.size(), PENDING_ROWS);
        }

        /** La sección de lo que se baja: título, recuadro, canciones a la vista, «Ver las N» y el título de abajo. */
        int queueRows() {
            return queue == null ? 0
                    : QUEUE_TOP_ROWS + visiblePending() + (queue.pending.size() > PENDING_ROWS ? 1 : 0) + 1;
        }

        private int tabRows() {
            return topLevel && mArtists != null && !mArtists.isEmpty() ? 1 : 0;
        }

        int headerRows() {
            return album != null ? 1 : queueRows() + tabRows();
        }

        private boolean noLists() {
            return tabRows() == 1 && mListsTab && cards.isEmpty();
        }

        @Override
        public int getItemViewType(int position) {
            if (album != null) {
                return position == 0 ? TYPE_HEADER : TYPE_SONG;
            }
            int queued = queueRows();
            if (position < queued) {
                return position == 0 || position == queued - 1 ? TYPE_SECTION : position == 1 ? TYPE_QUEUE
                        : position < QUEUE_TOP_ROWS + visiblePending() ? TYPE_PENDING : TYPE_MORE;
            }
            if (position < headerRows()) {
                return TYPE_TABS;
            }
            if (noLists()) {
                return TYPE_NO_LISTS;
            }
            if (position - headerRows() >= cards.size()) {
                return TYPE_SONG;
            }
            return topLevel && !mListsTab ? TYPE_ARTIST : TYPE_CARD;
        }

        @Override
        public int getItemCount() {
            return headerRows() + cards.size() + songs.size() + (noLists() ? 1 : 0);
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == TYPE_SONG) {
                return SongRow.create(parent);
            }
            if (viewType == TYPE_SECTION || viewType == TYPE_NO_LISTS || viewType == TYPE_TABS) {
                View row = LayoutInflater.from(parent.getContext()).inflate(viewType == TYPE_SECTION
                        ? R.layout.item_download_section : viewType == TYPE_TABS
                        ? R.layout.item_download_tabs : R.layout.item_download_no_lists, parent, false);
                return viewType == TYPE_TABS ? new TabsHolder(row) : new RecyclerView.ViewHolder(row) { };
            }
            if (viewType == TYPE_QUEUE || viewType == TYPE_PENDING || viewType == TYPE_MORE) {
                View row = LayoutInflater.from(parent.getContext()).inflate(viewType == TYPE_QUEUE
                        ? R.layout.item_download_queue : viewType == TYPE_PENDING
                        ? R.layout.item_download_pending : R.layout.item_download_more, parent, false);
                if (viewType == TYPE_QUEUE) {
                    return new QueueHolder(row);
                }
                return viewType == TYPE_PENDING ? new PendingHolder(row) : new RecyclerView.ViewHolder(row) { };
            }
            if (viewType == TYPE_HEADER) {
                return new HeaderHolder(LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.header_music_list, parent, false));
            }
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_music_card, parent, false);
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            view.setLayoutParams(lp);
            CardHolder holder = new CardHolder(view);
            if (viewType == TYPE_ARTIST) {
                // Redonda y con los textos centrados
                holder.thumb.setOutlineProvider(new ViewOutlineProvider() {
                    @Override
                    public void getOutline(View v, Outline outline) {
                        outline.setOval(0, 0, v.getWidth(), v.getHeight());
                    }
                });
                holder.thumb.setClipToOutline(true);
                ((LinearLayout.LayoutParams) holder.thumb.getLayoutParams()).gravity = Gravity.CENTER_HORIZONTAL;
                holder.title.setGravity(Gravity.CENTER_HORIZONTAL);
                holder.subtitle.setGravity(Gravity.CENTER_HORIZONTAL);
            } else {
                MusicSheet.roundCorners(holder.thumb, 8);
            }
            return holder;
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder viewHolder, int position) {
            if (viewHolder instanceof TabsHolder) {
                ((TabsHolder) viewHolder).bind();
                return;
            }
            if (position < queueRows()) {
                bindQueueRow(viewHolder, position);
                return;
            }
            if (viewHolder.getItemViewType() == TYPE_NO_LISTS) {
                return;
            }
            if (viewHolder instanceof SongRow.Holder) {
                int index = position - headerRows() - cards.size();
                SongRow.bind((SongRow.Holder) viewHolder, songs.get(index), index, this);
                // El Video no trae la duración: se pone la del archivo, como se ve en las listas de Música
                Long ms = mDurations.get(songs.get(index).videoId);
                if (ms != null && ms > 0) {
                    ((SongRow.Holder) viewHolder).duration.setText(ServiceHelper.millisToTimeText(ms));
                }
                return;
            }
            if (viewHolder instanceof HeaderHolder) {
                HeaderHolder header = (HeaderHolder) viewHolder;
                header.name.setText(album.name);
                header.count.setText(getResources().getQuantityString(R.plurals.mobile_list_songs_count,
                        album.songs.size(), album.songs.size()));
                // La misma de su tarjeta: la de la primera canción
                loadCover(header.cover, album.songs.get(0).id, MusicSheet.dp(header.cover.getContext(), 220));
                return;
            }
            CardHolder holder = (CardHolder) viewHolder;
            Group group = cards.get(position - headerRows());
            int side = cardSide(); // cuadrada
            holder.thumb.getLayoutParams().height = side;
            holder.title.setText(group.name);
            holder.subtitle.setText(getResources().getQuantityString(R.plurals.mobile_list_songs_count,
                    group.songs.size(), group.songs.size()));
            if (holder.getItemViewType() == TYPE_ARTIST) {
                holder.thumb.getLayoutParams().width = side; // círculo exacto, no un óvalo por un píxel
                Context context = holder.thumb.getContext();
                String photo = group.unknown ? "" : ArtistPhotos.known(context, group.key);
                if (photo == null) {
                    ArtistPhotos.request(context, group.key, group.name, () -> onPhoto(group.key));
                }
                if (photo != null && !photo.isEmpty()) {
                    loadPhoto(holder.thumb, photo, group.songs.get(0).id, side);
                } else {
                    loadCover(holder.thumb, group.songs.get(0).id, side);
                }
            } else {
                loadCover(holder.thumb, group.songs.get(0).id, side);
            }
            holder.itemView.setOnClickListener(v -> open(group));
        }

        private void bindQueueRow(RecyclerView.ViewHolder viewHolder, int position) {
            if (viewHolder.getItemViewType() == TYPE_SECTION) {
                boolean downloads = position > 0; // el de abajo separa lo que se baja de lo que ya está
                viewHolder.itemView.findViewById(R.id.section_divider).setVisibility(downloads ? View.VISIBLE : View.GONE);
                ((TextView) viewHolder.itemView.findViewById(R.id.section_title))
                        .setText(downloads ? R.string.mobile_downloads : R.string.mobile_downloads_in_progress);
            } else if (viewHolder instanceof QueueHolder) {
                ((QueueHolder) viewHolder).bind(queue);
            } else if (viewHolder instanceof PendingHolder) {
                PendingHolder holder = (PendingHolder) viewHolder;
                SongQueue.Song song = queue.pending.get(position - QUEUE_TOP_ROWS);
                String listId = queue.status.listId;
                String name = song.title != null ? song.title : song.id;
                holder.title.setText(name);
                holder.bar.setProgress(song.id.equals(queue.busyId) ? SongDownloads.percent() : 0);
                holder.skip.setContentDescription(getString(R.string.mobile_downloads_skip, name));
                holder.skip.setOnClickListener(v -> skip(listId, song.id));
            } else {
                ((TextView) viewHolder.itemView).setText(mExpanded ? getString(R.string.mobile_downloads_show_less)
                        : getString(R.string.mobile_downloads_show_pending, queue.pending.size()));
                viewHolder.itemView.setOnClickListener(v -> {
                    int before = queueRows();
                    mExpanded = !mExpanded;
                    showQueueRows(before);
                });
            }
        }

        @Override
        public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
            if (holder instanceof CardHolder) {
                Glide.with(((CardHolder) holder).thumb).clear(((CardHolder) holder).thumb);
            } else if (holder instanceof HeaderHolder) {
                Glide.with(((HeaderHolder) holder).cover).clear(((HeaderHolder) holder).cover);
            }
        }

        @Override
        public void onClick(Video video) {
            play(video);
        }

        @Override
        public void onMore(Video video) {
            menu(video);
        }
    }
}
