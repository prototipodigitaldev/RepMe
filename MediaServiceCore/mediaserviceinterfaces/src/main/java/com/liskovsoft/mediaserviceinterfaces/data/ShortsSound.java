package com.liskovsoft.mediaserviceinterfaces.data;

/** Sonido de un Short. Solo el token de la lista de videos es seguro; lo demás puede ser null si no vino. */
public interface ShortsSound {
    /** Imagen chica (el botón de la columna). */
    String getIconUrl();
    String getCoverUrl();
    String getName();
    String getAuthor();
    /** Con él se piden los Shorts que usan este sonido. */
    String getVideosToken();
}
