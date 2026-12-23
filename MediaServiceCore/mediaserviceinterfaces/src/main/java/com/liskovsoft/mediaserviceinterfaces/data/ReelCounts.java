package com.liskovsoft.mediaserviceinterfaces.data;

/** Contadores de un Short ya formateados por YouTube ("38 K"). Cualquiera puede ser null si no vino. */
public interface ReelCounts {
    String getCommentCount();
    String getSaveCount();
}
