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
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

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
        String album; // el disco de verdad; puede ser null
        String clip; // el videoclip de la lista del álbum en cuyo lugar se bajó esta, del disco; casi siempre null
        String folder; // sin disco: la lista de la que se bajó o «Sencillos». Null en videoclips y fichas viejas
        long size;
        boolean video; // es el audio de un videoclip; false también en las fichas viejas
        int itag; // 0: no se sabe (venía del formato anterior)
        long date;
    }

    @Nullable
    static synchronized Card get(Context context, String videoId) {
        JSONObject cards = load(context);
        JSONObject json = cards.optJSONObject(key(cards, videoId));
        return json != null ? card(json) : null;
    }

    /** Bajo qué id quedó: el propio o, para un videoclip cambiado por la versión del disco, el de esa. */
    private static String key(JSONObject cards, String videoId) {
        if (!cards.has(videoId)) {
            for (Iterator<String> ids = cards.keys(); ids.hasNext(); ) {
                String id = ids.next();
                JSONObject json = cards.optJSONObject(id);
                if (json != null && videoId.equals(json.optString("clip"))) {
                    return id;
                }
            }
        }
        return videoId;
    }

    /** Copia de todas las fichas (videoId → ficha). Solo lee la memoria: no comprueba que los archivos sigan. */
    static synchronized Map<String, Card> all(Context context) {
        JSONObject cards = load(context);
        Map<String, Card> result = new LinkedHashMap<>(cards.length());
        for (Iterator<String> ids = cards.keys(); ids.hasNext(); ) {
            String videoId = ids.next();
            JSONObject json = cards.optJSONObject(videoId);
            if (json != null) {
                result.put(videoId, card(json));
            }
        }
        return result;
    }

    private static Card card(JSONObject json) {
        Card card = new Card();
        card.uri = json.optString("uri");
        card.title = json.optString("title");
        card.artist = json.optString("artist");
        card.album = json.has("album") ? json.optString("album") : null;
        card.folder = json.has("folder") ? json.optString("folder") : null;
        card.clip = json.has("clip") ? json.optString("clip") : null;
        card.video = json.optBoolean("video");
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
                    .put("folder", card.folder)
                    .put("clip", card.clip)
                    .put("video", card.video ? Boolean.TRUE : null)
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
        JSONObject cards = load(context);
        cards.remove(key(cards, videoId));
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
