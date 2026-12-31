package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.net.ConnectivityManager;

/**
 * Ahorro de datos: activo cuando el interruptor de Ajustes está encendido y la red actual es de uso medido (datos
 * móviles). Se consulta al cargar cada video y en eventos (fin de video, botón de reproducción automática). Además
 * PlaybackFragment tiene un NetworkCallback (solo eventos de red, nada por cuadro) que reaplica la calidad de video
 * cuando el teléfono pasa de Wi-Fi a datos o al revés a mitad de un video. En Wi-Fi no medido todo queda como siempre.
 */
final class DataSaver {
    /** Tope de alto del video con datos móviles. */
    static final int MAX_HEIGHT = 480;
    /** Búfer por delante con datos móviles (el medio de common es 30 s). */
    static final int MAX_BUFFER_MS = 15_000;

    private DataSaver() {
    }

    static boolean isActive(Context context) {
        if (context == null || !MobileSettings.isDataSaverEnabled(context)) {
            return false;
        }
        return isMetered(context);
    }

    /** La red actual es de uso medido (datos móviles), esté o no el ahorro encendido. */
    static boolean isMetered(Context context) {
        ConnectivityManager cm = (ConnectivityManager) context.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
        return cm != null && cm.isActiveNetworkMetered();
    }

    /** Reproducción automática efectiva: con ahorro activo manda la bandera en memoria; si no, el ajuste guardado. */
    static boolean isAutoplayEffective(Context context) {
        return isActive(context) ? MobileSettings.isDataAutoplayOn() : MobileSettings.isAutoplayEnabled(context);
    }
}
