package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerConstants;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.ChannelUploadsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.ChannelUploadsView;

import java.util.ArrayList;
import java.util.List;

import io.reactivex.schedulers.Schedulers;

/**
 * Lista de videos de una playlist, Mix, álbum o canal. Vive dentro de BrowseFragment (hijo, en {@code uploads_frame}),
 * así la barra inferior y la barrita del reproductor siguen visibles y, al abrir el reproductor desde aquí,
 * detrás queda esta lista (el reproductor puede hacer el morph a la barrita). Antes era una Activity propia.
 * Lo abre/cierra BrowseFragment#showUploads / #closeUploads.
 */
public class ChannelUploadsFragment extends Fragment implements ChannelUploadsView {
    // Última marca de origen consumida y cuándo: una segunda apertura muy seguida (sOriginFresh ya consumido) la reutiliza
    private static boolean sLastFromMusic;
    private static long sLastConsumedAt;
    private static final long REUSE_WINDOW_MS = 1500;
    private ChannelUploadsPresenter mPresenter;
    private final List<Video> mVideos = new ArrayList<>();
    private PlaylistVideoAdapter mAdapter;
    private TextView mTitleView;
    private View mProgress;
    private Video mLastScrollEndVideo;
    private boolean mFirstResume = true;
    private boolean mFromMusic;
    private CardGridLayoutManager mLayoutManager;
    private String mListPlaylistId;
    // Cabecera de la lista (solo desde Música): primera fila de la lista, antes de las canciones
    private View mHeader;
    private ImageView mHeaderCover;
    private TextView mHeaderName;
    private TextView mHeaderCount;
    private View mHeaderPills;
    private ImageButton mMenuButton;
    private String mCoverUrl;
    private TextView mHeaderEmpty;
    private TextView mHeaderDownload;
    // Avisa (en el hilo principal) cada cambio de la descarga de listas; registrado mientras hay vista
    private final Runnable mDownloadListener = this::bindDownload;
    private boolean mMenuPending; // el ⋮ está comprobando en otro hilo si la lista ya está bajada
    // La carga terminó y no hay canciones (lista vacía o se quitó la última): estado vacío y carátula vacía
    private boolean mEmpty;
    // Último grupo recibido: trae la clave de la siguiente página (sin clave al terminar la lista)
    private MediaGroup mLastMediaGroup;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // ¿Se llegó aquí desde la sección Música? Se consume la marca para que no quede colgada
        long now = SystemClock.uptimeMillis();
        if (PlaybackFragment.sOriginFresh) {
            mFromMusic = PlaybackFragment.sOpenedFromMusic;
            sLastFromMusic = mFromMusic;
            sLastConsumedAt = now;
        } else {
            mFromMusic = sLastConsumedAt != 0 && now - sLastConsumedAt < REUSE_WINDOW_MS && sLastFromMusic;
        }
        PlaybackFragment.sOriginFresh = false;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.fragment_channel_uploads, container, false);

        mTitleView = root.findViewById(R.id.uploads_title);
        mProgress = root.findViewById(R.id.uploads_progress);
        root.findViewById(R.id.uploads_back).setOnClickListener(v -> closeSelf());

        mPresenter = ChannelUploadsPresenter.instance(requireContext());

        mAdapter = new PlaylistVideoAdapter(mVideos, getResources().getDisplayMetrics().widthPixels, mFromMusic, new PlaylistVideoAdapter.Listener() {
            @Override
            public void onClick(Video video) {
                openSong(video);
            }

            @Override
            public void onLongClick(Video video) {
                if (mFromMusic && video.videoId != null) {
                    // Hoja de opciones de Música; en una lista propia suma «Quitar de esta lista»
                    SongMenuSheet.Options options = new SongMenuSheet.Options();
                    if (BrowseFragment.isOwnList(mListPlaylistId)) {
                        options.listId = mListPlaylistId;
                        options.onRemovedFromList = () -> removeRow(video);
                    }
                    SongMenuSheet.show(requireActivity(), video, options);
                } else {
                    mPresenter.onVideoItemLongClicked(video);
                }
            }
        });

        RecyclerView list = root.findViewById(R.id.uploads_list);
        final CardGridLayoutManager layoutManager = new CardGridLayoutManager(requireContext(),
                mFromMusic ? 1 : VideoCardBinder.columns(getResources().getConfiguration()));
        mLayoutManager = layoutManager;
        list.setLayoutManager(layoutManager);
        if (mFromMusic) {
            setupHeader(inflater, list, root);
            list.setAdapter(new ConcatAdapter(new HeaderAdapter(mHeader), mAdapter));
        } else {
            list.setAdapter(mAdapter);
        }
        final int headerRows = mFromMusic ? 1 : 0;

        // Paginación: al acercarse al final se avisa al presenter, una vez por cada "último video"
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy <= 0 || mVideos.isEmpty()) {
                    return;
                }

                if (layoutManager.findLastVisibleItemPosition() >= mVideos.size() - 3 + headerRows) {
                    Video lastVideo = mVideos.get(mVideos.size() - 1);

                    if (lastVideo != mLastScrollEndVideo) {
                        mLastScrollEndVideo = lastVideo;
                        mPresenter.onScrollEnd(lastVideo);
                    }
                }
            }
        });

        return root;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        // Igual que TV: setView y onViewInitialized cuando la vista ya está armada
        mPresenter.setView(this);
        mPresenter.onViewInitialized();
        if (mFromMusic) {
            SongQueue.addListener(mDownloadListener);
        }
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

        SongQueue.removeListener(mDownloadListener);
        mLayoutManager = null;
        mHeaderDownload = null;
        mMenuPending = false;
        // Se anula todo lo de la vista: los avisos tardíos del presenter se descartan en runOnUi
        mAdapter = null;
        mHeader = null;
        mHeaderCover = null;
        mHeaderName = null;
        mHeaderCount = null;
        mHeaderPills = null;
        mHeaderEmpty = null;
        mMenuButton = null;
        mTitleView = null;
        mProgress = null;
        if (mPresenter != null) {
            mPresenter.onViewDestroyed();
        }
    }

    /** Toque en una canción (o ▶ / aleatorio de la cabecera): la abre en el reproductor, con la lista de Música si hay. */
    private void openSong(Video video) {
        if (mFromMusic) {
            // Lista de Música: el tema sale en la playlist, no sola (así «Siguientes» sigue la lista)
            if (TextUtils.isEmpty(video.playlistId)) {
                video.playlistId = mListPlaylistId;
            }
            if (video.playlistIndex < 0) {
                int pos = mVideos.indexOf(video);
                if (pos >= 0) {
                    video.playlistIndex = pos;
                }
            }
            shareSongList(video);
        }
        // Reproductor decide el modo (música/normal) en su próximo setVideo
        PlaybackFragment.sOpenedFromMusic = mFromMusic;
        PlaybackFragment.sOriginFresh = true;
        mPresenter.onVideoItemClicked(video);
    }

    /** La canción ya no está en la lista (se quitó): la fila se va y las de abajo se renumeran. */
    private void removeRow(Video video) {
        int pos = mVideos.indexOf(video);
        if (pos >= 0 && mAdapter != null) {
            mVideos.remove(pos);
            mEmpty = mVideos.isEmpty();
            mAdapter.notifyItemRemoved(pos);
            mAdapter.notifyItemRangeChanged(pos, mVideos.size() - pos); // renumera las filas de abajo
            bindHeader();
        }
    }

    // ---- Cabecera (listas abiertas desde Música) ----

    private void setupHeader(LayoutInflater inflater, RecyclerView list, View root) {
        mHeader = inflater.inflate(R.layout.header_music_list, list, false);
        mHeaderCover = mHeader.findViewById(R.id.list_cover);
        MusicSheet.roundCorners(mHeaderCover, 12);
        mHeaderName = mHeader.findViewById(R.id.list_name);
        mHeaderCount = mHeader.findViewById(R.id.list_count);
        mHeaderPills = mHeader.findViewById(R.id.list_pills);
        mHeaderEmpty = mHeader.findViewById(R.id.list_empty);
        mHeaderDownload = mHeader.findViewById(R.id.list_download);
        mHeader.findViewById(R.id.list_share).setOnClickListener(v -> shareList());
        mHeader.findViewById(R.id.list_play).setOnClickListener(v -> {
            if (!mVideos.isEmpty()) {
                openSong(mVideos.get(0));
            }
        });
        mHeader.findViewById(R.id.list_shuffle).setOnClickListener(v -> {
            if (!mVideos.isEmpty()) {
                // Modo aleatorio del reproductor (el mismo botón de la pantalla Canción) y arranca en una al azar
                PlayerData.instance(requireContext()).setPlaybackMode(PlayerConstants.PLAYBACK_MODE_SHUFFLE);
                openSong(mVideos.get((int) (Math.random() * mVideos.size())));
            }
        });
        mHeader.findViewById(R.id.list_pill_name).setOnClickListener(v -> renameList());
        // El nombre ya va en grande en la cabecera: se esconde el de la barra (el ⋮ conserva su sitio)
        mTitleView.setVisibility(View.INVISIBLE);
        mMenuButton = root.findViewById(R.id.uploads_menu);
        mMenuButton.setOnClickListener(v -> showListMenu());
    }

    /** Pone nombre, cuenta, carátula y botones según lo que ya llegó; se llama al cambiar la lista, no al desplazar. */
    private void bindHeader() {
        if (mHeader == null) {
            return;
        }
        mHeaderName.setText(mTitleView != null ? mTitleView.getText() : "");
        int n = mVideos.size();
        String count = getResources().getQuantityString(R.plurals.mobile_list_songs_count, n, n);
        MediaGroup last = mLastMediaGroup;
        if (last != null && last.getNextPageKey() != null) {
            count = count.replaceFirst(String.valueOf(n), n + "+"); // faltan páginas por cargar
        }
        mHeaderCount.setText(n > 0 || mEmpty ? count : "");
        mHeaderEmpty.setVisibility(mEmpty ? View.VISIBLE : View.GONE);
        // Sin canciones no hay nada que reproducir
        int playVis = mEmpty ? View.GONE : View.VISIBLE;
        mHeader.findViewById(R.id.list_play).setVisibility(playVis);
        mHeader.findViewById(R.id.list_shuffle).setVisibility(playVis);

        // Carátula de la lista si salió en «Tus listas»; si no, la de la primera canción. Vacía: la carátula vacía
        // (la de «Tus listas» puede seguir siendo la de la canción que se acaba de quitar)
        Video known = BrowseFragment.ownList(mListPlaylistId);
        String cover = null;
        if (!mEmpty) {
            cover = known != null ? known.getCardImageUrl() : null;
            if (TextUtils.isEmpty(cover) && n > 0) {
                cover = mVideos.get(0).getCardImageUrl(); // la tarjeta de una lista recién llenada aún no trae carátula
            }
        }
        if (!TextUtils.equals(cover, mCoverUrl)) {
            mCoverUrl = cover;
            MusicSheet.setCover(mHeaderCover, cover, 220);
        }
        mHeaderPills.setVisibility(isOwnList() ? View.VISIBLE : View.GONE);
        mMenuButton.setVisibility(mListPlaylistId != null ? View.VISIBLE : View.GONE);
        bindDownload();
    }

    /** La línea de la cabecera: solo si la descarga en curso o en pausa es la de esta lista. */
    private void bindDownload() {
        if (mHeaderDownload == null || getContext() == null) {
            return;
        }
        SongQueue.Status status = SongQueue.status(getContext());
        if (status == null || !status.listId.equals(mListPlaylistId)) {
            mHeaderDownload.setVisibility(View.GONE);
            return;
        }
        mHeaderDownload.setText(status.line(getContext()));
        mHeaderDownload.setVisibility(View.VISIBLE);
    }

    private boolean canDownloadList() {
        return mFromMusic && mListPlaylistId != null && !PlaybackFragment.isRadioListId(mListPlaylistId) && !mVideos.isEmpty();
    }

    private boolean isOwnList() {
        return mFromMusic && BrowseFragment.isOwnList(mListPlaylistId);
    }

    private void shareList() {
        if (!TextUtils.isEmpty(mListPlaylistId)) {
            Utils.displaySharePlaylistDialog(requireContext(), mListPlaylistId);
        }
    }

    /**
     * ⋮ de la lista. Si ya están todas las páginas, antes se mira en otro hilo si todo está bajado (es un acceso
     * al almacenamiento por canción).
     */
    private void showListMenu() {
        if (mListPlaylistId == null || mTitleView == null || mMenuPending) {
            return;
        }
        SongQueue.Status status = SongQueue.status(requireContext());
        boolean active = status != null && status.listId.equals(mListPlaylistId);
        if (active || !canDownloadList() || SongQueue.hasMorePages(mLastMediaGroup)) {
            openListMenu(false);
            return;
        }
        mMenuPending = true;
        final Context app = requireContext().getApplicationContext();
        final List<Video> videos = new ArrayList<>(mVideos);
        Schedulers.io().scheduleDirect(() -> {
            final boolean all = SongQueue.allDownloaded(app, videos);
            runOnUi(() -> {
                mMenuPending = false;
                openListMenu(all);
            });
        });
    }

    /** Compartir, la descarga y, si la lista es del usuario, Cambiar nombre y Eliminar lista. */
    private void openListMenu(boolean allDownloaded) {
        if (mListPlaylistId == null || mTitleView == null) {
            return;
        }
        ListMenuSheet menu = new ListMenuSheet()
                .add(R.drawable.ic_share, getString(R.string.mobile_menu_share), this::shareList);
        addDownloadRows(menu, allDownloaded);
        if (isOwnList()) {
            menu.add(R.drawable.ic_edit, getString(R.string.mobile_list_rename), this::renameList)
                    .add(R.drawable.ic_delete, getString(R.string.mobile_list_delete), this::deleteList);
        }
        Video known = BrowseFragment.ownList(mListPlaylistId);
        menu.show(requireContext(), mTitleView.getText(), mHeaderCount != null ? mHeaderCount.getText() : null, mCoverUrl != null ? mCoverUrl
                : (known != null && !mEmpty ? known.getCardImageUrl() : null));
    }

    private void addDownloadRows(ListMenuSheet menu, boolean allDownloaded) {
        if (!mFromMusic) {
            return;
        }
        final Context app = requireContext().getApplicationContext();
        SongQueue.Status status = SongQueue.status(app);
        if (status != null && status.listId.equals(mListPlaylistId)) {
            if (status.preparing) {
                // Todavía no hay nada que pausar
            } else if (status.paused) {
                menu.add(R.drawable.ic_mini_play, getString(R.string.mobile_queue_resume), () -> SongQueue.resumeFromUi(app));
            } else {
                menu.add(R.drawable.ic_mini_pause, getString(R.string.mobile_queue_pause), SongQueue::pause);
            }
            menu.add(R.drawable.ic_close, getString(R.string.mobile_queue_stop), () -> SongQueue.stop(app));
        } else if (canDownloadList()) {
            if (allDownloaded) {
                menu.add(R.drawable.ic_download_done, getString(R.string.mobile_queue_complete), () -> { });
            } else {
                menu.add(R.drawable.ic_download, getString(R.string.mobile_queue_download), this::downloadList);
            }
        }
    }

    private void downloadList() {
        if (!canDownloadList() || mTitleView == null) {
            return;
        }
        final Context context = requireContext();
        SongQueue.Status status = SongQueue.status(context);
        if (status != null) {
            MessageHelpers.showMessage(context.getApplicationContext(),
                    status.paused ? R.string.mobile_queue_busy_paused : R.string.mobile_queue_busy, status.title);
            return;
        }
        if (!SongDownloads.isConnected(context)) {
            MessageHelpers.showMessage(context.getApplicationContext(), R.string.mobile_download_no_network);
            return;
        }
        // Copia de lo que hay ahora: el diálogo o la carga pueden durar más que la pantalla
        final String id = mListPlaylistId;
        final String title = mTitleView.getText().toString();
        final List<Video> videos = new ArrayList<>(mVideos);
        final MediaGroup last = mLastMediaGroup;
        if (!DataSaver.isMetered(context)) {
            startDownload(id, title, videos, last, false);
            return;
        }
        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.mobile_queue_metered_title)
                .setMessage(R.string.mobile_queue_metered_message)
                .setPositiveButton(R.string.mobile_queue_metered_ok, (d, w) -> startDownload(id, title, videos, last, true))
                .setNegativeButton(R.string.mobile_menu_cancel, null)
                .show();
    }

    private void startDownload(String id, String title, List<Video> videos, MediaGroup last, boolean metered) {
        if (getContext() == null) {
            return;
        }
        SongQueue.start(getContext(), id, title, videos, last, metered);
        // Android 13+: sin el permiso no se ve el avance, pero la descarga funciona igual
        if (Build.VERSION.SDK_INT >= 33
                && requireContext().checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 2);
        }
    }

    private void renameList() {
        if (!isOwnList() || mTitleView == null) {
            return;
        }
        final String current = mTitleView.getText().toString();
        MusicListActions.rename(requireContext(), mListPlaylistId, current, newName -> {
            // El aviso puede llegar con la vista ya cerrada
            if (mTitleView != null) {
                mTitleView.setText(newName);
                bindHeader();
            }
            BrowseFragment.refreshOwnLists(); // «Tus listas» muestra el nombre nuevo
        });
    }

    private void deleteList() {
        if (!isOwnList() || mTitleView == null) {
            return;
        }
        final String id = mListPlaylistId;
        MusicListActions.delete(requireContext(), id, mTitleView.getText().toString(), () -> {
            if (isAdded()) {
                closeSelf();
            }
            BrowseFragment.onListDeleted(id);
        });
    }

    /** La cabecera es una sola fila al principio de la lista: se arma una vez y se reutiliza. */
    private static final class HeaderAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final View mView;

        HeaderAdapter(View view) {
            mView = view;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new RecyclerView.ViewHolder(mView) {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        }

        @Override
        public int getItemCount() {
            return 1;
        }
    }

    /** Cierra la lista (la anfitriona vuelve a la pantalla de origen si la hay). */
    private void closeSelf() {
        Fragment parent = getParentFragment();
        if (parent instanceof BrowseFragment) {
            ((BrowseFragment) parent).closeUploads(true);
        }
    }

    /**
     * Deja al reproductor una copia de la lista que está en pantalla (todas las páginas cargadas): su «Siguientes» y el
     * paso al siguiente tema usan la lista completa. Cada tema lleva playlistId y su posición real, así tocar
     * una fila de la hoja sigue dentro de la lista. Las radios (RD) no son listas finitas: no se comparten.
     * Solo corre al tocar un tema.
     */
    private void shareSongList(Video clicked) {
        String listId = !TextUtils.isEmpty(mListPlaylistId) ? mListPlaylistId : clicked.playlistId;
        if (TextUtils.isEmpty(listId) || PlaybackFragment.isRadioListId(listId)) {
            return;
        }

        List<Video> copy = new ArrayList<>(mVideos.size());
        for (int i = 0; i < mVideos.size(); i++) {
            Video v = mVideos.get(i);
            if (v.videoId == null) {
                continue;
            }
            if (TextUtils.isEmpty(v.playlistId)) {
                v.playlistId = listId;
            }
            if (v.playlistIndex < 0) {
                v.playlistIndex = i;
            }
            copy.add(v);
        }
        PlaybackFragment.sPendingSongList = copy;
        PlaybackFragment.sPendingSongListId = listId;
        // Si la lista aún no terminó de paginar, el reproductor carga el resto en segundo plano
        MediaGroup last = mLastMediaGroup;
        PlaybackFragment.sPendingSongGroup = last != null && last.getNextPageKey() != null ? last : null;
    }

    @Override
    public void update(VideoGroup group) {
        runOnUi(() -> {
            if (mAdapter == null || group == null) {
                return;
            }

            if (group.getMediaGroup() != null) {
                mLastMediaGroup = group.getMediaGroup();
            }

            // El título viene en el primer grupo; si no trae, queda vacío
            if (TextUtils.isEmpty(mTitleView.getText())) {
                // Videos de un canal (Ir al canal): el grupo se llama «Videos»; arriba va el nombre del canal
                Video channel = mPresenter != null ? mPresenter.getChannel() : null;
                if (!mFromMusic && channel != null && !TextUtils.isEmpty(channel.channelId) && !TextUtils.isEmpty(channel.getTitle())
                        && TextUtils.isEmpty(channel.playlistId)) {
                    mTitleView.setText(channel.getTitle());
                } else if (group.getTitle() != null) {
                    mTitleView.setText(group.getTitle());
                }
            }

            List<Video> toAdd = new ArrayList<>();

            // NOTA: no se usa group.getVideos(): lanza NullPointerException si el grupo no tiene lista
            for (int i = 0; i < group.getSize(); i++) {
                Video video = group.get(i);

                if (video == null || video.isContinuation() || mVideos.contains(video) || toAdd.contains(video)) {
                    continue;
                }

                // Lista de Música: el tema relacionado que el reproductor abre tras la última (radio RD) se cuela
                // en el grupo de esta pantalla al volver; no pertenece a la lista
                if (mFromMusic && mListPlaylistId != null && !TextUtils.isEmpty(video.playlistId) && !mListPlaylistId.equals(video.playlistId)) {
                    continue;
                }

                if (mListPlaylistId == null && !TextUtils.isEmpty(video.playlistId)) {
                    mListPlaylistId = video.playlistId;
                }

                toAdd.add(video);
            }

            if (!toAdd.isEmpty()) {
                int start = mVideos.size();
                mVideos.addAll(toAdd);
                mEmpty = false;
                mAdapter.notifyItemRangeInserted(start, toAdd.size());
            }
            bindHeader();
        });
    }

    /** Para una lista distinta en la misma pantalla. No va en clear(): al refrescar la misma lista se conserva la posición. */
    void scrollToTop() {
        if (mLayoutManager != null) {
            mLayoutManager.scrollToPosition(0);
        }
    }

    @Override
    @SuppressWarnings("NotifyDataSetChanged")
    public void clear() {
        runOnUi(() -> {
            mVideos.clear();
            mLastMediaGroup = null;
            mLastScrollEndVideo = null;
            // La misma pantalla se reutiliza para otra lista: título y playlist de la anterior no valen
            mListPlaylistId = null;
            mTitleView.setText("");
            mCoverUrl = null;
            mEmpty = false;
            mAdapter.notifyDataSetChanged();
            bindHeader();
        });
    }

    @Override
    public void showProgressBar(boolean show) {
        runOnUi(() -> {
            mProgress.setVisibility(show ? View.VISIBLE : View.GONE);
            if (!show && mFromMusic && mVideos.isEmpty() && mHeader != null) {
                markEmpty();
            }
        });
    }

    /**
     * La carga terminó sin canciones. Una lista vacía no emite ningún grupo (ni título ni id): se toman de la tarjeta que se
     * tocó. Solo se marca si la lista es propia: en otras, vacío es más bien un fallo de carga.
     */
    private void markEmpty() {
        Video channel = mPresenter != null ? mPresenter.getChannel() : null;
        if (mListPlaylistId == null && channel != null && BrowseFragment.isOwnList(channel.playlistId)) {
            mListPlaylistId = channel.playlistId;
            if (TextUtils.isEmpty(mTitleView.getText()) && channel.getTitle() != null) {
                mTitleView.setText(channel.getTitle());
            }
        }
        if (!isOwnList()) {
            return;
        }
        mEmpty = true;
        bindHeader();
    }

    /** Corre en el hilo principal y solo si la vista sigue viva (los avisos del presenter pueden llegar tarde o desde otro hilo). */
    private void runOnUi(Runnable action) {
        Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        activity.runOnUiThread(() -> {
            if (mAdapter != null && mTitleView != null && mProgress != null && isAdded()) {
                action.run();
            }
        });
    }
}
