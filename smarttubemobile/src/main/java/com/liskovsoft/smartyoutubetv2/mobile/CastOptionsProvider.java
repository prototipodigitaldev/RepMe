package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;

import com.google.android.gms.cast.framework.CastOptions;
import com.google.android.gms.cast.framework.OptionsProvider;
import com.google.android.gms.cast.framework.SessionProvider;

import java.util.List;

/**
 * Opciones de Google Cast. El receptor es la app de YouTube del Chromecast / Google TV (no un receptor propio):
 * a ella se le manda el video con el protocolo «lounge» (ver YouTubeCastSender).
 */
public class CastOptionsProvider implements OptionsProvider {
    /** Id de la app receptora de YouTube */
    static final String YOUTUBE_RECEIVER_ID = "233637DE";

    @Override
    public CastOptions getCastOptions(Context context) {
        return new CastOptions.Builder()
                .setReceiverApplicationId(YOUTUBE_RECEIVER_ID)
                .build();
    }

    @Override
    public List<SessionProvider> getAdditionalSessionProviders(Context context) {
        return null;
    }
}
