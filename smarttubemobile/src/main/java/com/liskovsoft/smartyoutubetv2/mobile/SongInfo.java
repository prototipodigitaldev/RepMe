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
import java.util.Iterator;
import java.util.concurrent.TimeUnit;

import io.reactivex.Single;
import io.reactivex.schedulers.Schedulers;

/** Artista y álbum de una canción según YouTube Music: una sola petición, sin cuenta ni cookies. */
final class SongInfo {
    private static final String TAG = "SongInfo";
    private static final String ENDPOINT = "https://music.youtube.com/youtubei/v1/next?prettyPrint=false";
    private static final int TIMEOUT_MS = 10_000;

    String title; // cualquiera puede ser null
    String artist;
    String album;
    String byline; // primer texto de la línea de autor: el canal, si no hay artista reconocido

    private SongInfo() {
    }

    /** null si falla o tarda más de 10 s en total. No llamar desde el hilo principal. */
    @Nullable
    static SongInfo fetch(String videoId) {
        try {
            // Los tiempos de la conexión son por lectura: el tope total lo pone Rx. Los errores se atrapan dentro
            // para que ninguno quede sin destinatario si ya venció el plazo.
            return Single.fromCallable(() -> request(videoId))
                    .subscribeOn(Schedulers.io())
                    .timeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    .blockingGet()[0];
        } catch (RuntimeException e) {
            Log.d(TAG, "Sin datos de " + videoId + ": tardó demasiado");
            return null;
        }
    }

    // En un arreglo porque Rx no admite null
    private static SongInfo[] request(String videoId) {
        HttpURLConnection connection = null;
        try {
            byte[] body = new JSONObject()
                    .put("context", new JSONObject().put("client", new JSONObject()
                            .put("clientName", "WEB_REMIX")
                            .put("clientVersion", "1.20261201.01.00")
                            .put("hl", "es")))
                    .put("videoId", videoId)
                    .toString().getBytes("UTF-8");
            connection = (HttpURLConnection) new URL(ENDPOINT).openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("Origin", "https://music.youtube.com");
            connection.setDoOutput(true);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body);
            }
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                Log.d(TAG, "HTTP " + code + " para " + videoId);
                return new SongInfo[1];
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = connection.getInputStream()) {
                byte[] buffer = new byte[16 * 1024];
                for (int read; (read = in.read(buffer)) >= 0; ) {
                    bytes.write(buffer, 0, read);
                }
            }
            JSONObject renderer = find(new JSONObject(bytes.toString("UTF-8")), videoId);
            return new SongInfo[]{renderer != null ? parse(renderer) : null};
        } catch (IOException | JSONException | RuntimeException e) {
            // Solo el tipo: el mensaje puede traer la URL
            Log.d(TAG, "Sin datos de " + videoId + ": " + e.getClass().getSimpleName());
            return new SongInfo[1];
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

    private static SongInfo parse(JSONObject renderer) {
        SongInfo info = new SongInfo();
        StringBuilder title = new StringBuilder();
        JSONArray runs = runs(renderer, "title");
        for (int i = 0; i < runs.length(); i++) {
            title.append(text(runs.optJSONObject(i)));
        }
        info.title = title.length() > 0 ? title.toString() : null;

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
