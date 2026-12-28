package com.liskovsoft.smartyoutubetv2.mobile;

import android.view.View;
import android.widget.TextView;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.Timeline;
import com.google.android.exoplayer2.ui.PlayerControlView;
import com.google.android.exoplayer2.ui.TimeBar;
import com.liskovsoft.sharedutils.mylogger.Log;

/**
 * Barra de tiempo de un video EN VIVO. ExoPlayer rellena la barra con la ventana cruda (unas 48 h hacia adelante);
 * aquí, solo si el video es vivo, la duración pasa a ser el borde vivo y «exo_duration» se vuelve la marca «● EN VIVO»
 * (roja en el borde, gris si vas atrasado; al tocarla vuelve al borde).
 * No agrega timers: se engancha al tick de progreso que PlayerControlView ya tiene (solo corre con los controles visibles).
 */
final class LiveBar implements PlayerControlView.ProgressUpdateListener {
    private static final String TAG = LiveBar.class.getSimpleName();
    private static final int RED = 0xFFFF0000;
    private static final int GRAY = 0xFFAAAAAA;
    /** Margen para considerar que se está «en el borde» */
    static final long EDGE_MARGIN_MS = 12_000;
    /** Cuánto antes del borde se aterriza al volver (el borde exacto aún no tiene datos) */
    private static final long EDGE_BUFFER_MS = 5_000;

    interface Source {
        boolean isLive();

        /** Borde vivo en la misma escala de tiempo que la posición del player, o -1 si aún no se conoce. */
        long edgeMs();

        void seekTo(long positionMs);
    }

    /** «● EN VIVO» en el idioma de la app; se arma una vez porque update corre en cada tick */
    private final String mLiveText;
    private final Source mSource;
    private final TimeBar mBar;
    private final TextView mPosition;
    private final TextView mDuration;
    private final View mSeparator;
    // Estado pintado, para tocar las vistas solo cuando cambia
    private boolean mLiveShown;
    private boolean mAtEdge;

    private LiveBar(PlayerControlView controls, Source source, int barId, View separator) {
        mSource = source;
        mLiveText = "\u25CF " + controls.getContext().getString(R.string.mobile_playlist_badge_live);
        mBar = controls.findViewById(barId);
        mPosition = controls.findViewById(com.google.android.exoplayer2.ui.R.id.exo_position);
        mDuration = controls.findViewById(com.google.android.exoplayer2.ui.R.id.exo_duration);
        mSeparator = separator;
        if (mDuration != null) {
            mDuration.setOnClickListener(v -> {
                long edge = mSource.edgeMs();
                if (mSource.isLive() && edge > 0) {
                    mSource.seekTo(Math.max(0, edge - EDGE_BUFFER_MS));
                }
            });
        }
    }

    static void attach(PlayerControlView controls, Source source) {
        if (controls == null) {
            return;
        }
        LiveBar bar = new LiveBar(controls, source, com.google.android.exoplayer2.ui.R.id.exo_progress,
                controls.findViewById(R.id.playback_duration_sep));
        controls.setProgressUpdateListener(bar);
    }

    @Override
    public void onProgressUpdate(long position, long bufferedPosition) {
        boolean live = mSource.isLive();
        long edge = live ? mSource.edgeMs() : -1;
        if (!live || edge <= 0) {
            showLive(false);
            return;
        }
        showLive(true);

        // Se llama justo después de que PlayerControlView puso la ventana cruda: aquí se corrige
        long pos = Math.min(position, edge);
        if (mBar != null) {
            mBar.setDuration(edge);
            mBar.setPosition(pos);
            mBar.setBufferedPosition(Math.min(bufferedPosition, edge));
        }
        boolean atEdge = edge - pos <= EDGE_MARGIN_MS;
        // A la izquierda, cuánto vas atrasado (-0:45); nada si estás al día
        if (mPosition != null) {
            int vis = atEdge ? View.GONE : View.VISIBLE;
            if (mPosition.getVisibility() != vis) {
                mPosition.setVisibility(vis);
            }
            if (!atEdge) {
                mPosition.setText("-" + formatBehind(edge - pos));
            }
        }
        if (atEdge != mAtEdge || mDuration.getCurrentTextColor() != (atEdge ? RED : GRAY)) {
            mAtEdge = atEdge;
            mDuration.setTextColor(atEdge ? RED : GRAY);
        }
        // Se vuelve a poner porque PlayerControlView reescribe la duración cuando cambia la línea de tiempo
        if (!mLiveText.contentEquals(mDuration.getText())) {
            mDuration.setText(mLiveText);
        }
    }

    private void showLive(boolean live) {
        if (live == mLiveShown || mDuration == null) {
            return;
        }
        mLiveShown = live;
        mDuration.setClickable(live);
        // Separa «● EN VIVO» del tiempo; en video normal vuelve sin margen
        int gap = live ? Math.round(10 * mDuration.getResources().getDisplayMetrics().density) : 0;
        mDuration.setPaddingRelative(gap, 0, 0, 0);
        if (mSeparator != null) {
            mSeparator.setVisibility(live ? View.INVISIBLE : View.VISIBLE);
        }
        if (live) {
            mDuration.setText(mLiveText);
        } else {
            if (mPosition != null) {
                mPosition.setVisibility(View.VISIBLE);
            }
            // Video normal: PlayerControlView vuelve a poner la duración en la siguiente actualización
            mDuration.setTextColor(0xFFCCCCCC);
        }
    }

    private static String formatBehind(long ms) {
        long s = ms / 1000;
        long h = s / 3600, m = (s / 60) % 60, sec = s % 60;
        return h > 0 ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", h, m, sec)
                : String.format(java.util.Locale.ROOT, "%d:%02d", m, sec);
    }

    // ---- Borde vivo ----

    /**
     * Borde vivo del player. Ventana dinámica (DASH/HLS): su posición por defecto. Línea de tiempo estática (SABR, con
     * duración falsa): el borde que calcula el controlador. Último recurso: lo ya descargado.
     */
    static long edgeMs(Player player, long controllerEdgeMs) {
        long edge = -1;
        Timeline timeline = player.getCurrentTimeline();
        if (!timeline.isEmpty()) {
            Timeline.Window window = timeline.getWindow(player.getCurrentWindowIndex(), new Timeline.Window());
            if (window.isDynamic && window.defaultPositionUs != C.TIME_UNSET) {
                edge = C.usToMs(window.defaultPositionUs);
            }
        }
        if (edge <= 0) {
            edge = controllerEdgeMs;
        }
        if (edge <= 0) {
            edge = player.getBufferedPosition();
        }
        Log.d(TAG, "borde=" + edge + " pos=" + player.getCurrentPosition() + " dur=" + player.getDuration()
                + " buf=" + player.getBufferedPosition() + " ctrl=" + controllerEdgeMs);
        return edge;
    }
}
