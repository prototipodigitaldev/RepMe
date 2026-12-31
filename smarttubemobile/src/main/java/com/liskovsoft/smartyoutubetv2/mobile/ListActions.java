package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemMetadata;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Playlist;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SimpleMediaItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.VideoActionPresenter;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.youtubeapi.service.YouTubeMediaItemService;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import io.reactivex.Observable;
import io.reactivex.schedulers.Schedulers;

/**
 * Acciones sobre una lista o un álbum de Música sin abrirlo (toque largo en una tarjeta): reproducir, agregar a
 * Siguientes, descargar, guardar y compartir. La descarga es la misma que usa la pantalla de la lista.
 * Todo se llama desde el hilo principal; las canciones se piden al tocar la opción, no al abrir la hoja.
 */
final class ListActions {
    private static final String TAG = "ListActions";
    private static final int TIMEOUT_S = 20;
    private static final int MAX_PAGES = 40; // contra ciclos de continuación
    private static final int MAX_EMPTY_PAGES = 3;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // Pedidos en curso («acción:lista»): otro toque en la misma opción se ignora. Solo en el hilo principal
    private static final Set<String> sBusy = new HashSet<>();

    /** Lo que llegó de la lista. */
    private static final class Loaded {
        String id; // el mismo que toma la pantalla de la lista: el de sus canciones
        String title;
        final List<Video> videos = new ArrayList<>();
        MediaGroup last; // con la clave de la página siguiente, si queda
    }

    private interface OnLoaded {
        void onLoaded(Loaded list);
    }

    private ListActions() {
    }

    /**
     * Clave de la lista si la tarjeta es una lista, álbum o mix; null si es una canción (aunque venga de una lista) o un
     * artista. Misma regla que el toque: con video solo cuenta como lista si es un mix.
     */
    @Nullable
    static String listId(Video video) {
        if (video == null || (video.hasVideo() && !video.isMix())) {
            return null;
        }
        if (!TextUtils.isEmpty(video.playlistId)) {
            return video.playlistId;
        }
        String channelId = video.channelId;
        return channelId != null && channelId.startsWith("VL") ? channelId.substring(2) : null;
    }

    /** Abre la hoja de la tarjeta si es una lista; false si no lo es. */
    static boolean show(Activity activity, Video card) {
        final String id = listId(card);
        if (id == null) {
            return false;
        }
        final Context app = activity.getApplicationContext();
        final boolean radio = PlaybackFragment.isRadioListId(id);
        ListMenuSheet menu = new ListMenuSheet();
        addRows(menu, activity, card, id);
        if (!radio && SongMenuSheet.isSigned() && !BrowseFragment.isOwnList(id)) {
            menu.add(R.drawable.ic_playlist_add, activity.getString(R.string.mobile_list_save_to_library),
                    () -> save(app, card, id));
        }
        menu.add(R.drawable.ic_share, activity.getString(R.string.mobile_menu_share),
                () -> Utils.displaySharePlaylistDialog(activity, id));
        menu.show(activity, card.getTitle() != null ? card.getTitle() : "", card.getSecondTitle(), card.getCardImageUrl());
        return true;
    }

    /** Reproducir, Agregar a Siguientes y la descarga (las radios no tienen fin: solo Reproducir). */
    static void addRows(ListMenuSheet menu, Activity activity, Video card, String id) {
        final Context app = activity.getApplicationContext();
        menu.add(R.drawable.ic_mini_play, activity.getString(R.string.mobile_list_play), () -> play(activity, card, id));
        if (PlaybackFragment.isRadioListId(id)) {
            return;
        }
        menu.add(R.drawable.ic_queue_music, activity.getString(R.string.mobile_menu_add_to_next), () -> addToNext(app, card, id));
        if (!addQueueRows(menu, app, id)) {
            menu.add(R.drawable.ic_download, activity.getString(R.string.mobile_queue_download),
                    () -> download(activity, card, id));
        }
    }

    /** Pausar o reanudar y detener, si la lista que se está descargando (o en pausa) es esta. */
    static boolean addQueueRows(ListMenuSheet menu, Context app, String id) {
        SongQueue.Status status = SongQueue.status(app);
        if (status == null || !status.listId.equals(id)) {
            return false;
        }
        if (status.preparing) {
            // Todavía no hay nada que pausar
        } else if (status.paused) {
            menu.add(R.drawable.ic_mini_play, app.getString(R.string.mobile_queue_resume), () -> SongQueue.resumeFromUi(app));
        } else {
            menu.add(R.drawable.ic_mini_pause, app.getString(R.string.mobile_queue_pause), SongQueue::pause);
        }
        menu.add(R.drawable.ic_close, app.getString(R.string.mobile_queue_stop), () -> SongQueue.stop(app));
        return true;
    }

    // ---- Acciones ----

    private static void play(Activity activity, Video card, String id) {
        final WeakReference<Activity> ref = new WeakReference<>(activity);
        final Context app = activity.getApplicationContext();
        load(app, card, id, "play", list -> {
            Activity alive = alive(ref);
            if (alive == null) {
                return;
            }
            // Lo mismo que deja la pantalla de la lista al tocar la primera: «Siguientes» y el avance usan la lista
            if (!PlaybackFragment.isRadioListId(list.id)) {
                for (int i = 0; i < list.videos.size(); i++) {
                    Video video = list.videos.get(i);
                    if (TextUtils.isEmpty(video.playlistId)) {
                        video.playlistId = list.id;
                    }
                    if (video.playlistIndex < 0) {
                        video.playlistIndex = i;
                    }
                }
                PlaybackFragment.sPendingSongList = new ArrayList<>(list.videos);
                PlaybackFragment.sPendingSongListId = list.id;
                PlaybackFragment.sPendingSongGroup =
                        list.last != null && list.last.getNextPageKey() != null ? list.last : null;
            }
            PlaybackFragment.sOpenedFromMusic = true;
            PlaybackFragment.sOriginFresh = true;
            VideoActionPresenter.instance(alive).apply(list.videos.get(0));
        });
    }

    /** Todas las canciones, en orden, al final de la cola; el aviso dice cuántas entraron de verdad. */
    private static void addToNext(Context app, Video card, String id) {
        // La cola recorta por delante al pasar su tamaño (según la RAM): una menos, para la que suena
        final int max = (Utils.isEnoughRam() ? 300 : 50) - 1;
        load(app, card, id, "next", max, list -> {
            Playlist queue = Playlist.instance();
            Video current = queue.getCurrent();
            int count = 0;
            for (int i = 0; i < list.videos.size() && count < max; i++) {
                Video video = list.videos.get(i);
                if (video.equals(current)) {
                    continue;
                }
                video.fromQueue = true; // igual que «Agregar a la cola» de common
                queue.add(video);
                count++;
            }
            PlaybackFragment.onUserQueueChanged();
            MessageHelpers.showMessage(app,
                    app.getResources().getQuantityString(R.plurals.mobile_menu_added_next_count, count, count));
        });
    }

    private static void download(Activity activity, Video card, String id) {
        final Context app = activity.getApplicationContext();
        if (!canStartDownload(app)) {
            return; // antes de pedir nada
        }
        final WeakReference<Activity> ref = new WeakReference<>(activity);
        load(app, card, id, "download", list -> {
            Activity alive = alive(ref);
            if (alive != null) {
                // Solo la primera página: SongQueue pide las que faltan
                confirmDownload(alive, list.id, list.title, list.videos, list.last);
            }
        });
    }

    private static boolean canStartDownload(Context app) {
        SongQueue.Status status = SongQueue.status(app);
        if (status != null) {
            MessageHelpers.showMessage(app,
                    status.paused ? R.string.mobile_queue_busy_paused : R.string.mobile_queue_busy, status.title);
            return false;
        }
        if (!SongDownloads.isConnected(app)) {
            MessageHelpers.showMessage(app, R.string.mobile_download_no_network);
            return false;
        }
        return true;
    }

    /** Arranca la descarga de una lista ya cargada; con datos móviles pregunta antes. */
    static void confirmDownload(Activity activity, String id, String title, List<Video> videos, MediaGroup last) {
        if (!canStartDownload(activity.getApplicationContext())) {
            return;
        }
        if (!DataSaver.isMetered(activity)) {
            startDownload(activity, id, title, videos, last, false);
            return;
        }
        new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.mobile_queue_metered_title)
                .setMessage(R.string.mobile_queue_metered_message)
                .setPositiveButton(R.string.mobile_queue_metered_ok,
                        (d, w) -> startDownload(activity, id, title, videos, last, true))
                .setNegativeButton(R.string.mobile_menu_cancel, null)
                .show();
    }

    private static void startDownload(Activity activity, String id, String title, List<Video> videos, MediaGroup last,
                                      boolean metered) {
        if (activity.isDestroyed()) {
            return;
        }
        SongQueue.start(activity, id, title, videos, last, metered);
        // Android 13+: sin el permiso no se ve el avance, pero la descarga funciona igual
        if (Build.VERSION.SDK_INT >= 33
                && activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 2);
        }
    }

    /** Guarda la lista en la biblioteca de la cuenta (como «Guardar lista» de common). */
    private static void save(Context app, Video card, String id) {
        final String busy = "save:" + id;
        if (!sBusy.add(busy)) {
            return;
        }
        YouTubeMediaItemService service = YouTubeMediaItemService.instance();
        Observable<Void> action = card.mediaItem != null && card.mediaItem.getPlaylistId() != null
                ? service.savePlaylistObserve(card.mediaItem) : service.savePlaylistObserve(id);
        RxHelper.execute(action,
                error -> {
                    sBusy.remove(busy);
                    MessageHelpers.showMessage(app, R.string.mobile_list_error);
                },
                () -> {
                    sBusy.remove(busy);
                    MessageHelpers.showMessage(app, R.string.mobile_list_saved);
                    BrowseFragment.refreshOwnLists();
                });
    }

    // ---- Carga ----

    @Nullable
    private static Activity alive(WeakReference<Activity> ref) {
        Activity activity = ref.get();
        return activity == null || activity.isFinishing() || activity.isDestroyed() ? null : activity;
    }

    /** Solo la primera página. */
    private static void load(Context app, Video card, String id, String action, OnLoaded onLoaded) {
        load(app, card, id, action, 0, onLoaded);
    }

    /** max mayor que 0: sigue pidiendo páginas hasta juntar esa cantidad. onLoaded solo corre si hay canciones. */
    private static void load(Context app, Video card, String id, String action, int max, OnLoaded onLoaded) {
        final String busy = action + ":" + id;
        if (!sBusy.add(busy)) {
            return;
        }
        MessageHelpers.showMessage(app, R.string.mobile_queue_preparing);
        final boolean own = BrowseFragment.isOwnList(id);
        Schedulers.io().scheduleDirect(() -> {
            final Loaded list = new Loaded();
            boolean failed = false;
            try {
                MediaGroup group = firstPage(card);
                list.id = id;
                list.title = card.getTitle() != null ? card.getTitle() : "";
                if (group != null) {
                    addPage(list, group, true);
                }
                if (max > 0) {
                    loadRest(app, list, max);
                }
            } catch (RuntimeException e) {
                // Lo que se alcanzó a juntar sirve igual. Una lista propia vacía llega como error sin causa
                failed = !(own && e instanceof IllegalStateException && e.getCause() == null
                        && SongDownloads.isConnected(app));
                Log.d(TAG, "No se pudo cargar la lista: " + e.getClass().getSimpleName());
            }
            final boolean error = failed;
            MAIN.post(() -> {
                sBusy.remove(busy);
                if (list.videos.isEmpty()) {
                    MessageHelpers.showMessage(app, error ? R.string.mobile_list_error : R.string.mobile_list_empty);
                } else {
                    onLoaded.onLoaded(list);
                }
            });
        });
    }

    /** El mismo pedido que hace ChannelUploadsPresenter al abrir la tarjeta, sin tocar la pantalla que tenga abierta. */
    @Nullable
    private static MediaGroup firstPage(Video card) {
        MediaItem item = card.mediaItem != null ? card.mediaItem : SimpleMediaItem.from(card);
        if (card.hasNestedItems() || card.isChannel()) {
            return first(YouTubeServiceManager.instance().getContentService().getGroupObserve(item));
        }
        if (card.hasReloadPageKey()) {
            return first(YouTubeServiceManager.instance().getContentService().getGroupObserve(card.getReloadPageKey()));
        }
        MediaItemMetadata metadata = first(YouTubeServiceManager.instance().getMediaItemService()
                .getMetadataObserve(card.videoId, card.playlistId, 0, card.playlistParams));
        if (metadata.getSuggestions() != null) {
            // La lista es la primera fila con videos (antes puede ir la de la descripción)
            for (MediaGroup group : metadata.getSuggestions()) {
                if (group.getMediaItems() != null && !group.getMediaItems().isEmpty()) {
                    return group;
                }
            }
        }
        return null;
    }

    private static <T> T first(Observable<T> observable) {
        return observable.timeout(TIMEOUT_S, TimeUnit.SECONDS).blockingFirst();
    }

    /** Suma las canciones de la página, con el mismo filtro que la pantalla de la lista. */
    private static void addPage(Loaded list, MediaGroup mediaGroup, boolean isFirst) {
        VideoGroup group = VideoGroup.from(mediaGroup);
        list.last = mediaGroup;
        if (isFirst) {
            if (!TextUtils.isEmpty(group.getTitle())) {
                list.title = group.getTitle();
            }
            // NOTA: no se usa group.getVideos(): lanza NullPointerException si el grupo no tiene lista
            for (int i = 0; i < group.getSize(); i++) {
                Video video = group.get(i);
                if (video != null && !TextUtils.isEmpty(video.playlistId)) {
                    list.id = video.playlistId;
                    break;
                }
            }
        }
        for (int i = 0; i < group.getSize(); i++) {
            Video video = group.get(i);
            if (video == null || video.videoId == null || list.videos.contains(video)
                    || (!TextUtils.isEmpty(video.playlistId) && !video.playlistId.equals(list.id))) {
                continue;
            }
            list.videos.add(video);
        }
    }

    private static void loadRest(Context app, Loaded list, int max) {
        MediaGroup group = list.last;
        for (int page = 0, empty = 0; SongQueue.hasMorePages(group) && list.videos.size() < max && page < MAX_PAGES
                && empty < MAX_EMPTY_PAGES; page++) {
            group = SongQueue.nextPage(app, null, group);
            if (group == null) {
                break;
            }
            int before = list.videos.size();
            addPage(list, group, false);
            empty = list.videos.size() == before ? empty + 1 : 0;
        }
    }
}
