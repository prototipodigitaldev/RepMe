package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.youtubeapi.common.helpers.AppClient;
import com.liskovsoft.youtubeapi.videoinfo.V2.VideoInfoService;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfo;
import com.liskovsoft.youtubeapi.videoinfo.models.formats.AdaptiveVideoFormat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.reactivex.schedulers.Schedulers;

/**
 * Canciones guardadas en el teléfono: solo el audio. Baja a <videoId>.part en la carpeta privada y, ya completo, pasa
 * a Música/RepMe (SongStorage) y queda anotado en el índice (SongIndex). Sin permisos.
 * Una descarga a la vez: la suelta (start) y la de listas (SongQueue) se reservan el turno en GATE.
 */
final class SongDownloads {
    private static final String TAG = "SongDownloads";
    private static final AppClient CLIENT = AppClient.VISIONOS;
    private static final int CHUNK_BYTES = 1024 * 1024;
    private static final int TIMEOUT_MS = 20_000;
    private static final int MAX_NEW_SESSIONS = 3; // por canción
    private static final String PART = ".part";
    private static final Pattern VALID_ID = Pattern.compile("[A-Za-z0-9_-]+");
    // Versión anterior: <videoId>.webm|.m4a suelto en la carpeta privada
    private static final Pattern OLD_FILE = Pattern.compile("([A-Za-z0-9_-]+)(\\.webm|\\.m4a)");
    private static final Object LOCK = new Object(); // la descarga y la mudanza no se cruzan

    /** Turno de descarga; quien espera (la lista) despierta con notifyAll. */
    private static final Object GATE = new Object();

    private static volatile String sId; // canción que se está bajando (null: ninguna)
    private static volatile int sPercent;
    private static boolean sForList; // el turno es de la lista; solo bajo GATE
    private static volatile boolean sCancelled; // la ✕ sobre la canción de la lista que está bajando
    private static long sLastEnd; // elapsedRealtime en que terminó la última descarga (0: ninguna); solo bajo GATE

    private SongDownloads() {
    }

    /** Cómo terminó una descarga, con el aviso que le toca. */
    enum Result {
        DONE(R.string.mobile_download_done),
        BLOCKED(R.string.mobile_download_refused), // YouTube está frenando: insistir lo empeora
        UNAVAILABLE(R.string.mobile_download_refused), // solo este video no se puede
        NO_NETWORK(R.string.mobile_download_no_network),
        NO_SPACE(R.string.mobile_download_no_space),
        ERROR(R.string.mobile_download_error),
        CANCELLED(0); // solo en listas: se quitó con la ✕, sin aviso

        final int messageRes;

        Result(int messageRes) {
            this.messageRes = messageRes;
        }
    }

    /** Fallo ya clasificado. */
    private static final class Failure extends Exception {
        final Result result;
        final int http; // el código que respondió el audio; 0 si el fallo no es de HTTP

        Failure(Result result, String detail) {
            this(result, detail, 0);
        }

        Failure(Result result, String detail, int http) {
            super(detail);
            this.result = result;
            this.http = http;
        }
    }

    private static final class Source {
        String url;
        int itag;
        String extension;
        long length; // el anunciado en los datos del video; el que manda es el de Content-Range
        long total; // el de Content-Range
    }

    /** La sesión con la que pide una canción. */
    private static final class Session {
        String visitorData; // null: la normal de la app
        int asked; // sesiones nuevas ya pedidas
    }

    /** El id termina siendo nombre de archivo: nada que pueda salirse de la carpeta. */
    static boolean isValidId(String videoId) {
        return videoId != null && VALID_ID.matcher(videoId).matches();
    }

    /** La canción guardada, o null. Barato: el índice está en memoria y solo se comprueba ese archivo. */
    @Nullable
    static Uri find(Context context, String videoId) {
        if (!isValidId(videoId)) {
            return null;
        }
        SongIndex.Card card = SongIndex.get(context, videoId);
        // Con otro tamaño no es el archivo que se guardó; si ya no está, se puede volver a bajar
        if (card != null && SongStorage.size(context, card.uri) == card.size) {
            return Uri.parse(card.uri);
        }
        File old = oldFile(context, videoId);
        return old != null ? Uri.fromFile(old) : null;
    }

    static boolean isDownloading(String videoId) {
        return videoId != null && videoId.equals(sId);
    }

    static int percent() {
        return sPercent;
    }

    /** Desde el hilo principal. */
    static void remove(Context context, String videoId) {
        // El mismo cerrojo que al guardar, para que la mudanza no la reponga a la vez
        synchronized (SongIndex.class) {
            boolean removed = true;
            SongIndex.Card card = SongIndex.get(context, videoId);
            if (card != null) {
                if (SongStorage.size(context, card.uri) != card.size || SongStorage.delete(context, card.uri)) {
                    SongIndex.remove(context, videoId);
                } else {
                    removed = false;
                }
            }
            File old = oldFile(context, videoId);
            if (old != null && !old.delete()) {
                removed = false;
            }
            if (!removed) {
                Log.d(TAG, "No se pudo borrar " + videoId);
                MessageHelpers.showMessage(context.getApplicationContext(), R.string.mobile_download_remove_error);
            }
        }
    }

    /** Lo que suena en vez de pedir a YouTube: solo con el archivo completo Y sin conexión. */
    @Nullable
    static Uri offlineUri(Context context, String videoId) {
        if (isConnected(context)) {
            return null; // con internet todo sigue como siempre
        }
        return find(context, videoId);
    }

    /** Desde el hilo principal. */
    static void start(Context context, Video video) {
        final Context app = context.getApplicationContext();
        final String videoId = video.videoId;
        if (!isValidId(videoId) || videoId.equals(sId)) {
            return;
        }
        // Lo que muestra la app, por si YouTube Music no da los datos
        final String artist = SongRow.songSubtitle(video);
        final String title = shownTitle(context, video);
        synchronized (GATE) {
            if (sId != null) {
                MessageHelpers.showMessage(app, R.string.mobile_download_busy);
                return;
            }
            take(videoId, false);
        }
        MessageHelpers.showMessage(app, R.string.mobile_download_started);
        Schedulers.io().scheduleDirect(() -> {
            final Result result = downloadReserved(app, videoId, title, artist, null, false);
            new Handler(Looper.getMainLooper()).post(() -> MessageHelpers.showMessage(app, result.messageRes));
            SongQueue.changed();
        });
    }

    /** El título que muestra la app, sin la marca de video. */
    static String shownTitle(Context context, Video video) {
        CharSequence full = SongRow.songTitleFull(context, video);
        String mark = " · " + context.getString(R.string.mobile_song_video_mark);
        String shown = full != null ? full.toString() : null;
        return shown != null && shown.endsWith(mark) ? shown.substring(0, shown.length() - mark.length()) : shown;
    }

    private static void take(String videoId, boolean forList) {
        sId = videoId;
        sPercent = 0;
        sForList = forList;
        sCancelled = false;
    }

    /** Corta la canción de la lista que está bajando; a una suelta no la toca. */
    static void cancel(String videoId) {
        synchronized (GATE) {
            if (sForList && videoId.equals(sId)) {
                sCancelled = true;
            }
        }
    }

    private static void checkCancelled() throws Failure {
        if (sCancelled) {
            throw new Failure(Result.CANCELLED, "quitada de la lista");
        }
    }

    /**
     * Para la lista: espera a que no haya otra descarga y a que pasen gapMs desde que terminó la última, y toma el
     * turno. false: cancelled() pidió dejar de esperar (hay que llamar a wake() al cambiar lo que mira).
     */
    static boolean reserveSpaced(String videoId, long gapMs, BooleanSupplier cancelled) {
        synchronized (GATE) {
            while (!cancelled.getAsBoolean()) {
                long left = sLastEnd == 0 ? 0 : sLastEnd + gapMs - SystemClock.elapsedRealtime();
                if (sId == null && left <= 0) {
                    take(videoId, true);
                    return true;
                }
                try {
                    GATE.wait(sId != null ? 0 : left);
                } catch (InterruptedException e) {
                    return false;
                }
            }
            return false;
        }
    }

    /** Devuelve un turno con el que no se llegó a pedir nada. */
    static void release() {
        synchronized (GATE) {
            sId = null;
            sCancelled = false;
            GATE.notifyAll();
        }
    }

    static void wake() {
        synchronized (GATE) {
            GATE.notifyAll();
        }
    }

    static long lastEnd() {
        synchronized (GATE) {
            return sLastEnd;
        }
    }

    /** La hora de la última descarga que se anotó antes de cerrarse la app (es desde el arranque del teléfono). */
    static void restoreLastEnd(long time) {
        synchronized (GATE) {
            if (time > sLastEnd && time <= SystemClock.elapsedRealtime()) {
                sLastEnd = time;
            }
        }
    }

    /**
     * Baja y guarda una canción con el turno ya tomado, y lo suelta. list: título de la lista de la que se baja, o
     * null; fromAlbum: esa lista es un álbum. Bloquea: nunca desde el hilo principal.
     */
    static Result downloadReserved(Context app, String videoId, String title, String artist, String list,
            boolean fromAlbum) {
        File part = new File(dir(app), videoId + PART);
        Result result;
        synchronized (LOCK) {
            try {
                // En un álbum se pregunta antes de bajar: si la fila es un videoclip se baja la pista del disco
                SongInfo info = fromAlbum ? SongInfo.fetch(videoId) : null;
                SongAlbum.Track disc = info != null && info.video ? findDisc(info, list) : null;
                if (disc == null || !linkClip(app, disc.id, videoId)) {
                    Source source = download(app, disc != null ? disc.id : videoId, part);
                    if (!fromAlbum) {
                        info = SongInfo.fetch(videoId);
                    }
                    if (disc != null) {
                        store(app, part, disc.id, videoId, source.extension, source.itag, disc.title, info.artist,
                                disc.album, false, list, true, true);
                    } else {
                        store(app, part, videoId, null, source.extension, source.itag,
                                info != null && info.title != null ? info.title : title,
                                info != null && info.artist != null ? info.artist : artist,
                                info != null ? info.album : null, info != null && info.video, list, fromAlbum, true);
                    }
                }
                result = Result.DONE;
            } catch (Failure e) {
                Log.d(TAG, "Falló " + videoId + ": " + e.getMessage());
                result = e.result;
            } catch (Throwable e) {
                // Solo el tipo: el mensaje de una excepción de red puede traer la URL
                Log.d(TAG, "Falló " + videoId + ": " + e.getClass().getSimpleName());
                result = isNetworkError(e) || !isConnected(app) ? Result.NO_NETWORK
                        : dir(app).getUsableSpace() < CHUNK_BYTES ? Result.NO_SPACE
                        : Result.ERROR;
            }
            if (sCancelled && result != Result.DONE) {
                result = Result.CANCELLED; // quitada a la vez que fallaba: el fallo ya no importa
            }
            if (part.exists() && !part.delete()) {
                Log.d(TAG, "No se pudo borrar el .part de " + videoId);
            }
        }
        synchronized (GATE) {
            sLastEnd = SystemClock.elapsedRealtime();
            release();
        }
        return result;
    }

    /** La pista del disco de un videoclip de la lista de un álbum, o null: entonces se baja lo que hay. */
    private static SongAlbum.Track findDisc(SongInfo info, String list) {
        SongAlbum.Track disc = info.title != null && info.artist != null ? SongAlbum.disc(info.title, info.artist,
                albumName(list), SongInfo.search(info.artist + " " + info.title)) : null;
        return disc != null && isValidId(disc.id) ? disc : null;
    }

    /** Si la del disco ya estaba guardada, solo se anota que también vale por ese videoclip. */
    private static boolean linkClip(Context app, String discId, String clipId) {
        if (find(app, discId) == null) {
            return false;
        }
        synchronized (SongIndex.class) {
            SongIndex.Card card = SongIndex.get(app, discId);
            if (card == null) {
                return false;
            }
            card.clip = clipId;
            return SongIndex.put(app, discId, card);
        }
    }

    private static String albumName(String list) {
        return list != null ? list.replaceFirst("(?iu)^\\s*[aá]lbum\\s*-\\s*", "").trim() : "";
    }

    /**
     * Guarda el audio completo en su sitio, lo anota y solo entonces borra el original. Sin álbum lo busca en el
     * catálogo; si tampoco, va a la carpeta de la lista o a «Sencillos». Un videoclip que no viene de un álbum queda
     * sin disco, en la carpeta del artista (como en RepMe para PC).
     */
    private static void store(Context app, File complete, String videoId, String clip, String extension, int itag,
            String title, String artist, String album, boolean video, String list, boolean fromAlbum, boolean cancellable)
            throws IOException, Failure {
        SongIndex.Card card = new SongIndex.Card();
        card.title = title;
        card.artist = artist;
        card.clip = clip;
        card.video = video;
        boolean loose = video && !fromAlbum;
        card.album = loose ? null : album;
        if (card.album == null && !video) {
            findAlbum(card);
        }
        if (card.album == null && !loose) {
            String name = albumName(list);
            card.folder = name.isEmpty() ? "Sencillos" : name;
        }
        card.itag = itag;
        card.size = complete.length();
        card.date = System.currentTimeMillis();
        if (cancellable) {
            checkCancelled(); // último momento: buscar el álbum tarda
        }
        card.uri = SongStorage.save(app, complete,
                SongNames.folders(card.artist, card.album != null ? card.album : card.folder),
                SongNames.title(title), extension);
        synchronized (SongIndex.class) {
            // Sin original: el usuario la quitó mientras se mudaba
            if (!complete.exists() || !SongIndex.put(app, videoId, card)) {
                SongStorage.delete(app, card.uri);
                throw new IOException("sin anotar");
            }
            if (!complete.delete()) {
                Log.d(TAG, "No se pudo borrar el original de " + videoId);
            }
        }
        Log.d(TAG, "Guardada " + videoId + ": " + card.size + " bytes en " + card.uri);
    }

    /** Un solo pedido al catálogo; cualquier fallo deja la canción sin álbum, sin cortar la descarga. */
    private static void findAlbum(SongIndex.Card card) {
        try {
            String query = SongAlbum.query(card.title, card.artist);
            SongAlbum.Match match = query != null
                    ? SongAlbum.find(card.title, card.artist, SongInfo.search(query)) : null;
            if (match != null) {
                card.album = match.album;
                if (match.artist != null) {
                    card.artist = match.artist;
                }
            }
        } catch (RuntimeException e) {
            Log.d(TAG, "Sin álbum: " + e.getClass().getSimpleName());
        }
    }

    /**
     * Al abrir la app: pasa al sitio nuevo lo que bajó la versión anterior. Sin internet o sin datos de la canción se
     * queda donde está (y suena igual) hasta la próxima apertura.
     */
    static void migrateOld(Context context) {
        final Context app = context.getApplicationContext();
        Thread thread = new Thread(() -> {
            try {
                SongIndex.preload(app); // así el primer menú no lee disco en el hilo principal
                SongQueue.preload(app); // la lista a medias aparece en pausa
                synchronized (LOCK) {
                    File[] files = dir(app).listFiles((d, name) -> OLD_FILE.matcher(name).matches());
                    if (files == null) {
                        return;
                    }
                    for (File file : files) {
                        migrate(app, file);
                    }
                }
            } catch (Throwable e) {
                Log.d(TAG, "Mudanza: " + e.getClass().getSimpleName());
            }
        }, "song-migration");
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    private static void migrate(Context app, File file) {
        Matcher name = OLD_FILE.matcher(file.getName());
        if (!name.matches()) {
            return;
        }
        String videoId = name.group(1);
        SongIndex.Card card = SongIndex.get(app, videoId);
        if (card != null && SongStorage.size(app, card.uri) == card.size) {
            file.delete(); // ya está en el sitio nuevo y el original no se había podido borrar
            return;
        }
        if (!isConnected(app) || dir(app).getUsableSpace() < file.length() + CHUNK_BYTES) {
            return;
        }
        SongInfo info = SongInfo.fetch(videoId);
        if (info == null || info.title == null) {
            return;
        }
        try {
            store(app, file, videoId, null, name.group(2), 0, info.title,
                    info.artist != null ? info.artist : info.byline, info.album, info.video, null, false, false);
        } catch (IOException | Failure e) {
            Log.d(TAG, "No se pudo mudar " + videoId + ": " + e.getClass().getSimpleName());
        }
    }

    @Nullable
    private static File oldFile(Context context, String videoId) {
        File file = new File(dir(context), videoId + ".webm");
        if (file.isFile()) {
            return file;
        }
        file = new File(dir(context), videoId + ".m4a");
        return file.isFile() ? file : null;
    }

    private static Source download(Context app, String videoId, File part) throws Failure, IOException {
        long startMs = SystemClock.elapsedRealtime();
        if (!isConnected(app)) {
            throw new Failure(Result.NO_NETWORK, "sin conexión");
        }
        deleteLeftovers(app); // .part y copias que dejó una app cerrada a media descarga
        SongStorage.deletePending(app);
        Session session = new Session();
        session.visitorData = MobileSettings.getDownloadSession(app);
        Source source = openSource(app, videoId, 0, session);
        final long total = source.total;
        Log.d(TAG, "Cliente " + CLIENT.name() + ", itag " + source.itag + ", total " + total + " bytes");
        // Durante un momento hay dos copias: la privada y la de Música
        if (dir(app).getUsableSpace() < 2 * total + CHUNK_BYTES) {
            throw new Failure(Result.NO_SPACE, "sin espacio");
        }
        try (OutputStream out = new FileOutputStream(part)) {
            byte[] buffer = new byte[32 * 1024];
            boolean renewed = false;
            long done = 0;
            while (done < total) {
                checkCancelled();
                long end = Math.min(done + CHUNK_BYTES, total) - 1;
                HttpURLConnection connection = open(source, "bytes=" + done + "-" + end);
                try {
                    int code = connection.getResponseCode();
                    if (code != HttpURLConnection.HTTP_PARTIAL) {
                        Log.d(TAG, "HTTP " + code + " en el byte " + done);
                        if (renewed || code == 429) { // un 429 es un freno: no se insiste
                            throw httpFailure(code);
                        }
                        renewed = true; // una sola vez: la URL pudo vencer a media descarga
                        Source fresh = openSource(app, videoId, source.itag, session);
                        if (fresh.total != total) {
                            throw new Failure(Result.ERROR, "cambió el tamaño al renovar");
                        }
                        source = fresh;
                        continue;
                    }
                    String range = connection.getHeaderField("Content-Range");
                    if (!("bytes " + done + "-" + end + "/" + total).equals(range)) {
                        throw new Failure(Result.ERROR, "Content-Range inesperado: " + range);
                    }
                    try (InputStream in = connection.getInputStream()) {
                        long left = end - done + 1;
                        while (left > 0) {
                            int read = in.read(buffer, 0, (int) Math.min(buffer.length, left));
                            if (read < 0) {
                                throw new Failure(Result.ERROR, "trozo cortado");
                            }
                            out.write(buffer, 0, read);
                            left -= read;
                            checkCancelled();
                        }
                    }
                    done = end + 1;
                    sPercent = (int) (done * 100 / total);
                } finally {
                    connection.disconnect();
                }
            }
        }

        if (part.length() != total) {
            throw new Failure(Result.ERROR, "archivo " + part.length() + " de " + total);
        }
        Log.d(TAG, "Completa " + videoId + ": " + part.length() + " de " + total + " bytes en "
                + (SystemClock.elapsedRealtime() - startMs) + " ms");
        return source;
    }

    /**
     * Pide la pista y comprueba su último byte. Muchas sesiones nuevas de YouTube salen «malas» y responden 403 ahí
     * (como en RepMe para PC): solo en ese caso se prueba con otra. Cualquier otro fallo, 429 incluido, corta.
     */
    private static Source openSource(Context app, String videoId, int itag, Session session)
            throws Failure, IOException {
        while (true) {
            checkCancelled();
            Source source;
            try {
                source = fetch(videoId, itag, session.visitorData);
            } catch (Failure e) {
                if (e.result == Result.BLOCKED) { // no se insiste, pero la próxima descarga no empieza con esta sesión
                    MobileSettings.setDownloadSession(app, null);
                }
                throw e;
            }
            try {
                source.total = probe(source);
            } catch (Failure e) {
                if (e.http != HttpURLConnection.HTTP_FORBIDDEN) {
                    throw e;
                }
                MobileSettings.setDownloadSession(app, null);
                checkCancelled();
                String fresh = session.asked < MAX_NEW_SESSIONS ? newVisitorData(app) : null;
                if (fresh == null) {
                    throw e;
                }
                session.visitorData = fresh;
                session.asked++;
                Log.d(TAG, "403, sesión nueva " + session.asked + " de " + MAX_NEW_SESSIONS);
                continue;
            }
            if (session.visitorData != null) {
                MobileSettings.setDownloadSession(app, session.visitorData);
            }
            return source;
        }
    }

    /** null si YouTube no la da; un corte de red se deja pasar para que termine en NO_NETWORK. */
    @Nullable
    private static String newVisitorData(Context app) throws Failure {
        try {
            String visitorData = VideoInfoService.instance().getNewVisitorData();
            if (visitorData == null && !isConnected(app)) {
                throw new Failure(Result.NO_NETWORK, "sin conexión");
            }
            return visitorData;
        } catch (RuntimeException e) {
            if (isNetworkError(e) || !isConnected(app)) {
                throw e;
            }
            return null;
        }
    }

    /** Pide los datos del video y elige la pista de audio. Con itag distinto de 0 solo vale esa misma. */
    private static Source fetch(String videoId, int itag, String visitorData) throws Failure {
        VideoInfoService service = VideoInfoService.instance();
        VideoInfo info = visitorData != null ? service.getDownloadVideoInfo(CLIENT, videoId, visitorData)
                : service.getVideoInfo(CLIENT, videoId, null);
        if (info == null) {
            throw new Failure(Result.ERROR, "sin respuesta de YouTube");
        }
        // LOGIN_REQUIRED («no eres un bot»), no reproducible o un avance en lugar del video: no se insiste
        if (info.isUnplayable() || info.getAdaptiveFormats() == null || info.getVideoDetails() == null
                || !videoId.equals(info.getVideoDetails().getVideoId())) {
            // isAgeRestricted incluye LOGIN_REQUIRED, que es como YouTube frena las descargas
            throw new Failure(info.isAgeRestricted() ? Result.BLOCKED : Result.UNAVAILABLE,
                    "no reproducible: " + info.getPlayabilityStatus());
        }
        if (info.isLive()) {
            throw new Failure(Result.ERROR, "es un directo");
        }

        AdaptiveVideoFormat best = null;
        int bestScore = 0;
        for (AdaptiveVideoFormat format : info.getAdaptiveFormats()) {
            String mime = format.getMimeType();
            if (mime == null || format.isDrc() || format.getUrl() == null || (itag != 0 && format.getITag() != itag)) {
                continue;
            }
            int codec = mime.startsWith("audio/webm") ? 2 : mime.startsWith("audio/mp4") ? 1 : 0;
            if (codec == 0) {
                continue;
            }
            String language = format.getLanguage(); // null con una sola pista; si no, «es (original)», «en (dubbed)»…
            boolean original = language == null || language.contains("(original)");
            // Orden: pista original, luego 251 (Opus) y 140 (M4A), luego contenedor y tasa de bits
            int score = (original ? 100_000_000 : 0)
                    + (format.getITag() == 251 ? 30_000_000 : format.getITag() == 140 ? 20_000_000 : codec * 1_000_000)
                    + Math.min(format.getBitrate(), 999_999);
            if (score > bestScore) {
                best = format;
                bestScore = score;
            }
        }
        if (best == null) {
            throw new Failure(Result.ERROR, "sin pista de audio");
        }
        Source source = new Source();
        source.url = best.getUrl();
        source.itag = best.getITag();
        try {
            source.length = Long.parseLong(best.getContentLength());
        } catch (NumberFormatException e) { // también si viene null
            throw new Failure(Result.ERROR, "sin contentLength");
        }
        source.extension = best.getMimeType().startsWith("audio/webm") ? ".webm" : ".m4a";
        return source;
    }

    /** Pide el último byte: confirma que acepta trozos y dice el tamaño total. */
    private static long probe(Source source) throws Failure, IOException {
        // Con la posición exacta: YouTube responde 416 al rango por sufijo (bytes=-1)
        HttpURLConnection connection = open(source, "bytes=" + (source.length - 1) + "-" + (source.length - 1));
        try {
            int code = connection.getResponseCode();
            String range = connection.getHeaderField("Content-Range");
            Log.d(TAG, "Último byte: HTTP " + code + ", " + range);
            if (code != HttpURLConnection.HTTP_PARTIAL) {
                throw httpFailure(code);
            }
            long total = range != null ? parseTotal(range) : 0;
            if (total <= 0) {
                throw new Failure(Result.ERROR, "sin tamaño total");
            }
            return total;
        } finally {
            connection.disconnect();
        }
    }

    private static long parseTotal(String contentRange) {
        try {
            return Long.parseLong(contentRange.substring(contentRange.lastIndexOf('/') + 1));
        } catch (NumberFormatException e) {
            return 0; // «bytes 0-0/*»
        }
    }

    private static HttpURLConnection open(Source source, String range) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(source.url).openConnection();
        connection.setConnectTimeout(TIMEOUT_MS);
        connection.setReadTimeout(TIMEOUT_MS);
        connection.setRequestProperty("User-Agent", CLIENT.getUserAgent());
        connection.setRequestProperty("Accept-Encoding", "identity"); // los bytes tal cual, para que cuadren los tamaños
        connection.setRequestProperty("Range", range);
        return connection;
    }

    private static Failure httpFailure(int code) {
        boolean refused = code == 403 || code == 429;
        return new Failure(refused ? Result.BLOCKED : Result.ERROR, "HTTP " + code, code);
    }

    /** Al cortarse la red, Android tarda un momento en darse por desconectado: la excepción lo dice antes. */
    private static boolean isNetworkError(Throwable e) {
        for (; e != null; e = e.getCause()) {
            if (e instanceof UnknownHostException || e instanceof SocketException || e instanceof SocketTimeoutException) {
                return true;
            }
        }
        return false;
    }

    static boolean isConnected(Context context) {
        ConnectivityManager cm = (ConnectivityManager) context.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo network = cm != null ? cm.getActiveNetworkInfo() : null;
        return network != null && network.isConnected();
    }

    private static void deleteLeftovers(Context context) {
        File[] files = dir(context).listFiles((d, name) -> name.endsWith(PART));
        if (files != null) {
            for (File file : files) {
                if (!file.delete()) {
                    Log.d(TAG, "No se pudo borrar " + file.getName());
                }
            }
        }
    }

    private static File dir(Context context) {
        return SongStorage.privateDir(context);
    }
}
