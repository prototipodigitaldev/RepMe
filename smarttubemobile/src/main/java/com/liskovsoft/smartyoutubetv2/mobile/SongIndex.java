package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Log;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * Índice de canciones guardadas (videoId → ficha) en un JSON de la carpeta interna. Se lee una vez y queda en
 * memoria. Todos los métodos son sincronizados: lo usan el menú (hilo principal) y las descargas.
 */
final class SongIndex {
    private static final String TAG = "SongIndex";
    private static final String NAME = "songs.json";

    private static JSONObject sCards; // null: sin leer todavía

    private SongIndex() {
    }

    static final class Card {
        String uri; // content:// (MediaStore) o file:// (Android 9 o anterior)
        String title;
        String artist;
        String album; // puede ser null
        long size;
        int itag; // 0: no se sabe (venía del formato anterior)
        long date;
    }

    @Nullable
    static synchronized Card get(Context context, String videoId) {
        JSONObject json = load(context).optJSONObject(videoId);
        if (json == null) {
            return null;
        }
        Card card = new Card();
        card.uri = json.optString("uri");
        card.title = json.optString("title");
        card.artist = json.optString("artist");
        card.album = json.has("album") ? json.optString("album") : null;
        card.size = json.optLong("size");
        card.itag = json.optInt("itag");
        card.date = json.optLong("date");
        return card;
    }

    /** false: no se pudo escribir y la ficha no quedó. */
    static synchronized boolean put(Context context, String videoId, Card card) {
        JSONObject cards = load(context);
        Object previous = cards.opt(videoId);
        try {
            cards.put(videoId, new JSONObject()
                    .put("uri", card.uri)
                    .put("title", card.title)
                    .put("artist", card.artist)
                    .put("album", card.album) // con null no se guarda la clave
                    .put("size", card.size)
                    .put("itag", card.itag)
                    .put("date", card.date));
            if (write(context)) {
                return true;
            }
            cards.put(videoId, previous); // con null la quita
        } catch (JSONException e) {
            Log.d(TAG, "Ficha no válida de " + videoId);
        }
        return false;
    }

    static synchronized void remove(Context context, String videoId) {
        load(context).remove(videoId);
        write(context);
    }

    static synchronized void preload(Context context) {
        load(context);
    }

    private static JSONObject load(Context context) {
        if (sCards != null) {
            return sCards;
        }
        try {
            sCards = new JSONObject(new String(file(context).readFully(), "UTF-8"));
        } catch (FileNotFoundException e) {
            sCards = new JSONObject();
        } catch (IOException | JSONException e) {
            // Dañado: se aparta para no pisarlo y se empieza de nuevo; las canciones no se tocan
            Log.d(TAG, "Índice ilegible: " + e.getClass().getSimpleName());
            File damaged = new File(context.getFilesDir(), NAME);
            if (!damaged.renameTo(new File(context.getFilesDir(), NAME + ".bad"))) {
                Log.d(TAG, "No se pudo apartar el índice");
            }
            sCards = new JSONObject();
        }
        return sCards;
    }

    private static boolean write(Context context) {
        AtomicFile file = file(context);
        FileOutputStream out = null;
        try {
            out = file.startWrite();
            out.write(sCards.toString().getBytes("UTF-8"));
            file.finishWrite(out);
            return true;
        } catch (IOException e) {
            if (out != null) {
                file.failWrite(out);
            }
            Log.d(TAG, "No se pudo escribir el índice");
            return false;
        }
    }

    private static AtomicFile file(Context context) {
        return new AtomicFile(new File(context.getFilesDir(), NAME));
    }
}
