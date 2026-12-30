package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.helpers.MessageHelpers;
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
import java.net.URL;
import java.util.regex.Pattern;

import io.reactivex.schedulers.Schedulers;

/**
 * Canciones guardadas en el teléfono: solo el audio, en la carpeta propia de la app (sin permisos).
 * El archivo con su nombre final existe únicamente si está completo; mientras baja es <videoId>.part.
 * Prueba de viabilidad: una descarga a la vez, sin cola, servicio ni notificación.
 */
final class SongDownloads {
    private static final String TAG = "SongDownloads";
    private static final AppClient CLIENT = AppClient.VISIONOS;
    private static final int CHUNK_BYTES = 1024 * 1024;
    private static final int TIMEOUT_MS = 20_000;
    private static final String PART = ".part";
    private static final Pattern VALID_ID = Pattern.compile("[A-Za-z0-9_-]+");

    private static volatile String sId; // canción que se está bajando (null: ninguna)
    private static volatile int sPercent;

    private SongDownloads() {
    }

    /** Fallo con un aviso propio para el usuario. */
    private static final class Failure extends Exception {
        final int messageRes;

        Failure(int messageRes, String detail) {
            super(detail);
            this.messageRes = messageRes;
        }
    }

    private static final class Source {
        String url;
        int itag;
        String extension;
        long length; // el anunciado en los datos del video; el que manda es el de Content-Range
    }

    /** El id termina siendo nombre de archivo: nada que pueda salirse de la carpeta. */
    static boolean isValidId(String videoId) {
        return videoId != null && VALID_ID.matcher(videoId).matches();
    }

    /** Archivo completo de la canción, o null. */
    @Nullable
    static File find(Context context, String videoId) {
        if (!isValidId(videoId)) {
            return null;
        }
        File dir = dir(context);
        File file = new File(dir, videoId + ".webm");
        if (file.isFile()) {
            return file;
        }
        file = new File(dir, videoId + ".m4a");
        return file.isFile() ? file : null;
    }

    static boolean isDownloading(String videoId) {
        return videoId != null && videoId.equals(sId);
    }

    static int percent() {
        return sPercent;
    }

    static void remove(Context context, String videoId) {
        File file = find(context, videoId);
        if (file != null && !file.delete()) {
            Log.d(TAG, "No se pudo borrar " + videoId);
        }
    }

    /** Lo que suena en vez de pedir a YouTube: solo con el archivo completo Y sin conexión. */
    @Nullable
    static Uri offlineUri(Context context, String videoId) {
        if (isConnected(context)) {
            return null; // con internet todo sigue como siempre
        }
        File file = find(context, videoId);
        return file != null ? Uri.fromFile(file) : null;
    }

    /** Desde el hilo principal. */
    static void start(Context context, String videoId) {
        final Context app = context.getApplicationContext();
        if (!isValidId(videoId) || videoId.equals(sId)) {
            return;
        }
        if (sId != null) {
            MessageHelpers.showMessage(app, R.string.mobile_download_busy);
            return;
        }
        sId = videoId;
        sPercent = 0;
        MessageHelpers.showMessage(app, R.string.mobile_download_started);
        Schedulers.io().scheduleDirect(() -> run(app, videoId));
    }

    private static void run(Context app, String videoId) {
        File part = new File(dir(app), videoId + PART);
        int message;
        try {
            download(app, videoId, part);
            message = R.string.mobile_download_done;
        } catch (Failure e) {
            Log.d(TAG, "Falló " + videoId + ": " + e.getMessage());
            message = e.messageRes;
        } catch (Throwable e) {
            // Solo el tipo: el mensaje de una excepción de red puede traer la URL
            Log.d(TAG, "Falló " + videoId + ": " + e.getClass().getSimpleName());
            message = !isConnected(app) ? R.string.mobile_download_no_network
                    : dir(app).getUsableSpace() < CHUNK_BYTES ? R.string.mobile_download_no_space
                    : R.string.mobile_download_error;
        }
        if (part.exists() && !part.delete()) {
            Log.d(TAG, "No se pudo borrar el .part de " + videoId);
        }
        sId = null;
        final int result = message;
        new Handler(Looper.getMainLooper()).post(() -> MessageHelpers.showMessage(app, result));
    }

    private static void download(Context app, String videoId, File part) throws Failure, IOException {
        long startMs = SystemClock.elapsedRealtime();
        if (!isConnected(app)) {
            throw new Failure(R.string.mobile_download_no_network, "sin conexión");
        }
        deleteLeftovers(app); // .part que dejó una app cerrada a media descarga
        Source source = fetch(videoId, 0);
        final long total = probe(source);
        Log.d(TAG, "Cliente " + CLIENT.name() + ", itag " + source.itag + ", total " + total + " bytes");
        if (dir(app).getUsableSpace() < total + CHUNK_BYTES) {
            throw new Failure(R.string.mobile_download_no_space, "sin espacio");
        }
        File target = new File(dir(app), videoId + source.extension);

        try (OutputStream out = new FileOutputStream(part)) {
            byte[] buffer = new byte[32 * 1024];
            boolean renewed = false;
            long done = 0;
            while (done < total) {
                long end = Math.min(done + CHUNK_BYTES, total) - 1;
                HttpURLConnection connection = open(source, "bytes=" + done + "-" + end);
                try {
                    int code = connection.getResponseCode();
                    if (code != HttpURLConnection.HTTP_PARTIAL) {
                        Log.d(TAG, "HTTP " + code + " en el byte " + done);
                        if (renewed) {
                            throw httpFailure(code);
                        }
                        renewed = true; // una sola vez: la URL pudo vencer a media descarga
                        Source fresh = fetch(videoId, source.itag);
                        if (probe(fresh) != total) {
                            throw new Failure(R.string.mobile_download_error, "cambió el tamaño al renovar");
                        }
                        source = fresh;
                        continue;
                    }
                    String range = connection.getHeaderField("Content-Range");
                    if (!("bytes " + done + "-" + end + "/" + total).equals(range)) {
                        throw new Failure(R.string.mobile_download_error, "Content-Range inesperado: " + range);
                    }
                    try (InputStream in = connection.getInputStream()) {
                        long left = end - done + 1;
                        while (left > 0) {
                            int read = in.read(buffer, 0, (int) Math.min(buffer.length, left));
                            if (read < 0) {
                                throw new Failure(R.string.mobile_download_error, "trozo cortado");
                            }
                            out.write(buffer, 0, read);
                            left -= read;
                        }
                    }
                    done = end + 1;
                    sPercent = (int) (done * 100 / total);
                } finally {
                    connection.disconnect();
                }
            }
        }

        if (part.length() != total || !part.renameTo(target)) {
            throw new Failure(R.string.mobile_download_error, "archivo " + part.length() + " de " + total);
        }
        Log.d(TAG, "Completa " + videoId + ": " + target.length() + " de " + total + " bytes en "
                + (SystemClock.elapsedRealtime() - startMs) + " ms");
    }

    /** Pide los datos del video y elige la pista de audio. Con itag distinto de 0 solo vale esa misma. */
    private static Source fetch(String videoId, int itag) throws Failure {
        VideoInfo info = VideoInfoService.instance().getVideoInfo(CLIENT, videoId, null);
        if (info == null) {
            throw new Failure(R.string.mobile_download_error, "sin respuesta de YouTube");
        }
        // LOGIN_REQUIRED («no eres un bot»), no reproducible o un avance en lugar del video: no se insiste
        if (info.isUnplayable() || info.getAdaptiveFormats() == null || info.getVideoDetails() == null
                || !videoId.equals(info.getVideoDetails().getVideoId())) {
            throw new Failure(R.string.mobile_download_refused, "no reproducible: " + info.getPlayabilityStatus());
        }
        if (info.isLive()) {
            throw new Failure(R.string.mobile_download_error, "es un directo");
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
            throw new Failure(R.string.mobile_download_error, "sin pista de audio");
        }
        Source source = new Source();
        source.url = best.getUrl();
        source.itag = best.getITag();
        try {
            source.length = Long.parseLong(best.getContentLength());
        } catch (NumberFormatException e) { // también si viene null
            throw new Failure(R.string.mobile_download_error, "sin contentLength");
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
                throw new Failure(R.string.mobile_download_error, "sin tamaño total");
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
        return new Failure(refused ? R.string.mobile_download_refused : R.string.mobile_download_error, "HTTP " + code);
    }

    private static boolean isConnected(Context context) {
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
        File dir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC);
        return dir != null ? dir : context.getFilesDir();
    }
}
