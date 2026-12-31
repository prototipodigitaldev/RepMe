package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.AtomicFile;
import android.util.Log;

import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import io.reactivex.schedulers.Schedulers;

/**
 * La descarga de UNA lista a la vez (la que está en pausa también ocupa el sitio): sus canciones, qué falló y por qué
 * paró. Se guarda en un JSON al empezar y cuando cambia algo que importa. Nada se reintenta ni se reanuda solo: al
 * reabrir la app aparece en pausa. El hilo lo pone SongDownloadService, que llama a work().
 */
final class SongQueue {
    private static final String TAG = "SongQueue";
    private static final String NAME = "song_queue.json";
    private static final long GAP_MS = 20_000; // entre canciones, para que YouTube no frene
    private static final int MAX_FAILS = 3; // seguidas
    private static final int MAX_PAGES = 100; // contra ciclos de continuación
    private static final int MAX_EMPTY_PAGES = 3;
    private static final int PAGE_TIMEOUT_S = 20;
    private static final long PAGE_RETRY_MS = 2_000;

    /** Por qué quedó en pausa. Sin motivo: la pausó el usuario o se cerró la app. */
    enum Reason {
        NETWORK(R.string.mobile_queue_reason_network),
        SPACE(R.string.mobile_queue_reason_space),
        BLOCKED(R.string.mobile_queue_reason_blocked),
        METERED(R.string.mobile_queue_reason_metered),
        FAILS(R.string.mobile_queue_reason_fails),
        SYSTEM(R.string.mobile_queue_reason_system);

        final int textRes;

        Reason(int textRes) {
            this.textRes = textRes;
        }
    }

    private static final class Song {
        final String id;
        final String title;
        final String artist;
        final boolean isLong; // video largo: se baja al final y se avisa

        Song(String id, String title, String artist, boolean isLong) {
            this.id = id;
            this.title = title;
            this.artist = artist;
            this.isLong = isLong;
        }
    }

    static final class Batch {
        String id;
        String title;
        final List<Song> songs = new ArrayList<>();
        final Set<String> failed = new LinkedHashSet<>();
        final Set<String> done = new HashSet<>(); // solo en memoria: lo que ya está en el teléfono
        int got; // bajadas por esta lista
        boolean paused;
        Reason reason;
        // Para distinguir una canción que no se puede (edad) de un freno de YouTube
        String blockedId; // la última que frenó
        String suspect; // apartada como fallida, a la espera de saber si era ella
        // Solo en memoria
        boolean counted; // done está al día
        boolean acceptMetered;
        int fails;
        Song current;
    }

    /** Foto del estado para la pantalla y la notificación. */
    static final class Status {
        String listId;
        String title;
        String song; // la que está bajando o la que sigue; puede ser null
        boolean isLong; // de esa misma canción
        int total;
        int finished; // ya en el teléfono o fallidas
        boolean paused;
        boolean busy; // hay una canción bajando ahora
        boolean preparing;
        Reason reason;

        int position() {
            return Math.min(finished + 1, total);
        }

        /** «Descargando 3 de 14» o «En pausa: motivo». */
        String line(Context context) {
            if (preparing) {
                return context.getString(R.string.mobile_queue_preparing);
            }
            if (!paused) {
                return context.getString(isLong ? R.string.mobile_queue_progress_long : R.string.mobile_queue_progress,
                        position(), total);
            }
            return reason == null ? context.getString(R.string.mobile_queue_paused)
                    : context.getString(R.string.mobile_queue_paused_reason, context.getString(reason.textRes));
        }
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Runnable NOTIFY = () -> {
        for (Runnable listener : LISTENERS) {
            listener.run();
        }
    };

    // Claves de página siguiente que ya se vio que no traen nada (solo en memoria)
    private static final Set<String> END_KEYS = Collections.synchronizedSet(new HashSet<>());

    private static boolean sLoaded;
    private static volatile Batch sBatch;
    private static Batch sPreparing; // cargando las páginas que faltan; aún no se guarda ni se baja
    private static String sSummary; // aviso final pendiente de mostrar
    private static Context sApp;

    private SongQueue() {
    }

    static void addListener(Runnable listener) {
        LISTENERS.addIfAbsent(listener);
    }

    static void removeListener(Runnable listener) {
        LISTENERS.remove(listener);
    }

    private static void changed() {
        MAIN.removeCallbacks(NOTIFY);
        MAIN.post(NOTIFY);
    }

    @Nullable
    static synchronized Status status(Context context) {
        load(context);
        Batch batch = sBatch != null ? sBatch : sPreparing;
        if (batch == null) {
            return null;
        }
        Status status = new Status();
        status.listId = batch.id;
        status.title = batch.title;
        status.total = batch.songs.size();
        status.paused = batch.paused;
        status.reason = batch.reason;
        status.preparing = batch == sPreparing;
        status.busy = batch.current != null;
        Song song = batch.current;
        for (Song s : batch.songs) {
            if (batch.done.contains(s.id) || batch.failed.contains(s.id)) {
                status.finished++;
            } else if (song == null) {
                song = s;
            }
        }
        status.song = song != null ? song.title : null;
        status.isLong = song != null && song.isLong;
        return status;
    }

    /** Falta cargar canciones de la lista (que se sepa). */
    static boolean hasMorePages(@Nullable MediaGroup group) {
        return group != null && group.getNextPageKey() != null && !END_KEYS.contains(group.getNextPageKey());
    }

    /** true: todas las canciones están en el teléfono. Acceso al almacenamiento: no en el hilo principal. */
    static boolean allDownloaded(Context context, List<Video> videos) {
        boolean any = false;
        for (Video video : videos) {
            if (!isSong(video)) {
                continue;
            }
            if (SongDownloads.find(context, video.videoId) == null) {
                return false;
            }
            any = true;
        }
        return any;
    }

    private static boolean isSong(Video video) {
        return video != null && !video.isLive && !video.isUpcoming && SongDownloads.isValidId(video.videoId);
    }

    /** Desde el hilo principal. Carga las páginas que falten y arranca; si no se puede entera, no empieza. */
    static void start(Context context, String listId, String title, List<Video> videos, MediaGroup last, boolean metered) {
        final Context app = context.getApplicationContext();
        final Batch batch = new Batch();
        batch.id = listId;
        batch.title = title;
        batch.acceptMetered = metered;
        synchronized (SongQueue.class) {
            load(app);
            if (sBatch != null || sPreparing != null) {
                return;
            }
            sPreparing = batch;
        }
        changed();
        Schedulers.io().scheduleDirect(() -> prepare(app, batch, videos, last));
    }

    private static void prepare(Context app, Batch batch, List<Video> videos, MediaGroup last) {
        List<Song> songs = null;
        Set<String> done = new HashSet<>();
        try {
            Map<String, Song> byId = new LinkedHashMap<>(); // sin duplicados y en orden
            for (Video video : videos) {
                add(app, byId, video);
            }
            MediaGroup group = last;
            for (int page = 0, empty = 0; group != null && group.getNextPageKey() != null && page < MAX_PAGES
                    && empty < MAX_EMPTY_PAGES; page++) {
                if (!isPreparing(batch)) {
                    return; // se detuvo
                }
                group = nextPage(app, batch, group);
                if (group == null) {
                    break;
                }
                VideoGroup videoGroup = VideoGroup.from(group);
                int before = byId.size();
                for (int i = 0; i < videoGroup.getSize(); i++) {
                    Video video = videoGroup.get(i);
                    if (video != null && (TextUtils.isEmpty(video.playlistId) || video.playlistId.equals(batch.id))) {
                        add(app, byId, video);
                    }
                }
                empty = byId.size() == before ? empty + 1 : 0;
            }
            songs = new ArrayList<>(byId.values());
            // Los videos largos al final; el orden es estable, así que dentro de cada grupo no cambia nada
            Collections.sort(songs, (a, b) -> Boolean.compare(a.isLong, b.isLong));
            for (Song song : songs) {
                if (SongDownloads.find(app, song.id) != null) {
                    done.add(song.id);
                }
            }
        } catch (RuntimeException e) {
            Log.d(TAG, "No se pudo cargar la lista: " + e.getClass().getSimpleName());
        }
        final List<Song> result = songs;
        MAIN.post(() -> begin(app, batch, result, done));
    }

    /**
     * null: no hay más (o se detuvo). YouTube suele dar clave de página siguiente aunque la lista ya terminó, y common lo
     * avisa como un error sin causa. Pero avisa igual un error HTTP o de conexión: por eso se pide dos veces.
     */
    @Nullable
    static MediaGroup nextPage(Context app, @Nullable Batch batch, MediaGroup group) {
        MediaGroup next = requestPage(group);
        if (next != null) {
            return next;
        }
        if (!SongDownloads.isConnected(app)) {
            throw new IllegalStateException("sin conexión");
        }
        try {
            Thread.sleep(PAGE_RETRY_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        if (batch != null && !isPreparing(batch)) {
            return null;
        }
        next = requestPage(group);
        if (next == null) {
            END_KEYS.add(group.getNextPageKey());
        }
        return next;
    }

    /** null: el error sin causa. Los demás fallos (de red o de tiempo) la traen y salen como excepción. */
    @Nullable
    private static MediaGroup requestPage(MediaGroup group) {
        try {
            return YouTubeServiceManager.instance().getContentService().continueGroupObserve(group)
                    .timeout(PAGE_TIMEOUT_S, TimeUnit.SECONDS)
                    .blockingFirst();
        } catch (IllegalStateException e) {
            if (e.getCause() == null) {
                return null;
            }
            throw e;
        }
    }

    private static synchronized boolean isPreparing(Batch batch) {
        return sPreparing == batch;
    }

    private static void add(Context app, Map<String, Song> byId, Video video) {
        if (isSong(video) && !byId.containsKey(video.videoId)) {
            // Sin duración conocida (-1 o 0) no cuenta como largo
            byId.put(video.videoId, new Song(video.videoId, SongDownloads.shownTitle(app, video), SongRow.songSubtitle(video),
                    video.getDurationMs() > BrowseFragment.MAX_MUSIC_VIDEO_MS));
        }
    }

    private static void begin(Context app, Batch batch, List<Song> songs, Set<String> done) {
        synchronized (SongQueue.class) {
            if (sPreparing != batch) {
                return; // se detuvo mientras cargaba
            }
            sPreparing = null;
            if (songs == null) {
                MessageHelpers.showMessage(app, R.string.mobile_queue_prepare_failed);
            } else if (done.size() == songs.size()) {
                MessageHelpers.showMessage(app, R.string.mobile_queue_already);
            } else {
                batch.songs.addAll(songs);
                batch.done.addAll(done);
                batch.counted = true;
                sBatch = batch;
                save();
                Log.d(TAG, "Lista de " + songs.size() + " canciones, " + done.size() + " ya estaban");
                warnLong(app, songs, done);
            }
        }
        changed();
        if (sBatch == batch) {
            SongDownloadService.start(app);
        }
    }

    /** Avisa que hay videos largos por bajar: tardan bastante más y quedan para el final. */
    private static void warnLong(Context app, List<Song> songs, Set<String> done) {
        int count = 0;
        for (Song song : songs) {
            if (song.isLong && !done.contains(song.id)) {
                count++;
            }
        }
        if (count > 0) {
            MessageHelpers.showMessage(app, app.getResources().getQuantityString(R.plurals.mobile_queue_long, count, count));
        }
    }

    /** La canción en curso termina y no se pide otra. */
    static void pause() {
        pause(null);
    }

    static void pause(@Nullable Reason reason) {
        pause(null, reason);
    }

    /** only: la lista a la que le pasó algo; si entretanto se detuvo y empezó otra, a esa no se la pausa. */
    private static void pause(@Nullable Batch only, @Nullable Reason reason) {
        synchronized (SongQueue.class) {
            Batch batch = sBatch;
            if (batch == null || (only != null && batch != only) || (batch.paused && reason == null)) {
                return;
            }
            batch.paused = true;
            batch.reason = reason;
            save();
        }
        Log.d(TAG, "En pausa: " + (reason != null ? reason : "pedida"));
        SongDownloads.wake(); // corta la espera
        changed();
    }

    /** Solo cambia la intención; el hilo lo pone quien llama. Reanudar con datos móviles es aceptarlos. */
    static void resume(Context context) {
        synchronized (SongQueue.class) {
            load(context);
            Batch batch = sBatch;
            if (batch == null || !batch.paused) {
                return;
            }
            batch.paused = false;
            batch.reason = null;
            batch.fails = 0;
            batch.counted = false; // en pausa se pudo bajar o quitar alguna desde su menú
            batch.acceptMetered = DataSaver.isMetered(context);
            save();
        }
        Log.d(TAG, "Reanudada");
        changed();
    }

    static void resumeFromUi(Context context) {
        resume(context);
        SongDownloadService.start(context);
    }

    /** Olvida la lista; lo ya bajado se queda y la canción en curso termina. */
    static void stop(Context context) {
        synchronized (SongQueue.class) {
            load(context);
            if (sBatch == null && sPreparing == null) {
                return;
            }
            sBatch = null;
            sPreparing = null;
            delete();
        }
        Log.d(TAG, "Detenida");
        SongDownloads.wake();
        SongDownloadService.dismiss(context); // la notificación de una pausa, si quedó
        changed();
    }

    /**
     * El trabajo del hilo: una canción tras otra hasta que se acaben, se pause o se detenga. keepAwake se llama antes
     * de cada una.
     */
    static void work(Context app, Runnable keepAwake) {
        while (true) {
            Batch batch = sBatch;
            if (batch == null || batch.paused) {
                return;
            }
            keepAwake.run();
            if (!batch.counted) {
                recount(app, batch);
            }
            Song next = next(batch);
            if (next == null) {
                finish(app, batch);
                continue;
            }
            // Una que ya está no se espera
            if (SongDownloads.find(app, next.id) != null) {
                markDone(batch, next);
                continue;
            }
            if (!SongDownloads.reserveSpaced(next.id, GAP_MS, () -> sBatch != batch || batch.paused)) {
                continue;
            }
            keepAwake.run(); // la espera pudo ser larga (una suelta grande delante)
            if (SongDownloads.find(app, next.id) != null) {
                SongDownloads.release();
                markDone(batch, next);
                continue;
            }
            Reason reason = !SongDownloads.isConnected(app) ? Reason.NETWORK
                    : !batch.acceptMetered && DataSaver.isMetered(app) ? Reason.METERED : null;
            if (reason != null) {
                SongDownloads.release();
                pause(batch, reason);
                continue;
            }
            synchronized (SongQueue.class) {
                if (sBatch != batch || batch.paused) {
                    SongDownloads.release();
                    continue;
                }
                batch.current = next;
                save(SystemClock.elapsedRealtime()); // si la app muere a media canción, la espera cuenta desde aquí
            }
            changed();
            Log.d(TAG, "Pide " + next.id);
            apply(batch, next, SongDownloads.downloadReserved(app, next.id, next.title, next.artist));
        }
    }

    private static void apply(Batch batch, Song song, SongDownloads.Result result) {
        Log.d(TAG, song.id + ": " + result);
        Reason reason = null;
        synchronized (SongQueue.class) {
            batch.current = null;
            if (sBatch != batch) {
                return; // se detuvo: ya no hay nada que anotar
            }
            switch (result) {
                case DONE:
                    batch.done.add(song.id);
                    batch.got++;
                    batch.fails = 0;
                    batch.blockedId = null;
                    batch.suspect = null; // la apartada queda fallida de verdad
                    break;
                case UNAVAILABLE:
                case ERROR:
                    batch.failed.add(song.id);
                    if (++batch.fails >= MAX_FAILS && next(batch) != null) {
                        reason = Reason.FAILS;
                    }
                    break;
                case BLOCKED:
                    if (batch.suspect != null && !batch.suspect.equals(song.id)) {
                        // Frena también otra: es un freno general y la apartada no tenía la culpa
                        batch.failed.remove(batch.suspect);
                        batch.blockedId = batch.suspect;
                        batch.suspect = null;
                        reason = Reason.BLOCKED;
                    } else if (song.id.equals(batch.blockedId)) {
                        // Segunda vez la misma: se aparta y se prueba con la siguiente, para no quedar atascados en ella
                        batch.failed.add(song.id);
                        batch.suspect = song.id;
                    } else {
                        batch.blockedId = song.id;
                        reason = Reason.BLOCKED;
                    }
                    break;
                case NO_NETWORK:
                    reason = Reason.NETWORK;
                    break;
                case NO_SPACE:
                    reason = Reason.SPACE;
                    break;
            }
            save();
        }
        if (reason != null) {
            pause(batch, reason);
        } else {
            changed();
        }
    }

    @Nullable
    private static synchronized Song next(Batch batch) {
        for (Song song : batch.songs) {
            if (!batch.done.contains(song.id) && !batch.failed.contains(song.id)) {
                return song;
            }
        }
        return null;
    }

    private static void markDone(Batch batch, Song song) {
        synchronized (SongQueue.class) {
            batch.done.add(song.id);
        }
        changed();
    }

    private static void recount(Context app, Batch batch) {
        Set<String> done = new HashSet<>();
        for (Song song : batch.songs) { // songs no cambia después de empezar
            if (SongDownloads.find(app, song.id) != null) {
                done.add(song.id);
            }
        }
        synchronized (SongQueue.class) {
            batch.done.clear();
            batch.done.addAll(done);
            batch.failed.removeAll(done);
            if (done.contains(batch.suspect)) {
                batch.suspect = null;
            }
            batch.counted = true;
        }
        changed();
    }

    private static void finish(Context app, Batch batch) {
        synchronized (SongQueue.class) {
            if (sBatch != batch) {
                return;
            }
            int failed = batch.failed.size();
            sSummary = batch.title + "\n" + (failed == 0 ? app.getString(R.string.mobile_queue_done, batch.got)
                    : app.getString(R.string.mobile_queue_done_failed, batch.got, failed));
            sBatch = null;
            delete();
            Log.d(TAG, "Terminada: " + batch.got + " bajadas, " + failed + " fallidas");
        }
        changed();
    }

    /** «título\nresultado» de una lista que acaba de terminar, una sola vez; si no, null. */
    @Nullable
    static synchronized String takeSummary() {
        String summary = sSummary;
        sSummary = null;
        return summary;
    }

    /** Al abrir la app, fuera del hilo principal: lee la lista a medias y cuenta lo que ya está. */
    static void preload(Context context) {
        Batch batch;
        synchronized (SongQueue.class) {
            load(context);
            batch = sBatch;
        }
        if (batch == null || !batch.paused) {
            return;
        }
        recount(sApp, batch);
        if (next(batch) == null) {
            synchronized (SongQueue.class) {
                if (sBatch == batch && batch.failed.isEmpty()) { // se completó a mano: no hay nada que reanudar
                    sBatch = null;
                    delete();
                }
            }
            changed();
        }
    }

    // ---- Archivo ----

    private static void load(Context context) {
        if (sLoaded) {
            return;
        }
        sLoaded = true;
        sApp = context.getApplicationContext();
        try {
            JSONObject json = new JSONObject(new String(file().readFully(), "UTF-8"));
            Batch batch = new Batch();
            batch.id = json.getString("id");
            batch.title = json.optString("title");
            batch.got = json.optInt("got");
            batch.paused = true; // nunca sigue sola
            String reason = json.optString("reason");
            for (Reason r : Reason.values()) {
                if (r.name().equals(reason)) {
                    batch.reason = r;
                }
            }
            batch.blockedId = json.has("blocked") ? json.optString("blocked") : null;
            batch.suspect = json.has("suspect") ? json.optString("suspect") : null;
            JSONArray songs = json.getJSONArray("songs");
            for (int i = 0; i < songs.length(); i++) {
                JSONObject song = songs.getJSONObject(i);
                if (SongDownloads.isValidId(song.optString("i"))) {
                    batch.songs.add(new Song(song.optString("i"), song.has("t") ? song.optString("t") : null,
                            song.has("a") ? song.optString("a") : null, song.optBoolean("l")));
                }
            }
            JSONArray failed = json.optJSONArray("failed");
            for (int i = 0; failed != null && i < failed.length(); i++) {
                batch.failed.add(failed.getString(i));
            }
            SongDownloads.restoreLastEnd(json.optLong("last"));
            sBatch = batch;
        } catch (FileNotFoundException e) {
            // No hay lista a medias
        } catch (IOException | JSONException e) {
            Log.d(TAG, "Lista ilegible: " + e.getClass().getSimpleName());
        }
    }

    private static void save() {
        save(SongDownloads.lastEnd());
    }

    // Siempre bajo el cerrojo de la clase
    private static void save(long last) {
        Batch batch = sBatch;
        if (batch == null) {
            return;
        }
        AtomicFile file = file();
        FileOutputStream out = null;
        try {
            JSONArray songs = new JSONArray();
            for (Song song : batch.songs) {
                songs.put(new JSONObject().put("i", song.id).put("t", song.title).put("a", song.artist)
                        .put("l", song.isLong ? Boolean.TRUE : null)); // null: no escribe la clave
            }
            byte[] bytes = new JSONObject()
                    .put("id", batch.id)
                    .put("title", batch.title)
                    .put("got", batch.got)
                    .put("reason", batch.reason != null ? batch.reason.name() : null)
                    .put("last", last)
                    .put("blocked", batch.blockedId)
                    .put("suspect", batch.suspect)
                    .put("songs", songs)
                    .put("failed", new JSONArray(batch.failed))
                    .toString().getBytes("UTF-8");
            out = file.startWrite();
            out.write(bytes);
            file.finishWrite(out);
        } catch (IOException | JSONException e) {
            if (out != null) {
                file.failWrite(out);
            }
            Log.d(TAG, "No se pudo escribir la lista");
        }
    }

    private static void delete() {
        file().delete();
    }

    private static AtomicFile file() {
        return new AtomicFile(new File(sApp.getFilesDir(), NAME));
    }
}
