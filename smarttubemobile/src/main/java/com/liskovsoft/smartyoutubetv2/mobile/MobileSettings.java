package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

import androidx.appcompat.app.AppCompatDelegate;

/**
 * Ajustes propios de la app móvil que no existen en :common (por ahora, el tema).
 * Van en SharedPreferences aparte para no tocar el formato de las prefs de :common.
 */
final class MobileSettings {
    static final int THEME_SYSTEM = 0;
    static final int THEME_LIGHT = 1;
    static final int THEME_DARK = 2;

    private static final String PREFS = "mobile_settings";
    private static final String KEY_THEME = "theme_mode";
    private static final String KEY_AUTOPLAY = "autoplay_video";
    private static final String KEY_MINI_PLAYER = "mini_player_video";
    private static final String KEY_DATA_SAVER = "data_saver";
    private static final String KEY_AUDIO_LOW = "audio_quality_low";
    private static final String KEY_MUSIC_DATA_HEIGHT = "music_data_video_height";
    private static final String KEY_LAST_MUSIC = "last_music_song";
    private static final String KEY_DOWNLOAD_SESSION = "download_visitor_data";
    // Última canción de Música (Video.toString); caché para no leer el disco cada vez que se muestra la barra
    private static String sLastMusic;
    private static boolean sLastMusicLoaded;
    // Caché: se consulta en cada fin de video
    private static int sAutoplay = -1;
    private static int sMiniPlayer = -1;

    // Caché en memoria: se consulta en cada attachBaseContext y no hace falta leer el disco cada vez
    private static int sTheme = -1;

    private MobileSettings() {
    }

    static int getThemeMode(Context context) {
        if (sTheme == -1) {
            sTheme = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_THEME, THEME_SYSTEM);
        }
        return sTheme;
    }

    static void setThemeMode(Context context, int mode) {
        sTheme = mode;
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_THEME, mode).apply();
        applyDefaultNightMode(mode);
    }

    /**
     * Reproducción automática de videos normales. Va aparte de PlayerData.getPlaybackMode porque ese modo también
     * lo lee la Música (SongController/onSongEnded): apagarlo ahí rompería el paso al siguiente tema.
     */
    static boolean isAutoplayEnabled(Context context) {
        if (sAutoplay == -1) {
            sAutoplay = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_AUTOPLAY, true) ? 1 : 0;
        }
        return sAutoplay == 1;
    }

    static void setAutoplayEnabled(Context context, boolean enabled) {
        sAutoplay = enabled ? 1 : 0;
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTOPLAY, enabled).apply();
    }

    /** Al bajar un video normal queda como cuadro flotante; apagado, bajar lo cierra. */
    static boolean isMiniPlayerEnabled(Context context) {
        if (sMiniPlayer == -1) {
            sMiniPlayer = prefs(context).getBoolean(KEY_MINI_PLAYER, true) ? 1 : 0;
        }
        return sMiniPlayer == 1;
    }

    static void setMiniPlayerEnabled(Context context, boolean enabled) {
        sMiniPlayer = enabled ? 1 : 0;
        prefs(context).edit().putBoolean(KEY_MINI_PLAYER, enabled).apply();
    }

    // ---- Ahorro de datos (ver DataSaver) ----
    // Cachés: se consultan al cargar cada video y no hace falta leer el disco cada vez
    private static int sDataSaver = -1;
    private static int sAudioLow = -1;
    private static int sMusicDataHeight = -1;
    // Reproducción automática encendida a mano con datos móviles: vale solo hasta cerrar la app (no se guarda)
    private static boolean sDataAutoplayOn;

    /** Con datos móviles: video hasta 480p, menos búfer y sin reproducción automática. Encendido por defecto. */
    static boolean isDataSaverEnabled(Context context) {
        if (sDataSaver == -1) {
            sDataSaver = prefs(context).getBoolean(KEY_DATA_SAVER, true) ? 1 : 0;
        }
        return sDataSaver == 1;
    }

    static void setDataSaverEnabled(Context context, boolean enabled) {
        sDataSaver = enabled ? 1 : 0;
        prefs(context).edit().putBoolean(KEY_DATA_SAVER, enabled).apply();
    }

    /** Calidad de audio «Menor» (pista de menor bitrate); falso = «Mejor». Vale con Wi-Fi y con datos. */
    static boolean isLowAudio(Context context) {
        if (sAudioLow == -1) {
            sAudioLow = prefs(context).getBoolean(KEY_AUDIO_LOW, false) ? 1 : 0;
        }
        return sAudioLow == 1;
    }

    static void setLowAudio(Context context, boolean low) {
        sAudioLow = low ? 1 : 0;
        prefs(context).edit().putBoolean(KEY_AUDIO_LOW, low).apply();
    }

    static final int[] MUSIC_DATA_HEIGHTS = {144, 240, 360, 480};

    /** Tope de alto del video en una sesión de Música con datos móviles (por defecto 144). */
    static int getMusicDataHeight(Context context) {
        if (sMusicDataHeight == -1) {
            sMusicDataHeight = prefs(context).getInt(KEY_MUSIC_DATA_HEIGHT, 144);
        }
        return sMusicDataHeight;
    }

    static void setMusicDataHeight(Context context, int height) {
        sMusicDataHeight = height;
        prefs(context).edit().putInt(KEY_MUSIC_DATA_HEIGHT, height).apply();
    }

    static boolean isDataAutoplayOn() {
        return sDataAutoplayOn;
    }

    static void setDataAutoplayOn(boolean on) {
        sDataAutoplayOn = on;
    }

    /** La sesión (visitorData) con la que funcionó la última descarga, o null. Las prefs ya quedan en memoria. */
    static String getDownloadSession(Context context) {
        return prefs(context).getString(KEY_DOWNLOAD_SESSION, null);
    }

    /** null la olvida. */
    static void setDownloadSession(Context context, String visitorData) {
        prefs(context).edit().putString(KEY_DOWNLOAD_SESSION, visitorData).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Última canción escuchada en Música (Video.toString) o null. */
    static String getLastMusicSong(Context context) {
        if (!sLastMusicLoaded) {
            sLastMusic = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LAST_MUSIC, null);
            sLastMusicLoaded = true;
        }
        return sLastMusic;
    }

    /** null borra la canción guardada. Una escritura por canción, asíncrona (apply). */
    static void setLastMusicSong(Context context, String spec) {
        sLastMusic = spec;
        sLastMusicLoaded = true;
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_LAST_MUSIC, spec).apply();
    }

    /** Para componentes AppCompat (diálogos); las Activity de la app no lo son y usan {@link #wrap}. */
    static void applyDefaultNightMode(int mode) {
        AppCompatDelegate.setDefaultNightMode(mode == THEME_LIGHT ? AppCompatDelegate.MODE_NIGHT_NO
                : mode == THEME_DARK ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    /**
     * Las Activity heredan de FragmentActivity (no AppCompatActivity), así que AppCompatDelegate no les cambia
     * el modo noche: se fuerza el bit de noche de uiMode en su contexto, antes de inflar nada.
     * Solo se pasa lo que cambia: una Configuration completa congelaría la orientación del arranque.
     */
    static Context wrap(Context base) {
        int mode = getThemeMode(base);
        if (mode == THEME_SYSTEM) {
            return base;
        }
        Configuration config = new Configuration();
        config.fontScale = 0; // 0 = no imponer la escala de letra
        // Solo el bit de noche: el tipo queda sin definir y lo pone el sistema
        config.uiMode = mode == THEME_DARK ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
        return base.createConfigurationContext(config);
    }
}
