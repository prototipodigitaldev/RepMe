package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;

import io.reactivex.schedulers.Schedulers;

/**
 * Carátulas de las tarjetas de género, con poca carga para YouTube: de a una, solo de las tarjetas a la vista (la que
 * sale antes de su turno se salta) y recordadas 30 días, también «no tiene». Un fallo no se guarda ni se repite hasta
 * reabrir la app, y con un 429 o 403 se deja de pedir. Se usa solo desde el hilo principal.
 */
final class GenreCovers {
    private static final String TAG = "GenreCovers";
    private static final String PREFS = "genre_covers";
    private static final long TTL_MS = 30L * 24 * 60 * 60 * 1000;

    interface Listener {
        void onCover(String genreId, String url);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LinkedHashMap<String, MusicGenres.Genre> PENDING = new LinkedHashMap<>(); // a la vista
    private static final Set<String> FAILED = new HashSet<>();
    private static String sAsking; // el que está en curso
    private static boolean sStopped;
    private static boolean sActive;
    private static Context sContext; // con el idioma de la app; solo mientras hay pantalla
    private static Listener sListener;

    private GenreCovers() {
    }

    static void attach(Context context, Listener listener) {
        sContext = context;
        sListener = listener;
    }

    /** Al salir de la pantalla: se vacía la cola. */
    static void detach(Listener listener) {
        if (sListener != listener) {
            return;
        }
        sListener = null;
        sContext = null;
        sActive = false;
        PENDING.clear();
    }

    /** Falso con las tarjetas tapadas: la cola espera. */
    static void setActive(boolean active) {
        sActive = active;
        next();
    }

    /** La dirección de la carátula; "": no tiene; null: todavía no se sabe. */
    @Nullable
    static String known(Context context, String id) {
        String value = prefs(context).getString(id, null);
        if (value == null) {
            return null;
        }
        int tab = value.indexOf('\t');
        long age = System.currentTimeMillis() - Long.parseLong(value.substring(0, tab));
        return age >= 0 && age < TTL_MS ? value.substring(tab + 1) : null; // fecha futura: se cambió el reloj
    }

    static void want(MusicGenres.Genre genre) {
        if (!FAILED.contains(genre.id) && !genre.id.equals(sAsking)) {
            PENDING.put(genre.id, genre);
            next();
        }
    }

    static void drop(MusicGenres.Genre genre) {
        PENDING.remove(genre.id);
    }

    private static void next() {
        if (sAsking != null || !sActive || sStopped || sContext == null || PENDING.isEmpty()
                || !SongDownloads.isConnected(sContext)) {
            return;
        }
        final MusicGenres.Genre genre = PENDING.values().iterator().next();
        PENDING.remove(genre.id);
        final Context app = sContext.getApplicationContext();
        final String hl = MusicGenres.hl(sContext);
        sAsking = genre.id;
        Log.d(TAG, "Pidiendo carátula de " + genre.name);
        Schedulers.io().scheduleDirect(() -> {
            final int[] status = new int[1];
            final String url = MusicGenres.cover(genre, hl, status);
            MAIN.post(() -> done(app, genre.id, url, status[0]));
        });
    }

    private static void done(Context app, String id, String url, int status) {
        sAsking = null;
        if (status == 429 || status == 403) {
            sStopped = true;
        }
        if (url == null) {
            FAILED.add(id);
        } else {
            prefs(app).edit().putString(id, System.currentTimeMillis() + "\t" + url).apply();
            if (!url.isEmpty() && sListener != null) {
                sListener.onCover(id, url);
            }
        }
        next();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
