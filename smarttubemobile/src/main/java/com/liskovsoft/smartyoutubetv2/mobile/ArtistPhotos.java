package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Fotos de los artistas de «Descargas», del catálogo de YouTube Music: como mucho un pedido por artista, de a uno, y se
 * recuerdan 30 días (también «no tiene»), como en RepMe para PC. Un fallo no se guarda ni se repite hasta reabrir la app.
 * Se usa solo desde el hilo principal.
 */
final class ArtistPhotos {
    private static final String PREFS = "artist_photos";
    private static final long TTL_MS = 30L * 24 * 60 * 60 * 1000;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Set<String> ASKED = new HashSet<>(); // en curso o fallidos
    private static final ThreadPoolExecutor QUEUE =
            new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>());

    static {
        QUEUE.allowCoreThreadTimeOut(true);
    }

    private ArtistPhotos() {
    }

    /** La dirección de la foto; "": no tiene; null: todavía no se sabe. */
    @Nullable
    static String known(Context context, String key) {
        String value = prefs(context).getString(key, null);
        if (value == null) {
            return null;
        }
        int tab = value.indexOf('\t');
        long age = System.currentTimeMillis() - Long.parseLong(value.substring(0, tab));
        return age >= 0 && age < TTL_MS ? value.substring(tab + 1) : null; // fecha futura: se cambió el reloj
    }

    /** onFound solo corre si apareció una foto. */
    static void request(Context context, String key, String name, Runnable onFound) {
        final Context app = context.getApplicationContext();
        if (!SongDownloads.isConnected(app) || !ASKED.add(key)) {
            return;
        }
        QUEUE.execute(() -> {
            String url = SongInfo.artistPhoto(name);
            MAIN.post(() -> {
                if (url == null) {
                    return; // queda en ASKED: no se insiste
                }
                ASKED.remove(key);
                prefs(app).edit().putString(key, System.currentTimeMillis() + "\t" + url).apply();
                if (!url.isEmpty()) {
                    onFound.run();
                }
            });
        });
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
