package com.liskovsoft.smartyoutubetv2.mobile;

import android.util.Log;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.TimeUnit;

import io.reactivex.Single;
import io.reactivex.schedulers.Schedulers;

/** Lo que YouTube Music sabe de una canción (artista, álbum) o de una búsqueda. Sin cuenta ni cookies. */
final class SongInfo {
    private static final String TAG = "SongInfo";
    private static final String ENDPOINT = "https://music.youtube.com/youtubei/v1/";
    private static final String SONGS_ONLY = "EgWKAQIIAWoKEAkQBRAKEAMQBA=="; // filtro «Canciones» del buscador
    private static final String ARTISTS_ONLY = "EgWKAQIgAWoKEAkQBRAKEAMQBA=="; // filtro «Artistas»
    private static final int TIMEOUT_MS = 10_000;

    String title; // cualquiera puede ser null
    String artist;
    String album;
    String byline; // primer texto de la línea de autor: el canal, si no hay artista reconocido
    boolean video; // videoclip o subido por un usuario, no la pista del disco

    private SongInfo() {
    }

    /** null si falla o tarda más de 10 s en total. No llamar desde el hilo principal. */
    @Nullable
    static SongInfo fetch(String videoId) {
        try {
            JSONObject response = post("next", new JSONObject().put("videoId", videoId), videoId);
            JSONObject renderer = response != null ? find(response, videoId) : null;
            return renderer != null ? parse(renderer) : null;
        } catch (JSONException | RuntimeException e) {
            Log.d(TAG, "Sin datos de " + videoId + ": " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** Las canciones del catálogo para esa búsqueda; vacía si falla. No llamar desde el hilo principal. */
    static List<SongAlbum.Track> search(String query) {
        List<SongAlbum.Track> tracks = new ArrayList<>();
        try {
            JSONObject response = post("search",
                    new JSONObject().put("query", query).put("params", SONGS_ONLY), "la búsqueda");
            if (response != null) {
                collect(response, tracks);
            }
        } catch (JSONException | RuntimeException e) {
            Log.d(TAG, "Sin búsqueda: " + e.getClass().getSimpleName());
        }
        return tracks;
    }

    /**
     * La foto del artista que se llama igual; "": no hay; null: falló el pedido. No llamar desde el hilo principal.
     */
    @Nullable
    static String artistPhoto(String name) {
        try {
            JSONObject response = post("search",
                    new JSONObject().put("query", name).put("params", ARTISTS_ONLY), "un artista");
            if (response == null) {
                return null;
            }
            String photo = findPhoto(response, SongAlbum.norm(name));
            return photo != null ? photo : "";
        } catch (JSONException | RuntimeException e) {
            Log.d(TAG, "Sin foto: " + e.getClass().getSimpleName());
            return null;
        }
    }

    // El primer resultado con exactamente ese nombre: una foto de otro es peor que ninguna
    private static String findPhoto(Object node, String name) {
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            JSONObject renderer = object.optJSONObject("musicResponsiveListItemRenderer");
            if (renderer != null) {
                JSONObject column = dig(renderer.optJSONArray("flexColumns") != null
                        ? renderer.optJSONArray("flexColumns").optJSONObject(0) : null,
                        "musicResponsiveListItemFlexColumnRenderer");
                StringBuilder title = new StringBuilder();
                JSONArray runs = column != null ? runs(column, "text") : new JSONArray();
                for (int i = 0; i < runs.length(); i++) {
                    title.append(text(runs.optJSONObject(i)));
                }
                JSONObject image = dig(renderer, "thumbnail", "musicThumbnailRenderer", "thumbnail");
                JSONArray sizes = image != null ? image.optJSONArray("thumbnails") : null;
                JSONObject largest = sizes != null ? sizes.optJSONObject(sizes.length() - 1) : null;
                String url = largest != null ? largest.optString("url") : "";
                return url.startsWith("https://") && name.equals(SongAlbum.norm(title.toString())) ? url : null;
            }
            for (Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                String found = findPhoto(object.opt(keys.next()), name);
                if (found != null) {
                    return found;
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                String found = findPhoto(array.opt(i), name);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static JSONObject dig(JSONObject node, String... keys) {
        for (String key : keys) {
            node = node != null ? node.optJSONObject(key) : null;
        }
        return node;
    }

    /**
     * El mismo pedido para los géneros del buscador: con el idioma que se le diga, más plazo (las páginas pesan) y el
     * código HTTP en status. No llamar desde el hilo principal.
     */
    @Nullable
    static JSONObject query(String method, JSONObject body, String hl, @Nullable int[] status) {
        return post(method, body, "los géneros", hl, 2 * TIMEOUT_MS, status);
    }

    /** null si falla o tarda más de 10 s en total. */
    @Nullable
    private static JSONObject post(String method, JSONObject body, String what) {
        return post(method, body, what, "es", TIMEOUT_MS, null);
    }

    @Nullable
    private static JSONObject post(String method, JSONObject body, String what, String hl, int timeoutMs, int[] status) {
        try {
            // Los tiempos de la conexión son por lectura: el tope total lo pone Rx. Los errores se atrapan dentro
            // para que ninguno quede sin destinatario si ya venció el plazo.
            return Single.fromCallable(() -> request(method, body, what, hl, status))
                    .subscribeOn(Schedulers.io())
                    .timeout(timeoutMs, TimeUnit.MILLISECONDS)
                    .blockingGet()[0];
        } catch (RuntimeException e) {
            Log.d(TAG, "Sin datos de " + what + ": tardó demasiado");
            return null;
        }
    }

    // En un arreglo porque Rx no admite null
    private static JSONObject[] request(String method, JSONObject request, String what, String hl, int[] status) {
        HttpURLConnection connection = null;
        try {
            byte[] body = request
                    .put("context", new JSONObject().put("client", new JSONObject()
                            .put("clientName", "WEB_REMIX")
                            .put("clientVersion", "1.20261201.01.00")
                            .put("hl", hl)))
                    .toString().getBytes("UTF-8");
            connection = (HttpURLConnection) new URL(ENDPOINT + method + "?prettyPrint=false").openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestProperty("Content-Type", "application/json");
            // Con el de Android por defecto la búsqueda llega sin enlaces: no se sabe qué texto es artista o álbum
            connection.setRequestProperty("User-Agent", "Mozilla/5.0");
            connection.setRequestProperty("Origin", "https://music.youtube.com");
            connection.setDoOutput(true);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body);
            }
            int code = connection.getResponseCode();
            if (status != null) {
                status[0] = code;
            }
            if (code != HttpURLConnection.HTTP_OK) {
                Log.d(TAG, "HTTP " + code + " para " + what);
                return new JSONObject[1];
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = connection.getInputStream()) {
                byte[] buffer = new byte[16 * 1024];
                for (int read; (read = in.read(buffer)) >= 0; ) {
                    bytes.write(buffer, 0, read);
                }
            }
            return new JSONObject[]{new JSONObject(bytes.toString("UTF-8"))};
        } catch (IOException | JSONException | RuntimeException e) {
            // Solo el tipo: el mensaje puede traer la URL
            Log.d(TAG, "Sin datos de " + what + ": " + e.getClass().getSimpleName());
            return new JSONObject[1];
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    // El playlistPanelVideoRenderer de esa canción, esté donde esté en la respuesta
    private static JSONObject find(Object node, String videoId) {
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            JSONObject renderer = object.optJSONObject("playlistPanelVideoRenderer");
            if (renderer != null && videoId.equals(renderer.optString("videoId"))) {
                return renderer;
            }
            for (Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                JSONObject found = find(object.opt(keys.next()), videoId);
                if (found != null) {
                    return found;
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                JSONObject found = find(array.opt(i), videoId);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    // Cada musicResponsiveListItemRenderer, en el orden del buscador
    private static void collect(Object node, List<SongAlbum.Track> tracks) {
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            JSONObject renderer = object.optJSONObject("musicResponsiveListItemRenderer");
            if (renderer != null) {
                add(renderer, tracks);
                return;
            }
            for (Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                collect(object.opt(keys.next()), tracks);
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                collect(array.opt(i), tracks);
            }
        }
    }

    // Título en la primera columna; artistas y álbum, en las siguientes
    private static void add(JSONObject renderer, List<SongAlbum.Track> tracks) {
        JSONArray columns = renderer.optJSONArray("flexColumns");
        StringBuilder title = new StringBuilder();
        List<String> artists = new ArrayList<>();
        String album = null;
        for (int i = 0; columns != null && i < columns.length(); i++) {
            JSONObject column = columns.optJSONObject(i);
            column = column != null ? column.optJSONObject("musicResponsiveListItemFlexColumnRenderer") : null;
            if (column == null) {
                continue;
            }
            JSONArray runs = runs(column, "text");
            for (int j = 0; j < runs.length(); j++) {
                JSONObject run = runs.optJSONObject(j);
                if (i == 0) {
                    title.append(text(run));
                    continue;
                }
                String type = run != null ? pageType(run) : null;
                if ("MUSIC_PAGE_TYPE_ARTIST".equals(type)) {
                    artists.add(text(run));
                } else if (album == null && "MUSIC_PAGE_TYPE_ALBUM".equals(type)) {
                    album = text(run);
                }
            }
        }
        if (title.length() > 0) {
            SongAlbum.Track track = new SongAlbum.Track(title.toString(), artists, album);
            JSONObject data = renderer.optJSONObject("playlistItemData");
            track.id = data != null && data.has("videoId") ? data.optString("videoId") : null;
            tracks.add(track);
        }
    }

    private static SongInfo parse(JSONObject renderer) {
        SongInfo info = new SongInfo();
        StringBuilder title = new StringBuilder();
        JSONArray runs = runs(renderer, "title");
        for (int i = 0; i < runs.length(); i++) {
            title.append(text(runs.optJSONObject(i)));
        }
        info.title = title.length() > 0 ? title.toString() : null;
        // Como en RepMe para PC: ATV es la pista del disco; cualquier otro tipo es un video. Sin tipo no se supone
        JSONObject watch = dig(renderer, "navigationEndpoint", "watchEndpoint",
                "watchEndpointMusicSupportedConfigs", "watchEndpointMusicConfig");
        String videoType = watch != null ? watch.optString("musicVideoType") : "";
        info.video = !videoType.isEmpty() && !"MUSIC_VIDEO_TYPE_ATV".equals(videoType);

        runs = runs(renderer, "longBylineText");
        for (int i = 0; i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            String text = text(run);
            if (text.isEmpty()) {
                continue;
            }
            if (info.byline == null) {
                info.byline = text;
            }
            String type = pageType(run);
            if (info.artist == null && "MUSIC_PAGE_TYPE_ARTIST".equals(type)) {
                info.artist = text;
            } else if (info.album == null && "MUSIC_PAGE_TYPE_ALBUM".equals(type)) {
                info.album = text;
            }
        }
        return info;
    }

    private static JSONArray runs(JSONObject parent, String key) {
        JSONObject object = parent.optJSONObject(key);
        JSONArray runs = object != null ? object.optJSONArray("runs") : null;
        return runs != null ? runs : new JSONArray();
    }

    private static String text(JSONObject run) {
        return run != null ? run.optString("text") : "";
    }

    private static String pageType(JSONObject node) {
        for (String key : new String[]{"navigationEndpoint", "browseEndpoint",
                "browseEndpointContextSupportedConfigs", "browseEndpointContextMusicConfig"}) {
            node = node != null ? node.optJSONObject(key) : null;
        }
        return node != null ? node.optString("pageType") : null;
    }
}
