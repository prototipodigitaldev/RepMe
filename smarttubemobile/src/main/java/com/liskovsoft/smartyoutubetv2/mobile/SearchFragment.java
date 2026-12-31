package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.liskovsoft.mediaserviceinterfaces.ContentService;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.mediaserviceinterfaces.data.SearchOptions;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.search.MediaServiceSearchTagProvider;
import com.liskovsoft.smartyoutubetv2.common.app.models.search.vineyard.Tag;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.ChannelUploadsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.SearchPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.SearchView;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.reactivex.disposables.CompositeDisposable;

/**
 * Buscador móvil estilo app de YouTube: campo de texto, sugerencias (o historial con el campo vacío) y resultados.
 * Vive dentro de BrowseFragment (hijo, en {@code search_frame}) como ChannelUploadsFragment: así el reproductor que se
 * abre desde aquí puede hacer el morph a la barrita con el buscador detrás. Antes era una Activity propia.
 * Lo abre/cierra BrowseFragment#showSearch / #closeSearch.
 */
public class SearchFragment extends Fragment implements SearchView {
    // Pausa tras la última letra antes de pedir sugerencias: evita una petición por cada tecla
    private static final long SUGGEST_DELAY_MS = 250;

    // Lo deja BrowseFragment justo antes de abrir el buscador: true si se abrió desde la sección Música.
    // Se consume al crear el fragmento; null = nadie lo pidió (modo normal)
    static Boolean sFromMusic;
    private boolean mFromMusic;
    private CardGridLayoutManager mLayoutManager;
    private SearchPresenter mPresenter;
    private MediaServiceSearchTagProvider mTagsProvider;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final List<Video> mVideos = new ArrayList<>();
    private final List<String> mSuggestions = new ArrayList<>();
    private PlaylistVideoAdapter mAdapter;
    private SuggestionAdapter mSuggestionAdapter;
    private EditText mInput;
    private View mClearButton;
    private View mProgress;
    private RecyclerView mSuggestionList;
    private Video mLastScrollEndVideo;
    private boolean mFirstResume = true;
    // Se está poniendo texto por código: el TextWatcher no debe pedir sugerencias
    private boolean mSettingText;
    // Consulta de la que se esperan sugerencias; null si ya no se quieren (se buscó o se cerró la lista)
    private String mWantedQuery;
    private boolean mHasResults;
    private boolean mImeOpen;

    // ---- Solo con mFromMusic (buscador de Música) ----
    private static final String TAG = "SearchFragment";
    private static final int MAX_ROW_ITEMS = 20;
    private static final int[] CATEGORY_COLORS = {0xFFE8115B, 0xFF477D95, 0xFF8D67AB, 0xFF148A08, 0xFFBA5D07, 0xFF1E3264};
    private static final int[] CATEGORY_NAMES = {R.string.mobile_msearch_cat_music, R.string.mobile_msearch_cat_podcasts,
            R.string.mobile_msearch_cat_instrumental, R.string.mobile_msearch_cat_relax, R.string.mobile_msearch_cat_nature,
            R.string.mobile_msearch_cat_focus};
    private MusicSearchAdapter mMusicAdapter;
    private RecyclerView mCategoryList;
    // Peticiones de canal, listas y página del canal; se cancelan al buscar de nuevo o al salir
    private final CompositeDisposable mMusicBag = new CompositeDisposable();
    // Cada búsqueda lleva un número: las respuestas de una anterior que ya estaban en cola de la UI se descartan
    private int mMusicGen;
    private Video mArtist;
    // Estantes de la página del artista (para abrirlo y para sacar los álbumes)
    private final List<MediaGroup> mArtistGroups = new ArrayList<>();
    private boolean mArtistLoading;
    private boolean mOpenArtistWhenLoaded;

    private final Runnable mSuggestRunnable = this::requestSuggestions;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        mFromMusic = Boolean.TRUE.equals(sFromMusic);
        sFromMusic = null;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.fragment_search, container, false);

        mInput = root.findViewById(R.id.search_input);
        mClearButton = root.findViewById(R.id.search_clear);
        mProgress = root.findViewById(R.id.search_progress);
        mSuggestionList = root.findViewById(R.id.search_suggestions);
        root.findViewById(R.id.search_back).setOnClickListener(v -> closeSelf());

        mPresenter = SearchPresenter.instance(requireActivity());

        if (mFromMusic) {
            setupMusicResults(root);
        } else {
        mAdapter = new PlaylistVideoAdapter(mVideos, getResources().getDisplayMetrics().widthPixels, false, new PlaylistVideoAdapter.Listener() {
            @Override
            public void onClick(Video video) {
                // Igual que BrowseFragment.onVideoClicked: el modo música depende de la sección desde la que se abrió el buscador
                if (!video.isChannel()) {
                    final boolean isList = video.hasPlaylist() && (!video.hasVideo() || video.isMix());
                    PlaybackFragment.sOpenedFromMusic = mFromMusic;
                    PlaybackFragment.sOriginFresh = true;
                    if (isList && mFromMusic) {
                        ChannelUploadsPresenter.instance(requireActivity()).openChannel(video);
                        return;
                    }
                    if (mFromMusic && !isList) {
                        PlaybackFragment.applyMusicMix(video);
                    }
                }
                mPresenter.onVideoItemClicked(video);
            }

            @Override
            public void onLongClick(Video video) {
                mPresenter.onVideoItemLongClicked(video);
            }
        });

        }

        RecyclerView list = root.findViewById(R.id.search_results);
        final CardGridLayoutManager layoutManager = new CardGridLayoutManager(requireContext(),
                mFromMusic ? 1 : VideoCardBinder.columns(getResources().getConfiguration()));
        mLayoutManager = layoutManager;
        list.setLayoutManager(layoutManager);
        list.setAdapter(mFromMusic ? mMusicAdapter : mAdapter);

        // Más resultados: al acercarse al final, una vez por cada "último video"
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy <= 0 || mVideos.isEmpty()) {
                    return;
                }

                // En Música la lista lleva también las secciones de arriba: se cuenta sobre el total de filas
                int total = mFromMusic ? mMusicAdapter.getItemCount() : mVideos.size();
                if (layoutManager.findLastVisibleItemPosition() >= total - 3) {
                    Video lastVideo = mVideos.get(mVideos.size() - 1);

                    if (lastVideo != mLastScrollEndVideo) {
                        mLastScrollEndVideo = lastVideo;
                        mPresenter.onScrollEnd(lastVideo);
                    }
                }
            }
        });

        mSuggestionAdapter = new SuggestionAdapter();
        mSuggestionList.setLayoutManager(new LinearLayoutManager(requireContext()));
        mSuggestionList.setAdapter(mSuggestionAdapter);
        // Al arrastrar las sugerencias el teclado estorba
        mSuggestionList.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                    hideKeyboard();
                }
            }
        });

        mInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (mClearButton == null) {
                    return;
                }
                mClearButton.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                updateCategories();

                if (!mSettingText) {
                    scheduleSuggestions();
                }
            }
        });

        mInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                doSearch(mInput.getText().toString());
                return true;
            }
            return false;
        });

        // Tocar el campo con resultados en pantalla: vuelve a las sugerencias
        mInput.setOnClickListener(v -> {
            if (mHasResults && mSuggestionList.getVisibility() != View.VISIBLE) {
                scheduleSuggestions();
            }
            showKeyboard();
        });

        mClearButton.setOnClickListener(v -> {
            mInput.setText("");
            mInput.requestFocus();
            showKeyboard();
        });

        // Con el teclado abierto la barra inferior de la principal sobra (adjustResize la subiría sobre el teclado).
        // El DrawerLayout de la principal se queda los insets: se lee el estado del teclado cuando cambia el tamaño
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t == ob - ot) {
                return;
            }
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(v);
            boolean open = insets != null && insets.isVisible(WindowInsetsCompat.Type.ime());
            if (open != mImeOpen) {
                mImeOpen = open;
                Fragment parent = getParentFragment();
                if (parent instanceof BrowseFragment) {
                    ((BrowseFragment) parent).setBottomBarHidden(open);
                }
            }
        });

        return root;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        // Igual que TV: setView y onViewInitialized cuando la vista ya está armada
        updateCategories();
        mPresenter.setView(this);
        mPresenter.onViewInitialized();
    }

    @Override
    public void onResume() {
        super.onResume();

        // La primera vez ya refrescó onViewInitialized
        if (!mFirstResume) {
            mPresenter.onViewResumed();
        }
        mFirstResume = false;
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);

        // La Activity no se recrea al girar. En Música son filas de canción: siempre una columna
        if (mLayoutManager != null && !mFromMusic) {
            mLayoutManager.applyColumns(VideoCardBinder.columns(newConfig), true);
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        mLayoutManager = null;

        mHandler.removeCallbacks(mSuggestRunnable);
        mWantedQuery = null;
        // Se anula todo lo de la vista: los avisos tardíos del presenter se descartan en runOnUi
        mMusicBag.clear();
        mMusicGen++;
        mMusicAdapter = null;
        mCategoryList = null;
        mAdapter = null;
        mSuggestionAdapter = null;
        mInput = null;
        mClearButton = null;
        mProgress = null;
        mSuggestionList = null;
        if (mPresenter != null) {
            mPresenter.onViewDestroyed();
        }
    }

    /** Cierra el buscador (la anfitriona vuelve a la pantalla principal). */
    private void closeSelf() {
        Fragment parent = getParentFragment();
        if (parent instanceof BrowseFragment) {
            ((BrowseFragment) parent).closeSearch();
        }
    }

    /** Atrás: con sugerencias sobre los resultados solo se ocultan (true); si no, el que llama cierra el buscador. */
    boolean handleBack() {
        if (mSuggestionList != null && mHasResults && mSuggestionList.getVisibility() == View.VISIBLE) {
            hideSuggestions();
            hideKeyboard();
            return true;
        }
        return false;
    }

    /** Lo llama BrowseFragment justo antes de quitar el fragmento: con la vista aún puesta se puede esconder el teclado. */
    void prepareClose() {
        hideKeyboard();
    }

    @Override
    public void finishReally() {
        closeSelf();
    }

    // ---- Sugerencias ----

    /** Pide las sugerencias de lo escrito tras una pausa; cada tecla cancela la petición pendiente. */
    private void scheduleSuggestions() {
        if (mInput == null) {
            return;
        }
        mHandler.removeCallbacks(mSuggestRunnable);
        mWantedQuery = mInput.getText().toString();
        mHandler.postDelayed(mSuggestRunnable, SUGGEST_DELAY_MS);
    }

    private void requestSuggestions() {
        final String query = mWantedQuery;
        if (query == null || mTagsProvider == null) {
            return;
        }

        // Con el campo vacío el proveedor devuelve el historial de búsquedas
        mTagsProvider.search(query, results -> runOnUi(() -> {
            // Respuesta tardía: ya se buscó, se cerró la lista o se siguió escribiendo
            if (!query.equals(mWantedQuery)) {
                return;
            }
            showSuggestions(results, TextUtils.isEmpty(query));
        }));
    }

    @SuppressWarnings("NotifyDataSetChanged")
    private void showSuggestions(List<Tag> tags, boolean history) {
        // En Música el campo vacío muestra las categorías, no el historial
        if (mFromMusic && history) {
            hideSuggestions();
            return;
        }
        mSuggestions.clear();
        if (tags != null) {
            for (Tag tag : tags) {
                if (tag != null && !TextUtils.isEmpty(tag.tag)) {
                    mSuggestions.add(tag.tag);
                }
            }
        }
        mSuggestionAdapter.mHistory = history;
        mSuggestionAdapter.notifyDataSetChanged();

        mSuggestionList.setVisibility(!mSuggestions.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void hideSuggestions() {
        mHandler.removeCallbacks(mSuggestRunnable);
        mWantedQuery = null;
        if (mSuggestionList != null) {
            mSuggestionList.setVisibility(View.GONE);
        }
    }

    private void doSearch(String text) {
        if (mInput == null || TextUtils.isEmpty(text) || TextUtils.isEmpty(text.trim())) {
            return;
        }

        hideSuggestions();
        hideKeyboard();
        mHasResults = true;
        if (mFromMusic) {
            startMusicSections(text.trim());
        }
        mPresenter.onSearch(text.trim());
    }

    private void setInputText(String text) {
        mSettingText = true;
        mInput.setText(text);
        mInput.setSelection(mInput.length());
        mSettingText = false;
    }

    private void showKeyboard() {
        if (mInput == null) {
            return;
        }
        mInput.requestFocus();
        InputMethodManager imm = (InputMethodManager) mInput.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(mInput, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void hideKeyboard() {
        if (mInput == null) {
            return;
        }
        InputMethodManager imm = (InputMethodManager) mInput.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(mInput.getWindowToken(), 0);
        }
    }

    /** Corre en el hilo principal y solo si la vista sigue viva (los avisos del presenter pueden llegar tarde o desde otro hilo). */
    private void runOnUi(Runnable action) {
        Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        activity.runOnUiThread(() -> {
            if ((mAdapter != null || mMusicAdapter != null) && mInput != null && isAdded()) {
                action.run();
            }
        });
    }

    // ---- Buscador de Música (solo con mFromMusic) ----

    /** Adaptador de resultados de Música y cuadrícula de categorías del campo vacío. */
    private void setupMusicResults(View root) {
        mMusicAdapter = new MusicSearchAdapter(mVideos, getResources().getDisplayMetrics().widthPixels,
                getResources().getDisplayMetrics().density, new MusicSearchAdapter.Listener() {
            @Override
            public void onArtist(Video channel) {
                openArtist();
            }

            @Override
            public void onList(Video list) {
                // Igual que una lista del buscador de Música de siempre
                PlaybackFragment.sOpenedFromMusic = true;
                PlaybackFragment.sOriginFresh = true;
                ChannelUploadsPresenter.instance(requireActivity()).openChannel(list);
            }

            @Override
            public void onSong(Video song) {
                PlaybackFragment.sOpenedFromMusic = true;
                PlaybackFragment.sOriginFresh = true;
                PlaybackFragment.applyMusicMix(song);
                mPresenter.onVideoItemClicked(song);
            }

            @Override
            public void onLongClick(Video video) {
                // Listas y álbumes: su hoja de acciones; canciones: la suya; artistas siguen con el menú de siempre
                if (ListActions.show(requireActivity(), video)) {
                    return;
                }
                if (video.videoId != null) {
                    SongMenuSheet.show(requireActivity(), video, null);
                } else {
                    mPresenter.onVideoItemLongClicked(video);
                }
            }
        });

        mCategoryList = root.findViewById(R.id.search_categories);
        mCategoryList.setLayoutManager(new GridLayoutManager(requireContext(), 2));
        mCategoryList.setAdapter(new CategoryAdapter());
    }

    /** Las tarjetas de categoría solo se ven en Música con el campo vacío. */
    private void updateCategories() {
        if (mCategoryList == null || mInput == null) {
            return;
        }
        boolean show = mInput.length() == 0;
        mCategoryList.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            hideSuggestions();
        }
    }

    /** Lanza en paralelo las búsquedas de canal y de listas (las canciones van por el presenter, como siempre). */
    private void startMusicSections(String text) {
        mMusicBag.clear();
        final int gen = ++mMusicGen;
        mArtist = null;
        mArtistGroups.clear();
        mArtistLoading = false;
        mOpenArtistWhenLoaded = false;
        mMusicAdapter.clearSections();

        final ContentService service = YouTubeServiceManager.instance().getContentService();

        mMusicBag.add(service.getSearchObserve(text, SearchOptions.TYPE_CHANNEL).subscribe(
                groups -> {
                    List<Video> found = collectVideos(groups, 1, true);
                    runOnUi(() -> {
                        if (gen == mMusicGen && !found.isEmpty()) {
                            onArtistFound(service, found.get(0), gen);
                        }
                    });
                },
                error -> Log.e(TAG, "búsqueda de canal: %s", error.getMessage())));

        mMusicBag.add(service.getSearchObserve(text, SearchOptions.TYPE_PLAYLIST).subscribe(
                groups -> {
                    List<Video> found = collectVideos(groups, MAX_ROW_ITEMS, false);
                    runOnUi(() -> {
                        if (gen == mMusicGen && !found.isEmpty()) {
                            mMusicAdapter.setLists(found);
                        }
                    });
                },
                error -> Log.e(TAG, "búsqueda de listas: %s", error.getMessage())));
    }

    /** Aplana los estantes en videos (hasta max); channels=true deja solo canales, false deja solo listas (no canales). */
    private static List<Video> collectVideos(List<MediaGroup> groups, int max, boolean channels) {
        List<Video> out = new ArrayList<>();
        if (groups == null) {
            return out;
        }
        for (MediaGroup mediaGroup : groups) {
            if (mediaGroup == null || mediaGroup.getMediaItems() == null) {
                continue;
            }
            VideoGroup group = VideoGroup.from(mediaGroup);
            // NOTA: no se usa group.getVideos(): lanza NullPointerException si el grupo no tiene lista
            for (int i = 0; i < group.getSize() && out.size() < max; i++) {
                Video video = group.get(i);
                if (video == null || video.isContinuation()) {
                    continue;
                }
                // Las listas de la búsqueda nueva (lockup) llegan sin playlistId: su browseId es «VL» + id de lista,
                // así que parecen canales. Se reconocen por ese prefijo y se les completa el playlistId.
                if (video.playlistId == null && video.channelId != null && video.channelId.startsWith("VL")) {
                    if (channels) {
                        continue;
                    }
                    video.playlistId = video.channelId.substring(2);
                }
                if (video.isChannel() == channels && (channels || video.hasPlaylist())) {
                    out.add(video);
                }
            }
            if (out.size() >= max) {
                break;
            }
        }
        return out;
    }

    /** Llegó el canal del artista: se muestra y se pide su página para sacar los álbumes (y para abrirlo al tocarlo). */
    private void onArtistFound(ContentService service, Video artist, int gen) {
        mArtist = artist;
        mMusicAdapter.setArtist(artist);
        mArtistLoading = true;

        MediaItem item = artist.mediaItem;
        mMusicBag.add((item != null ? service.getChannelObserve(item) : service.getChannelObserve(artist.channelId)).subscribe(
                groups -> {
                    // Los álbumes se convierten aquí, fuera del hilo principal
                    List<Video> albums = new ArrayList<>();
                    for (MediaGroup g : groups) {
                        if (isAlbums(g)) {
                            albums = collectVideos(Collections.singletonList(g), MAX_ROW_ITEMS, false);
                            break;
                        }
                    }
                    final List<Video> found = albums;
                    runOnUi(() -> {
                        if (gen != mMusicGen) {
                            return;
                        }
                        mArtistGroups.addAll(groups);
                        if (!found.isEmpty()) {
                            mMusicAdapter.setAlbums(found);
                        }
                        if (mOpenArtistWhenLoaded) {
                            openArtist();
                        }
                    });
                },
                error -> {
                    Log.e(TAG, "página del canal: %s", error.getMessage());
                    runOnUi(() -> artistLoadEnded(gen));
                },
                () -> runOnUi(() -> artistLoadEnded(gen))));
    }

    private void artistLoadEnded(int gen) {
        if (gen != mMusicGen) {
            return;
        }
        mArtistLoading = false;
        if (mOpenArtistWhenLoaded) {
            openArtist();
        }
    }

    private static boolean isAlbums(MediaGroup group) {
        String title = group != null ? group.getTitle() : null;
        // «Álbumes» / «Albums»: se compara sin la inicial para no depender de mayúsculas ni tildes
        return title != null && title.toLowerCase().contains("lbum") && group.getMediaItems() != null && !group.getMediaItems().isEmpty();
    }

    /**
     * Abre el artista en la pantalla de lista que ya usa la app (la móvil no tiene pantalla de canal): su primer estante
     * que no sea de álbumes. Si la página aún carga espera a que llegue; si falló, hace lo de siempre con un canal.
     */
    private void openArtist() {
        if (mArtist == null) {
            return;
        }
        MediaGroup pick = null;
        for (MediaGroup g : mArtistGroups) {
            if (g != null && g.getMediaItems() != null && !g.getMediaItems().isEmpty() && !isAlbums(g)) {
                pick = g;
                break;
            }
        }
        if (pick == null) {
            if (mArtistLoading) {
                mOpenArtistWhenLoaded = true;
            } else {
                mOpenArtistWhenLoaded = false;
                mPresenter.onVideoItemClicked(mArtist);
            }
            return;
        }
        mOpenArtistWhenLoaded = false;
        PlaybackFragment.sOpenedFromMusic = true;
        PlaybackFragment.sOriginFresh = true;
        ChannelUploadsPresenter presenter = ChannelUploadsPresenter.instance(requireActivity());
        presenter.clear();
        presenter.setChannel(mArtist);
        presenter.update(pick);
    }

    /** Tarjetas de color de la cuadrícula: al tocar una se escribe su nombre en el campo y se busca. */
    private class CategoryAdapter extends RecyclerView.Adapter<CategoryAdapter.Holder> {
        private final float mRadius = getResources().getDisplayMetrics().density * 12;

        class Holder extends RecyclerView.ViewHolder {
            final TextView label;

            Holder(View v) {
                super(v);
                label = (TextView) v;
                v.setOnClickListener(x -> {
                    int pos = getBindingAdapterPosition();
                    if (pos != RecyclerView.NO_POSITION && mInput != null) {
                        String term = getString(CATEGORY_NAMES[pos]);
                        setInputText(term);
                        doSearch(term);
                    }
                });
            }
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_search_category, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder h, int position) {
            h.label.setText(CATEGORY_NAMES[position]);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(CATEGORY_COLORS[position]);
            bg.setCornerRadius(mRadius);
            h.label.setBackground(bg);
        }

        @Override
        public int getItemCount() {
            return CATEGORY_NAMES.length;
        }
    }

    // ---- SearchView ----

    @Override
    public void updateSearch(VideoGroup group) {
        runOnUi(() -> {
            if (group == null) {
                return;
            }

            List<Video> toAdd = new ArrayList<>();

            // NOTA: no se usa group.getVideos(): lanza NullPointerException si el grupo no tiene lista
            for (int i = 0; i < group.getSize(); i++) {
                Video video = group.get(i);

                if (video == null || video.isContinuation() || mVideos.contains(video) || toAdd.contains(video)) {
                    continue;
                }

                // En Música el canal y las listas van en sus secciones: aquí solo canciones sueltas
                if (mFromMusic && (!video.hasVideo() || video.isMix())) {
                    continue;
                }

                toAdd.add(video);
            }

            if (!toAdd.isEmpty()) {
                int start = mVideos.size();
                mVideos.addAll(toAdd);
                if (mFromMusic) {
                    mMusicAdapter.onSongsAdded(toAdd.size());
                } else {
                    mAdapter.notifyItemRangeInserted(start, toAdd.size());
                }
            }
        });
    }

    @Override
    @SuppressWarnings("NotifyDataSetChanged")
    public void clearSearch() {
        runOnUi(() -> {
            mVideos.clear();
            mLastScrollEndVideo = null;
            if (mFromMusic) {
                mMusicAdapter.onSongsCleared();
            } else {
                mAdapter.notifyDataSetChanged();
            }
        });
    }

    @Override
    @SuppressWarnings("NotifyDataSetChanged")
    public void clearSearchTags() {
        runOnUi(() -> {
            mSuggestions.clear();
            mSuggestionAdapter.notifyDataSetChanged();
            mSuggestionList.setVisibility(View.GONE);
        });
    }

    @Override
    public void removeSearchTag(Tag tag) {
        runOnUi(() -> {
            int pos = tag == null ? -1 : mSuggestions.indexOf(tag.tag);
            if (pos >= 0) {
                mSuggestions.remove(pos);
                mSuggestionAdapter.notifyItemRemoved(pos);
            }
        });
    }

    @Override
    public void setTagsProvider(MediaServiceSearchTagProvider provider) {
        mTagsProvider = provider;
    }

    @Override
    public void showProgressBar(boolean show) {
        runOnUi(() -> mProgress.setVisibility(show ? View.VISIBLE : View.GONE));
    }

    @Override
    public void startSearch(String searchText) {
        if (mInput == null) {
            return;
        }

        if (TextUtils.isEmpty(searchText)) {
            // Pantalla recién abierta: campo enfocado, teclado y el historial de búsquedas
            startVoiceRecognition();
            return;
        }

        setInputText(searchText);
        doSearch(searchText);
    }

    @Override
    public String getSearchText() {
        return mInput != null ? mInput.getText().toString() : "";
    }

    @Override
    public void startVoiceRecognition() {
        if (mInput == null) {
            return;
        }
        // Sin voz por ahora: solo se deja el campo listo para escribir
        mInput.requestFocus();
        // El teclado se pide ya con la ventana armada
        mInput.post(this::showKeyboard);
        scheduleSuggestions();
    }

    /** Lista de sugerencias o historial: una fila por texto, con la flecha para copiarlo al campo sin buscar. */
    private class SuggestionAdapter extends RecyclerView.Adapter<SuggestionAdapter.Holder> {
        boolean mHistory;

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_search_suggestion, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder h, int position) {
            h.text.setText(mSuggestions.get(position));
            h.icon.setImageResource(mHistory ? R.drawable.ic_history : R.drawable.ic_search);
        }

        @Override
        public int getItemCount() {
            return mSuggestions.size();
        }

        class Holder extends RecyclerView.ViewHolder {
            final ImageView icon;
            final TextView text;

            Holder(View v) {
                super(v);
                icon = v.findViewById(R.id.suggestion_icon);
                text = v.findViewById(R.id.suggestion_text);

                v.setOnClickListener(x -> {
                    int pos = getBindingAdapterPosition();
                    if (pos != RecyclerView.NO_POSITION) {
                        String s = mSuggestions.get(pos);
                        setInputText(s);
                        doSearch(s);
                    }
                });
                v.findViewById(R.id.suggestion_fill).setOnClickListener(x -> {
                    int pos = getBindingAdapterPosition();
                    if (pos != RecyclerView.NO_POSITION) {
                        // Copia al campo y sigue sugiriendo a partir de ahí, sin buscar
                        setInputText(mSuggestions.get(pos));
                        mInput.requestFocus();
                        scheduleSuggestions();
                    }
                });
            }
        }
    }
}
