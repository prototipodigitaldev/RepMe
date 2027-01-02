package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * Registro de las listas que se mandaron a descargar (listId → título, canciones y fecha), en un JSON de la carpeta
 * interna. Se muestra en la pestaña «Listas» de Descargas. Toca el disco: no llamar desde el hilo principal.
 */
final class SongLists {
    private static final String TAG = "SongLists";
    private static final String NAME = "song_lists.json";

    static final class Entry {
        final String id;
        final String title;
        final List<String> songs; // en el orden de la lista; pueden no estar todas en el teléfono
        final long date;

        private Entry(String id, String title, List<String> songs, long date) {
            this.id = id;
            this.title = title;
            this.songs = songs;
            this.date = date;
        }
    }

    private SongLists() {
    }

    /** Las listas anotadas, la más reciente primero. Sin archivo o dañado: ninguna. */
    static synchronized List<Entry> all(Context context) {
        List<Entry> result = new ArrayList<>();
        try {
            JSONObject lists = new JSONObject(new String(
                    new AtomicFile(new File(context.getFilesDir(), NAME)).readFully(), "UTF-8"));
            for (Iterator<String> ids = lists.keys(); ids.hasNext(); ) {
                String id = ids.next();
                JSONObject list = lists.optJSONObject(id);
                JSONArray songs = list != null ? list.optJSONArray("songs") : null;
                if (songs == null) {
                    continue;
                }
                List<String> videoIds = new ArrayList<>(songs.length());
                for (int i = 0; i < songs.length(); i++) {
                    videoIds.add(songs.optString(i));
                }
                result.add(new Entry(id, list.optString("title"), videoIds, list.optLong("date")));
            }
        } catch (FileNotFoundException e) {
            // Todavía no se descargó ninguna lista
        } catch (IOException | JSONException | RuntimeException e) {
            Log.d(TAG, "Registro de listas ilegible: " + e.getClass().getSimpleName());
        }
        Collections.sort(result, (a, b) -> Long.compare(b.date, a.date));
        return result;
    }

    /** Si la lista ya estaba, se reemplaza. Un fallo solo se anota: la descarga sigue igual. */
    static synchronized void put(Context context, String listId, String title, List<String> videoIds) {
        AtomicFile file = new AtomicFile(new File(context.getFilesDir(), NAME));
        FileOutputStream out = null;
        try {
            JSONObject lists;
            try {
                lists = new JSONObject(new String(file.readFully(), "UTF-8"));
            } catch (FileNotFoundException | JSONException e) {
                lists = new JSONObject(); // la primera, o un registro dañado
            }
            lists.put(listId, new JSONObject()
                    .put("title", title)
                    .put("songs", new JSONArray(videoIds))
                    .put("date", System.currentTimeMillis()));
            byte[] bytes = lists.toString().getBytes("UTF-8");
            out = file.startWrite();
            out.write(bytes);
            file.finishWrite(out);
        } catch (IOException | JSONException | RuntimeException e) {
            if (out != null) {
                file.failWrite(out);
            }
            Log.d(TAG, "No se pudo anotar la lista: " + e.getClass().getSimpleName());
        }
    }
}
