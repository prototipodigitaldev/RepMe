package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.palette.graphics.Palette;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.RequestBuilder;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.ui.PlayerControlView;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerConstants;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerUI;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Pantalla del modo Canción (solo audio con carátula), estilo app de música; en horizontal se acomoda a lo ancho.
 * Se infla la primera vez que se necesita y vive encima de la pantalla normal del reproductor, que sigue detrás
 * con el renderer de video apagado. Nada se actualiza por cuadro: la barra de tiempo es un PlayerControlView
 * (se actualiza solo mientras tiene player) y el color de fondo se calcula una vez por carátula en segundo plano.
 */
final class SongController {
    interface Host {
        void onBack();

        /** Segmento del selector: true = Canción (carátula), false = Video. */
        void onModeSelected(boolean audio);

        /** Mueve la PlayerView al hueco del video (null: la devuelve a su sitio de siempre) sin recrear el player. */
        void moveVideoTo(@Nullable ViewGroup slot);

        /** Pulsó me gusta / no me gusta: R.id.action_thumbs_up o action_thumbs_down. */
        void onThumb(int buttonId);

        void onPrevious();

        void onNext();

        /** Tocó el ícono de la lista que se está bajando. */
        void onOpenDownloads();

        /** Video elegido en la hoja: sigue el mismo camino que los recomendados de la lista normal. */
        void onVideoClicked(Video video);

        /** Menú del video de la hoja (el mismo de las sugerencias de la lista normal). */
        void onVideoLongClicked(Video video);

        /** Soltó una fila de la cola del usuario: la cola completa en el nuevo orden. */
        void onQueueReordered(List<Video> newOrder);

        /** Con lista: soltó una fila; todo lo que sigue a la actual (cola y resto) en el nuevo orden. */
        void onNextReordered(List<Video> newNext);

        /** Deslizó una fila fuera de «Siguientes» (solo esta sesión): fromQueue = era de la cola del usuario. */
        void onRemoveFromNext(Video video, boolean fromQueue);

        /** Lista de la pestaña «Siguientes». */
        Sheet getNextSongs();

        int getButtonState(int buttonId);

        @Nullable Video getVideo();

        /** Borde vivo para la barra de tiempo cuando el video es en vivo. */
        LiveBar.Source getLiveSource();

        @Nullable String getTitle();

        @Nullable String getCoverUrl();

        @Nullable String getCoverFallbackUrl();
    }

    /**
     * Contenido de la hoja: filas en orden; current = fila de la canción en curso (-1 si no se ve);
     * queueStart/queueCount = filas de la cola del usuario intercaladas tras la actual (no cuentan en la numeración).
     */
    static final class Sheet {
        final List<Video> items;
        final int current;
        final int queueStart;
        final int queueCount;
        /** Primera fila del resto de la lista (tras la cola) si se puede reordenar; -1 si no (radio/mix). */
        final int tailStart;

        Sheet(List<Video> items, int current, int queueStart, int queueCount, int tailStart) {
            this.items = items;
            this.current = current;
            this.queueStart = queueStart;
            this.queueCount = queueCount;
            this.tailStart = tailStart;
        }
    }

    private static final int TOP_FALLBACK = 0xFF2A2A2A;
    private static final int BOTTOM_FALLBACK = 0xFF121212;
    private static final int ACTIVE = 0xFFFFFFFF;
    private static final int INACTIVE = 0x80FFFFFF;

    private final Activity mActivity;
    // Raíz del reproductor (la capa va encima de su contenido)
    private final ViewGroup mParent;
    private final Host mHost;

    private View mRoot;
    private Player mPlayer;
    private TextView mModeMusic;
    private TextView mModeVideo;
    // Ícono de la lista que se está bajando, con su aro de avance
    private View mDownload;
    private ProgressBar mDownloadRing;
    private final Runnable mQueueChanged = this::updateDownload;
    private ImageView mCover;
    private ViewGroup mVideoSlot;
    // Video cuya carátula está cargada: la pantalla sigue viva entre videos de la misma sesión de Música
    private String mCoverVideoId;
    private TextView mTitle;
    private TextView mArtist;
    private ImageButton mLike;
    private ImageButton mDislike;
    private ImageButton mShuffle;
    private ImageButton mRepeat;
    private PlayerControlView mControls;
    private TextView mTabNext;
    private View mSheet;
    // Acomodo actual de la pantalla (el XML es el vertical)
    private boolean mLandscape;
    // Separación sobre «Siguientes» tal como se infló (vertical): se guarda en px porque la densidad puede cambiar después
    private int mTabGap;
    private TextView mSheetTitle;
    private TextView mSheetEmpty;
    private RecyclerView mSheetList;
    private final SheetAdapter mSheetAdapter = new SheetAdapter();
    private ItemTouchHelper mTouchHelper;
    // Hoja de «Siguientes» abierta
    private boolean mSheetOpen;
    // Invalida el resultado de Palette de una carátula anterior
    private int mCoverToken;

    SongController(Activity activity, ViewGroup parent, Host host) {
        mActivity = activity;
        mParent = parent;
        mHost = host;
    }

    // ---- Ciclo ----

    /** Pinta el selector «Canción | Video»: el segmento activo claro con texto oscuro. Lo usan la píldora del reproductor y la de esta pantalla. */
    static void paintModeSwitch(TextView music, TextView video, boolean songMode) {
        music.setBackgroundResource(songMode ? R.drawable.bg_mode_segment : 0);
        video.setBackgroundResource(songMode ? 0 : R.drawable.bg_mode_segment);
        music.setTextColor(songMode ? 0xFF0F0F0F : 0xFFFFFFFF);
        video.setTextColor(songMode ? 0xFFFFFFFF : 0xFF0F0F0F);
    }

    boolean isShown() {
        return mRoot != null && mRoot.getVisibility() == View.VISIBLE;
    }

    /** audio = modo Canción (carátula); si no, modo Video (el video ocupa el lugar de la carátula). */
    void show(Player player, boolean audio) {
        ensureInflated();
        // Girar no recrea la Activity: se reacomoda la misma vista, sin reinflar
        if (mLandscape != isLandscape()) {
            applyOrientation();
        }
        mPlayer = player;

        if (!isShown()) {
            mRoot.setVisibility(View.VISIBLE);
            applyBackground(TOP_FALLBACK, BOTTOM_FALLBACK);
        }

        // El color y la carátula se calculan una vez por video, en cualquiera de los dos modos
        Video video = mHost.getVideo();
        String id = video != null ? video.videoId : null;
        if (id == null || !id.equals(mCoverVideoId)) {
            mCoverVideoId = id;
            applyBackground(TOP_FALLBACK, BOTTOM_FALLBACK);
            loadCover();
        }

        mHost.moveVideoTo(mVideoSlot);
        mCover.setVisibility(audio ? View.VISIBLE : View.GONE);
        mVideoSlot.setVisibility(audio ? View.GONE : View.VISIBLE);
        paintModeSwitch(mModeMusic, mModeVideo, audio);

        mControls.setPlayer(player);
        mControls.show();
        updateInfo();
        updateThumbs();
        updatePlaybackModes();
        SongQueue.addListener(mQueueChanged);
        updateDownload();
    }

    /** Solo con una lista en curso (también en pausa). Cambia con los avisos de SongQueue, sin sondeo. */
    private void updateDownload() {
        if (!isShown()) {
            return;
        }
        SongQueue.Status status = SongQueue.status(mActivity);
        mDownload.setVisibility(status != null ? View.VISIBLE : View.GONE);
        if (status == null) {
            return;
        }
        int percent = status.preparing ? 0 : status.percent();
        mDownloadRing.setProgress(percent);
        mDownload.setContentDescription(status.preparing ? mActivity.getString(R.string.mobile_queue_preparing)
                : mActivity.getString(R.string.mobile_queue_ring, percent));
    }

    /** La vista del reproductor se destruye: SongQueue es estático y no debe retener la Activity. */
    void release() {
        SongQueue.removeListener(mQueueChanged);
    }

    /** Suelta el player (se está liberando): sin player el controlador deja de actualizar la barra. */
    void detachPlayer() {
        release(); // show() lo vuelve a poner
        mPlayer = null;
        if (mControls != null) {
            mControls.setPlayer(null);
        }
    }

    void hide() {
        if (!isShown()) {
            return;
        }

        release();
        closeSheet();
        morphClear();
        mPlayer = null;
        mControls.setPlayer(null);
        mCoverToken++;
        mCoverVideoId = null;
        Glide.with(mCover).clear(mCover);
        mHost.moveVideoTo(null);
        mRoot.setVisibility(View.GONE);
    }

    /**
     * Borde inferior (coordenadas de pantalla) de la zona desde la que se puede arrastrar el reproductor hacia abajo:
     * cabecera + carátula. -1 si la pantalla no está visible; con la hoja Siguientes abierta, solo la parte que ella no tapa.
     */
    int dragZoneBottom() {
        if (!isShown()) {
            return -1;
        }
        View box = mRoot.findViewById(R.id.song_cover_box);
        int[] loc = new int[2];
        box.getLocationOnScreen(loc);
        int bottom = loc[1] + box.getHeight();
        if (mSheetOpen) {
            // Con la hoja abierta solo vale la parte que ella no tapa (su lista necesita sus toques)
            mSheet.getLocationOnScreen(loc);
            bottom = Math.min(bottom, loc[1]);
        }
        return bottom;
    }

    /** Cierra la hoja sin más (el reproductor ya se escondió detrás de la barrita). */
    void closeSheetNow() {
        closeSheet();
    }

    /** Abre la hoja Siguientes si la pantalla Canción está visible (viene de «Ir a Siguientes»). */
    void openQueue() {
        if (isShown() && !mSheetOpen) {
            openSheet();
        }
    }

    /** Atrás con la hoja abierta solo la cierra. */
    boolean handleBack() {
        if (isShown() && mSheetOpen) {
            closeSheet();
            return true;
        }
        return false;
    }

    // ---- Datos ----

    void updateInfo() {
        if (!isShown()) {
            return;
        }

        Video video = mHost.getVideo();
        String title = video != null ? video.getTitle() : null;
        CharSequence shown;
        if (TextUtils.isEmpty(title) || "null".equals(title)) {
            shown = mHost.getTitle(); // respaldo sin quitar nada
        } else {
            shown = SongRow.songTitleFull(mTitle.getContext(), video); // como el mini: el título del video trae la marca « · Video»
        }
        mTitle.setText(shown);
        String artist = video != null ? SongRow.songSubtitle(video) : null; // solo el artista
        mArtist.setText(TextUtils.isEmpty(artist) || "null".equals(artist) ? null : artist);
    }

    void updateThumbs() {
        if (!isShown()) {
            return;
        }

        boolean like = mHost.getButtonState(R.id.action_thumbs_up) == PlayerUI.BUTTON_ON;
        boolean dislike = mHost.getButtonState(R.id.action_thumbs_down) == PlayerUI.BUTTON_ON;
        mLike.setImageResource(like ? R.drawable.ic_thumb_up : R.drawable.ic_thumb_up_outline);
        mDislike.setImageResource(dislike ? R.drawable.ic_thumb_up : R.drawable.ic_thumb_up_outline);
    }

    /**
     * Aleatorio = PLAYBACK_MODE_SHUFFLE. Repetir cicla sin repetir (LIST: sigue la lista y para al final)
     * → repetir lista (ALL: sigue indefinidamente) → repetir una (ONE).
     */
    private void updatePlaybackModes() {
        int mode = PlayerData.instance(mActivity).getPlaybackMode();
        boolean shuffle = mode == PlayerConstants.PLAYBACK_MODE_SHUFFLE;
        boolean repeat = mode == PlayerConstants.PLAYBACK_MODE_ALL || mode == PlayerConstants.PLAYBACK_MODE_ONE;
        mShuffle.setColorFilter(shuffle ? ACTIVE : INACTIVE);
        mShuffle.setBackgroundResource(shuffle ? R.drawable.bg_toggle_active : 0);
        mRepeat.setImageResource(mode == PlayerConstants.PLAYBACK_MODE_ONE ? R.drawable.ic_repeat_one : R.drawable.ic_repeat);
        mRepeat.setColorFilter(repeat ? ACTIVE : INACTIVE);
        mRepeat.setBackgroundResource(repeat ? R.drawable.bg_toggle_active : 0);
    }

    private void onShuffleClicked() {
        PlayerData data = PlayerData.instance(mActivity);
        data.setPlaybackMode(data.getPlaybackMode() == PlayerConstants.PLAYBACK_MODE_SHUFFLE
                ? PlayerConstants.PLAYBACK_MODE_ALL : PlayerConstants.PLAYBACK_MODE_SHUFFLE);
        updatePlaybackModes();
    }

    private void onRepeatClicked() {
        PlayerData data = PlayerData.instance(mActivity);
        int mode = data.getPlaybackMode();
        int next;
        if (mode == PlayerConstants.PLAYBACK_MODE_ALL) {
            next = PlayerConstants.PLAYBACK_MODE_ONE;
        } else if (mode == PlayerConstants.PLAYBACK_MODE_ONE) {
            next = PlayerConstants.PLAYBACK_MODE_LIST;
        } else {
            next = PlayerConstants.PLAYBACK_MODE_ALL;
        }
        data.setPlaybackMode(next);
        updatePlaybackModes();
    }

    // ---- Carátula y color ----

    private void loadCover() {
        String url = mHost.getCoverUrl();
        String fallback = mHost.getCoverFallbackUrl();
        if (url == null) {
            url = fallback;
        }
        if (url == null) {
            return;
        }

        final int token = ++mCoverToken;
        RequestListener<Bitmap> listener = new RequestListener<Bitmap>() {
            @Override
            public boolean onLoadFailed(@Nullable GlideException e, Object model, Target<Bitmap> target, boolean isFirstResource) {
                return false;
            }

            @Override
            public boolean onResourceReady(Bitmap resource, Object model, Target<Bitmap> target, DataSource dataSource, boolean isFirstResource) {
                // Copia pequeña: Palette trabaja en segundo plano y Glide puede reciclar el bitmap original
                Bitmap small = Bitmap.createScaledBitmap(resource, 48, 48, true);
                Palette.from(small).generate(palette -> {
                    if (token == mCoverToken && palette != null && isShown()) {
                        applyPalette(palette);
                    }
                });
                return false;
            }
        };

        RequestBuilder<Bitmap> request = Glide.with(mCover).asBitmap().load(url).listener(listener);
        if (fallback != null && !fallback.equals(url)) {
            request = request.error(Glide.with(mCover).asBitmap().load(fallback).listener(listener));
        }
        // override: la vista puede estar oculta (modo Video) y sin tamaño, y aun así hace falta el bitmap para el color
        request.diskCacheStrategy(DiskCacheStrategy.ALL).override(512, 512).centerCrop().into(mCover);
    }

    /** Color vibrante/dominante oscurecido para que el texto blanco se lea; abajo, aún más oscuro. */
    private void applyPalette(Palette palette) {
        int[] colors = paletteColors(palette);
        if (colors != null) {
            applyBackground(colors[0], colors[1]);
        }
    }

    /** Los colores de arriba y abajo del degradado; null si la carátula no da color. */
    @Nullable
    static int[] paletteColors(Palette palette) {
        Palette.Swatch swatch = palette.getDarkVibrantSwatch();
        if (swatch == null) swatch = palette.getVibrantSwatch();
        if (swatch == null) swatch = palette.getDominantSwatch();
        if (swatch == null) swatch = palette.getMutedSwatch();
        if (swatch == null) {
            return null;
        }

        float[] hsv = new float[3];
        Color.colorToHSV(swatch.getRgb(), hsv);
        hsv[1] = Math.min(hsv[1], 0.8f);
        hsv[2] = Math.min(hsv[2], 0.40f);
        int top = Color.HSVToColor(hsv);
        hsv[2] = hsv[2] * 0.4f;
        return new int[]{top, Color.HSVToColor(hsv)};
    }

    private void applyBackground(int top, int bottom) {
        mRoot.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom}));
        // La barrita lleva el mismo color: arriba igual y, abajo, el del degradado a 96dp del borde (el alto de la barrita)
        float density = mActivity.getResources().getDisplayMetrics().density;
        int height = mParent.getHeight() > 0 ? mParent.getHeight() : mActivity.getResources().getDisplayMetrics().heightPixels;
        MiniPlayerView.setColors(top, ColorUtils.blendARGB(top, bottom, Math.min(1f, 96 * density / height)));
    }


    // ---- Morph con la barrita (solo Música en modo Canción) ----
    // Una sola medida al empezar el gesto y, por cuadro, solo transformaciones (translation, scale, alpha) calculadas
    // con arrays ya creados: ni LayoutParams ni requestLayout ni objetos nuevos. Fotogramas clave por avance m
    // (1 = reproductor completo, 0 = barrita): 1, 0.5, 0.4, 0; entre ellos, smoothstep.

    private static final float M1 = 0.5f;
    private static final float M2 = 0.4f;

    /** Una pieza animada: sus 4 fotogramas por canal (tx, ty, escala, alpha) respecto a donde la dejó el diseño. */
    private static final class Piece {
        final View view;
        final float[] tx = new float[4];
        final float[] ty = new float[4];
        final float[] sc = new float[4];
        final float[] al = new float[4];
        // Borde derecho (coordenadas del panel) donde se recorta el texto, por fotograma
        final float[] clipR = new float[4];
        // Fija a la barra inferior: a la translationY se le resta la del panel
        boolean anchored;
        // Escala con pivote en la esquina superior izquierda (se restablece al centro al terminar)
        boolean scaled;
        boolean centerPivot;
        boolean clips;
        boolean clipSet;
        int clipLast;
        // Ventana extra del alpha: 0 con m <= aLo, 1 con m >= aHi (por defecto siempre 1)
        float aLo = -2f;
        float aHi = -1f;
        float restAlpha = 1f;
        float x0;
        float y0;
        int w;
        int h;

        Piece(View view) {
            this.view = view;
        }

        void key(int i, float tx, float ty, float sc, float al) {
            this.tx[i] = tx;
            this.ty[i] = ty;
            this.sc[i] = sc;
            this.al[i] = al;
        }
    }

    private final Piece[] mPieces = new Piece[17];
    private int mPieceCount;
    private Piece mHeader, mCoverP, mTitleP, mArtistP, mLikeP, mDislikeP, mBarP, mTimesP, mRowP, mShuffleP, mRepeatP,
            mCircleP, mTabP, mHandleP, mToggleP, mCloseP, mSheetP;
    private ImageView mMiniToggleView;
    private final float[] mMini = new float[21];
    private final int[] mLoc = new int[2];
    private final Rect mClip = new Rect();
    private boolean mMorphOn;
    private float mRadius;
    private float mRadiusMax;
    private ViewOutlineProvider mOutline;
    private float mSegS;
    private static final float[] SIDE_M = {0f, 0.4f, 0.5f, 1f};
    private final float[] mSide = new float[4];
    private final float[] mSlope = new float[4];
    private float mSide0 = 1f;
    // Ascendientes de las piezas con clipChildren apagado durante el morph (las piezas salen de su contenedor)
    private final List<ViewGroup> mUnclipped = new ArrayList<>();
    // Idem con clipToPadding: la fila del título tiene padding y recortaba al texto cuando subía por encima de ella
    private final List<ViewGroup> mUnpadded = new ArrayList<>();
    private int mSegI;

    private Piece piece(View v, float restAlpha) {
        Piece p = new Piece(v);
        p.restAlpha = restAlpha;
        mPieces[mPieceCount++] = p;
        return p;
    }

    private void setupMorphPieces() {
        View controls = mControls;
        mHeader = piece(mRoot.findViewById(R.id.song_header), 1f);
        mCoverP = piece(mCover, 1f);
        mTitleP = piece(mTitle, 1f);
        mArtistP = piece(mArtist, 1f);
        mLikeP = piece(mLike, 1f);
        mDislikeP = piece(mDislike, 1f);
        mBarP = piece(controls.findViewById(com.google.android.exoplayer2.ui.R.id.exo_progress), 1f);
        mTimesP = piece(controls.findViewById(R.id.song_times), 1f);
        mRowP = piece(controls.findViewById(R.id.song_buttons), 1f);
        mShuffleP = piece(mShuffle, 1f);
        mRepeatP = piece(mRepeat, 1f);
        mCircleP = piece(controls.findViewById(R.id.song_play_circle), 1f);
        mTabP = piece(mRoot.findViewById(R.id.song_tab_bar), 1f);
        mHandleP = piece(mRoot.findViewById(R.id.song_handle), 0f);
        mMiniToggleView = mRoot.findViewById(R.id.song_mini_toggle);
        mToggleP = piece(mMiniToggleView, 0f);
        mCloseP = piece(mRoot.findViewById(R.id.song_mini_close), 0f);
        mSheetP = piece(mRoot.findViewById(R.id.song_sheet), 1f);

        mCoverP.scaled = mTitleP.scaled = mArtistP.scaled = true;
        mCircleP.centerPivot = true;
        mTitleP.clips = mArtistP.clips = true;
        mBarP.anchored = mTimesP.anchored = mRowP.anchored = true;

        mOutline = new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                // Solo las esquinas de arriba: el borde inferior se extiende un radio para que las de abajo queden fuera
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight() + (int) Math.ceil(mRadius), mRadius);
            }
        };
    }

    private void measure(Piece p, int contentLeft, int contentTop0) {
        p.view.getLocationOnScreen(mLoc);
        p.x0 = mLoc[0] - contentLeft;
        p.y0 = mLoc[1] - contentTop0;
        p.w = p.view.getWidth();
        p.h = p.view.getHeight();
    }

    /** Posición del texto (borde izquierdo del texto, no de la vista, que está centrada por gravity) en el fotograma i. */
    private static void textKey(Piece p, TextView tv, int i, float textLeft, float top, float scale, float clipRight) {
        float lineLeft = lineLeft(tv);
        float own = (tv.getTotalPaddingLeft() + lineLeft) * scale;
        p.key(i, textLeft - p.x0 - own, top - p.y0, scale, 1f);
        p.clipR[i] = clipRight;
    }

    /**
     * Prepara el morph: mide todo una sola vez y deja los fotogramas listos. Devuelve false si no se puede (video, hoja
     * abierta o la pantalla no está lista): queda la salida con fundido.
     *
     * @param contentLeft/contentTop0 esquina del reproductor en pantalla con translationY = 0
     * @param barTop borde superior de la barra inferior en pantalla (donde se recorta)
     */
    boolean morphPrepare(MiniPlayerView mini, int contentLeft, int contentTop0, int barTop) {
        morphClear(); // transformaciones en identidad antes de medir
        // A lo ancho no hay morph (sus fotogramas son del diseño vertical): queda la salida con fundido
        if (!isShown() || mLandscape || mVideoSlot.getVisibility() == View.VISIBLE || mCover.getWidth() <= 0
                || mTitle.getHeight() <= 0 || mParent.getWidth() <= 0) {
            return false;
        }
        mini.measureParts(mMini);
        final float[] mp = mMini;
        final float miniTop = mp[20];
        final float d = mActivity.getResources().getDisplayMetrics().density;
        final float w = mParent.getWidth();
        final float bp = barTop - contentTop0; // borde superior de la barra inferior, en coordenadas del panel
        final float mg = 24 * d;
        final float header = 56 * d;
        final float cs1 = 0.32f * w;
        final float cs2 = 0.25f * w;

        for (int i = 0; i < mPieceCount; i++) {
            measure(mPieces[i], contentLeft, contentTop0);
        }

        // Cabecera: casi invisible a la mitad y ya nada en la manija
        mHeader.key(0, 0, 0, 1, 1);
        mHeader.key(1, 0, 0, 1, 0.25f);
        mHeader.key(2, 0, 0, 1, 0);
        mHeader.key(3, 0, 0, 1, 0);

        // Carátula: grande -> 30 % del ancho -> 17 % -> la de la barrita
        // La escala sale de una sola curva monótona del lado (ver morphTo), no de los fotogramas
        float s0 = Math.min(mCoverP.w, mCoverP.h);
        mSide0 = s0;
        mCoverP.key(0, 0, 0, 1, 1);
        mCoverP.key(1, mg - mCoverP.x0, header - mCoverP.y0, 1, 1);
        mCoverP.key(2, mg - mCoverP.x0, mg - mCoverP.y0, 1, 1);
        mCoverP.key(3, mp[0] - contentLeft - mCoverP.x0, mp[1] - miniTop - mCoverP.y0, 1, 1);
        // Lado por m = 0, 0.4, 0.5, 1; pendientes de Fritsch-Carlson para que no haya quiebres ni rebotes
        mSide[0] = mp[2];
        mSide[1] = cs2;
        mSide[2] = cs1;
        mSide[3] = s0;
        for (int i = 0; i < 4; i++) {
            mSide[i] = i > 0 ? Math.max(mSide[i], mSide[i - 1]) : mSide[i]; // nunca decreciente hacia m=1
        }
        float[] dm = {0.4f, 0.1f, 0.5f};
        float[] sl = new float[3];
        for (int i = 0; i < 3; i++) {
            sl[i] = (mSide[i + 1] - mSide[i]) / dm[i];
        }
        mSlope[0] = sl[0];
        mSlope[3] = sl[2];
        for (int i = 1; i < 3; i++) {
            mSlope[i] = sl[i - 1] * sl[i] <= 0f ? 0f : 2f * sl[i - 1] * sl[i] / (sl[i - 1] + sl[i]);
        }

        // Título y artista: a la derecha de la carátula, centrados con ella; al final, sobre los de la barrita
        float th = mTitleP.h;
        float ah = mArtistP.h;
        float gap = 2 * d;
        float ts1 = 1f, as1 = 1f;
        float ts2 = 0.95f, as2 = 1.03f;
        float ts3 = 18f / 20f, as3 = 15f / (mArtist.getTextSize() / d); // sp de la barrita / sp del panel (el del artista sale de dimens)
        float rMini = mp[6] - contentLeft;
        float rMiniA = mp[10] - contentLeft;
        float none = 1e6f;
        float block1 = th * ts1 + gap + ah * as1;
        float top1 = header + (cs1 - block1) / 2f;
        textKey(mTitleP, mTitle, 0, mTitleP.x0 + mTitle.getTotalPaddingLeft() + lineLeft(mTitle), mTitleP.y0, 1f, none);
        textKey(mTitleP, mTitle, 1, mg + cs1 + 16 * d, top1, ts1, w - mg);
        float block2 = th * ts2 + gap + ah * as2;
        float top2 = mg + (cs2 - block2) / 2f;
        textKey(mTitleP, mTitle, 2, mg + cs2 + 12 * d, top2, ts2, rMini);
        textKey(mTitleP, mTitle, 3, mp[4] - contentLeft, mp[5] - miniTop, ts3, rMini);

        textKey(mArtistP, mArtist, 0, mArtistP.x0 + mArtist.getTotalPaddingLeft() + lineLeft(mArtist), mArtistP.y0, 1f, none);
        textKey(mArtistP, mArtist, 1, mg + cs1 + 16 * d, top1 + th * ts1 + gap, as1, w - mg);
        textKey(mArtistP, mArtist, 2, mg + cs2 + 12 * d, top2 + th * ts2 + gap, as2, rMiniA);
        textKey(mArtistP, mArtist, 3, mp[8] - contentLeft, mp[9] - miniTop, as3, rMiniA);

        // Me gusta / no me gusta: se desvanecen enseguida
        for (Piece p : new Piece[]{mLikeP, mDislikeP}) {
            p.key(0, 0, 0, 1, 1);
            p.key(1, 0, 0, 1, 1);
            p.key(2, 0, 0, 1, 1);
            p.key(3, 0, 0, 1, 1);
            p.aLo = 0.7f;
            p.aHi = 1f;
        }

        // Controles: pegados a la barra inferior (su base 8dp encima) y desvaneciéndose antes de llegar a la fila de la carátula
        float rowBottom = mRowP.y0 + mRowP.h;
        float c1 = bp - 8 * d - rowBottom;
        float[] barAlpha = {1f, 0.65f, 0.4f, 0f};
        float[] rowAlpha = {1f, 0.65f, 0.4f, 0f};
        for (int i = 0; i < 4; i++) {
            float c = i == 0 ? 0f : c1;
            mBarP.key(i, 0, c, 1, barAlpha[i]);
            mTimesP.key(i, 0, c, 1, barAlpha[i]);
            mRowP.key(i, 0, c, 1, rowAlpha[i]);
        }
        mBarP.aLo = mTimesP.aLo = mRowP.aLo = 0.25f;
        mBarP.aHi = mTimesP.aHi = mRowP.aHi = 0.4f;
        float[] sideAlpha = {1f, 1f, 0f, 0f};
        float[] circle = {1f, 1f, 0.7f, 0.7f};
        for (int i = 0; i < 4; i++) {
            mShuffleP.key(i, 0, 0, 1, sideAlpha[i]);
            mRepeatP.key(i, 0, 0, 1, sideAlpha[i]);
            mCircleP.key(i, 0, 0, circle[i], 1);
        }

        // «Siguientes»: fuera entre m=1 y 0.8
        for (int i = 0; i < 4; i++) {
            mTabP.key(i, 0, 0, 1, 1);
        }
        mTabP.aLo = 0.8f;
        mTabP.aHi = 1f;

        // Hoja «Siguientes» (si está abierta): se desvanece junto a la pestaña, entre m=1 y 0.8
        for (int i = 0; i < 4; i++) {
            mSheetP.key(i, 0, 0, 1, 1);
        }
        mSheetP.aLo = 0.8f;
        mSheetP.aHi = 1f;

        // Manija: aparece a m=0.4 y se va al llegar a la barrita
        mHandleP.key(0, 0, 0, 1, 0);
        mHandleP.key(1, 0, 0, 1, 0);
        mHandleP.key(2, 0, 0, 1, 1);
        mHandleP.key(3, 0, 0, 1, 0);

        // Pausa y cerrar: a la derecha de la fila de la carátula (a m=0.4) y de ahí a su lugar en la barrita
        float rowCenter = mg + cs2 / 2f;
        keyButton(mToggleP, rowCenter, mp, 12, contentLeft, miniTop);
        keyButton(mCloseP, rowCenter, mp, 16, contentLeft, miniTop);

        // Icono de pausa/play según el estado real del player
        boolean playing = mPlayer != null && mPlayer.getPlayWhenReady()
                && (mPlayer.getPlaybackState() == Player.STATE_READY || mPlayer.getPlaybackState() == Player.STATE_BUFFERING);
        mMiniToggleView.setImageResource(playing ? R.drawable.ic_mini_pause : R.drawable.ic_mini_play);

        // Las piezas salen de su contenedor (carátula de su caja, textos de su fila...): si el padre recorta a sus hijos,
        // se ven cortadas o desaparecen. Se apaga el recorte en toda la cadena hasta el panel.
        for (int i = 0; i < mPieceCount; i++) {
            ViewGroup g = (ViewGroup) mPieces[i].view.getParent();
            while (g != null && g != mParent) {
                if (g.getClipChildren() && !mUnclipped.contains(g)) {
                    g.setClipChildren(false);
                    mUnclipped.add(g);
                }
                if (g.getClipToPadding() && !mUnpadded.contains(g)) {
                    g.setClipToPadding(false);
                    mUnpadded.add(g);
                }
                g = g.getParent() instanceof ViewGroup ? (ViewGroup) g.getParent() : null;
            }
        }
        mRadiusMax = 16 * d;
        mRadius = 0f;
        mParent.setOutlineProvider(mOutline);
        mParent.setClipToOutline(true);
        for (int i = 0; i < mPieceCount; i++) {
            Piece p = mPieces[i];
            if (p.scaled) {
                p.view.setPivotX(0f);
                p.view.setPivotY(0f);
            }
        }
        mMorphOn = true;
        return true;
    }

    /**
     * Desplazamiento real del texto (centrado por gravity) dentro del área de contenido de la vista. No se usa
     * Layout.getLineLeft: con singleLine+ellipsize el layout mide 1<<20 de ancho y devuelve ~524288, lo que mandaba el
     * título y el artista a -500000px (fuera de pantalla) en el morph.
     */
    private static float lineLeft(TextView tv) {
        if (tv.getLayout() == null || tv.getLayout().getLineCount() == 0) {
            return 0f;
        }
        float avail = tv.getWidth() - tv.getTotalPaddingLeft() - tv.getTotalPaddingRight();
        return Math.max(0f, (avail - tv.getLayout().getLineWidth(0)) / 2f);
    }

    private void keyButton(Piece p, float rowCenter, float[] mp, int at, int contentLeft, float miniTop) {
        float tx = mp[at] - contentLeft - p.x0;
        float ty = rowCenter - p.h / 2f - p.y0;
        for (int i = 0; i < 3; i++) {
            p.key(i, tx, ty, 1, i == 2 ? 1f : 0f);
        }
        p.key(3, tx, mp[at + 1] - miniTop - p.y0, 1, 1f);
    }

    /** Pone todo según el avance m (1 = completo, 0 = barrita) con el panel en translationY = y. Sin asignaciones. */
    void morphTo(float m, float y) {
        if (!mMorphOn) {
            return;
        }
        m = Math.max(0f, Math.min(1f, m));
        float t;
        if (m >= M1) {
            mSegI = 0;
            t = (1f - m) / (1f - M1);
        } else if (m >= M2) {
            mSegI = 1;
            t = (M1 - m) / (M1 - M2);
        } else {
            mSegI = 2;
            t = (M2 - m) / M2;
        }
        mSegS = t * t * (3f - 2f * t);

        // Lado de la carátula: Hermite monótono por m (una sola curva, siempre decreciente al bajar)
        int si = m >= 0.5f ? 2 : m >= 0.4f ? 1 : 0;
        float hs = SIDE_M[si + 1] - SIDE_M[si];
        float u = (m - SIDE_M[si]) / hs;
        float u2 = u * u;
        float u3 = u2 * u;
        float side = (2 * u3 - 3 * u2 + 1) * mSide[si] + (u3 - 2 * u2 + u) * hs * mSlope[si]
                + (-2 * u3 + 3 * u2) * mSide[si + 1] + (u3 - u2) * hs * mSlope[si + 1];

        for (int i = 0; i < mPieceCount; i++) {
            Piece p = mPieces[i];
            View v = p.view;
            float tx = lerp(p.tx);
            float ty = lerp(p.ty) - (p.anchored ? y : 0f);
            float sc = p == mCoverP ? side / mSide0 : lerp(p.sc);
            float a = lerp(p.al);
            if (m < p.aHi) {
                float k = m <= p.aLo ? 0f : (m - p.aLo) / (p.aHi - p.aLo);
                a *= k * k * (3f - 2f * k);
            }
            v.setAlpha(a);
            v.setTranslationX(tx);
            v.setTranslationY(ty);
            if (p.scaled || p.centerPivot) {
                v.setScaleX(sc);
                v.setScaleY(sc);
            }
            if (p.clips) {
                // Que el texto no pase por debajo de pausa/cerrar: se recorta a la derecha en coordenadas de la vista
                int right = (int) Math.ceil((lerp(p.clipR) - (p.x0 + tx)) / sc);
                if (right >= p.w) {
                    if (p.clipSet) {
                        v.setClipBounds(null);
                        p.clipSet = false;
                    }
                } else if (!p.clipSet || right != p.clipLast) {
                    mClip.set(0, 0, Math.max(0, right), p.h);
                    v.setClipBounds(mClip);
                    p.clipSet = true;
                    p.clipLast = right;
                }
            }
        }

        // Esquinas de arriba: rectas en m=1 y m=0, 16dp en los fotogramas intermedios
        float r0 = mSegI == 0 ? 0f : mRadiusMax;
        float r1 = mSegI == 2 ? 0f : mRadiusMax;
        float r = r0 + (r1 - r0) * mSegS;
        if (Math.abs(r - mRadius) > 0.05f) {
            mRadius = r;
            mParent.invalidateOutline();
        }
    }

    private float lerp(float[] k) {
        return k[mSegI] + (k[mSegI + 1] - k[mSegI]) * mSegS;
    }

    /** Todas las piezas en identidad y alpha de reposo (manija, pausa y cerrar en 0); quita las esquinas. */
    void morphClear() {
        if (!mMorphOn) {
            return;
        }
        mMorphOn = false;
        for (int i = 0; i < mPieceCount; i++) {
            Piece p = mPieces[i];
            View v = p.view;
            v.setAlpha(p.restAlpha);
            v.setTranslationX(0f);
            v.setTranslationY(0f);
            if (p.scaled || p.centerPivot) {
                v.setScaleX(1f);
                v.setScaleY(1f);
            }
            if (p.scaled) {
                v.setPivotX(v.getWidth() / 2f);
                v.setPivotY(v.getHeight() / 2f);
            }
            if (p.clipSet) {
                v.setClipBounds(null);
                p.clipSet = false;
            }
        }
        for (int i = 0; i < mUnclipped.size(); i++) {
            mUnclipped.get(i).setClipChildren(true);
        }
        for (int i = 0; i < mUnpadded.size(); i++) {
            mUnpadded.get(i).setClipToPadding(true);
        }
        mUnpadded.clear();
        mUnclipped.clear();
        mParent.setClipToOutline(false);
        mParent.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
    }

    // ---- Hoja inferior ----

    private void openSheet() {
        if (mSheetOpen) {
            closeSheet();
            return;
        }

        mSheetOpen = true;
        Sheet sheet = mHost.getNextSongs();
        List<Video> items = sheet.items;
        mSheetAdapter.set(sheet);
        mSheetEmpty.setText(R.string.song_queue_empty);
        mSheetEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        mSheetList.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
        // La canción en curso queda arriba; sin lista completa (radio) se empieza por el principio
        ((LinearLayoutManager) mSheetList.getLayoutManager()).scrollToPositionWithOffset(Math.max(sheet.current, 0), 0);
        mSheet.setVisibility(View.VISIBLE);
        paintTabs();
    }

    /** Con la hoja abierta, vuelve a pedir la lista (llegaron canciones); el scroll no se mueve. Solo al llegar una página. */
    void refreshSheet() {
        if (!mSheetOpen) {
            return;
        }
        Sheet sheet = mHost.getNextSongs();
        mSheetAdapter.update(sheet);
        boolean empty = sheet.items.isEmpty();
        mSheetEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        mSheetList.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private void closeSheet() {
        if (!mSheetOpen) {
            return;
        }

        mSheetOpen = false;
        mSheet.animate().cancel();
        mSheet.setTranslationY(0f);
        mSheet.setVisibility(View.GONE);
        mSheetAdapter.set(null); // suelta las imágenes pedidas
        paintTabs();
    }

    private void paintTabs() {
        mTabNext.setTextColor(mSheetOpen ? ACTIVE : 0xB3FFFFFF);
    }

    // ---- Vistas ----

    private void ensureInflated() {
        if (mRoot != null) {
            return;
        }

        mRoot = LayoutInflater.from(mActivity).inflate(R.layout.view_song, mParent, false);
        mParent.addView(mRoot);

        mCover = mRoot.findViewById(R.id.song_cover);
        mVideoSlot = mRoot.findViewById(R.id.song_video_slot);
        mTitle = mRoot.findViewById(R.id.song_title);
        mArtist = mRoot.findViewById(R.id.song_artist);
        mLike = mRoot.findViewById(R.id.song_like);
        mDislike = mRoot.findViewById(R.id.song_dislike);
        mControls = mRoot.findViewById(R.id.song_controls);
        LiveBar.attach(mControls, mHost.getLiveSource());
        mShuffle = mControls.findViewById(R.id.song_shuffle);
        mRepeat = mControls.findViewById(R.id.song_repeat);
        mTabNext = mRoot.findViewById(R.id.song_tab_next);
        setupMorphPieces();
        mSheet = mRoot.findViewById(R.id.song_sheet);
        mSheetTitle = mRoot.findViewById(R.id.song_sheet_title);
        mSheetEmpty = mRoot.findViewById(R.id.song_sheet_empty);
        mSheetList = mRoot.findViewById(R.id.song_sheet_list);
        mSheetTitle.setText(R.string.song_tab_next);

        // Carátula cuadrada con esquinas redondeadas, de ancho = caja - márgenes de 24dp (o el alto si es menor)
        final float density = mActivity.getResources().getDisplayMetrics().density;
        final int margin = (int) (24 * density);
        final float radius = 12 * density;
        mCover.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        mCover.setClipToOutline(true);
        View box = mRoot.findViewById(R.id.song_cover_box);
        box.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int width = Math.max(0, (r - l) - 2 * margin);
            int size = Math.max(0, Math.min(width, (b - t) - margin));
            ViewGroup.LayoutParams lp = mCover.getLayoutParams();
            if (lp.width != size || lp.height != size) {
                lp.width = size;
                lp.height = size;
                mCover.setLayoutParams(lp); // se pide dentro del diseño: se aplica en la pasada siguiente
            }
            // El video va en el mismo lugar, mismo ancho y 16:9 (la PlayerView ajusta la proporción real con bandas negras)
            ViewGroup.MarginLayoutParams vp = (ViewGroup.MarginLayoutParams) mVideoSlot.getLayoutParams();
            int height = Math.min(width * 9 / 16, (b - t) - margin);
            if (vp.width != width || vp.height != height || vp.leftMargin != margin) {
                vp.width = width;
                vp.height = height;
                vp.leftMargin = margin;
                vp.rightMargin = margin;
                mVideoSlot.setLayoutParams(vp);
            }
        });

        mRoot.findViewById(R.id.song_back).setOnClickListener(v -> mHost.onBack());
        mDownload = mRoot.findViewById(R.id.song_download);
        mDownloadRing = mRoot.findViewById(R.id.song_download_ring);
        mDownload.setOnClickListener(v -> mHost.onOpenDownloads());
        mModeMusic = mRoot.findViewById(R.id.mode_music);
        mModeVideo = mRoot.findViewById(R.id.mode_video);
        // El selector se comparte con el reproductor de video (13sp): aquí, en Música, va más grande
        float modeText = mActivity.getResources().getDimension(R.dimen.music_player_mode_text);
        mModeMusic.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, modeText);
        mModeVideo.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, modeText);
        mModeMusic.setOnClickListener(v -> mHost.onModeSelected(true));
        mModeVideo.setOnClickListener(v -> mHost.onModeSelected(false));
        mLike.setOnClickListener(v -> mHost.onThumb(R.id.action_thumbs_up));
        mDislike.setOnClickListener(v -> mHost.onThumb(R.id.action_thumbs_down));
        mShuffle.setOnClickListener(v -> onShuffleClicked());
        mRepeat.setOnClickListener(v -> onRepeatClicked());
        mControls.findViewById(R.id.song_prev).setOnClickListener(v -> mHost.onPrevious());
        mControls.findViewById(R.id.song_next).setOnClickListener(v -> mHost.onNext());
        mTabNext.setOnClickListener(v -> openSheet());
        mRoot.findViewById(R.id.song_sheet_close).setOnClickListener(v -> closeSheet());

        setSheetHeight();
        mTabGap = ((ViewGroup.MarginLayoutParams) mRoot.findViewById(R.id.song_tab_bar).getLayoutParams()).topMargin;

        // Acostado las barras van ocultas y la pantalla usa todo: solo hay que apartarse del recorte de cámara
        ViewCompat.setOnApplyWindowInsetsListener(mRoot, (v, insets) -> {
            if (isLandscape()) {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else {
                v.setPadding(0, 0, 0, 0); // en vertical el relleno de barras ya lo pone MainActivity
            }
            return insets;
        });

        // Cerrar deslizando: desde la cabecera, o desde la lista si está arriba del todo
        SheetDrag drag = new SheetDrag();
        mRoot.findViewById(R.id.song_sheet_header).setOnTouchListener(drag);

        mSheetList.setLayoutManager(new LinearLayoutManager(mActivity));
        mSheetList.setAdapter(mSheetAdapter);
        mTouchHelper = new ItemTouchHelper(mSheetAdapter.mTouchCallback);
        mTouchHelper.attachToRecyclerView(mSheetList);
        // Después del helper: el reordenar con ≡ y el deslizar horizontal tienen prioridad
        mSheetList.addOnItemTouchListener(drag);
    }

    private boolean isLandscape() {
        return mActivity.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    /** Alto de la hoja: fracción de la pantalla (recurso music_queue_height_fraction); cambia al girar. */
    private void setSheetHeight() {
        android.util.TypedValue fraction = new android.util.TypedValue();
        mActivity.getResources().getValue(R.dimen.music_queue_height_fraction, fraction, true);
        ViewGroup.LayoutParams lp = mSheet.getLayoutParams();
        lp.height = (int) (mActivity.getResources().getDisplayMetrics().heightPixels * fraction.getFloat());
        mSheet.setLayoutParams(lp);
    }

    /** Vertical: carátula arriba y el resto debajo. Horizontal: carátula a la izquierda y el resto a la derecha. */
    private void applyOrientation() {
        morphClear();
        mLandscape = isLandscape();

        LinearLayout body = mRoot.findViewById(R.id.song_body);
        body.setOrientation(mLandscape ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        View box = mRoot.findViewById(R.id.song_cover_box);
        box.setLayoutParams(new LinearLayout.LayoutParams(mLandscape ? 0 : ViewGroup.LayoutParams.MATCH_PARENT,
                mLandscape ? ViewGroup.LayoutParams.MATCH_PARENT : 0, 1f));
        LinearLayout column = mRoot.findViewById(R.id.song_column);
        column.setLayoutParams(new LinearLayout.LayoutParams(mLandscape ? 0 : ViewGroup.LayoutParams.MATCH_PARENT,
                mLandscape ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT, mLandscape ? 1f : 0f));
        column.setGravity(mLandscape ? android.view.Gravity.CENTER_VERTICAL : android.view.Gravity.TOP);

        // Acostado falta altura: la separación sobre «Siguientes» se reduce para que quepa todo
        View tabBar = mRoot.findViewById(R.id.song_tab_bar);
        ViewGroup.MarginLayoutParams tp = (ViewGroup.MarginLayoutParams) tabBar.getLayoutParams();
        tp.topMargin = mLandscape ? mTabGap / 6 : mTabGap;
        tabBar.setLayoutParams(tp);

        setSheetHeight();
        if (!mLandscape) {
            mRoot.setPadding(0, 0, 0, 0); // el relleno de horizontal no siempre se recibe de vuelta por insets
        }
        ViewCompat.requestApplyInsets(mRoot);
    }

    /** Arrastre vertical de la hoja para cerrarla; solo trabaja mientras dura el gesto. */
    private final class SheetDrag implements View.OnTouchListener, RecyclerView.OnItemTouchListener {
        private final int mSlop = android.view.ViewConfiguration.get(mActivity).getScaledTouchSlop();
        private float mDownY;
        private boolean mDragging;
        private android.view.VelocityTracker mVelocity;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            return handle(e, true);
        }

        @Override
        public boolean onInterceptTouchEvent(RecyclerView rv, MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                begin(e);
                return false;
            }
            if (e.getActionMasked() == MotionEvent.ACTION_MOVE && !mDragging && mVelocity != null) {
                mVelocity.addMovement(e);
                float dy = e.getRawY() - mDownY;
                if (dy > mSlop && !rv.canScrollVertically(-1)) {
                    mDragging = true;
                    mDownY = e.getRawY(); // sin salto al empezar
                    return true;
                }
            } else if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                recycle();
            }
            return false;
        }

        @Override
        public void onTouchEvent(RecyclerView rv, MotionEvent e) {
            handle(e, false);
        }

        @Override
        public void onRequestDisallowInterceptTouchEvent(boolean disallow) {
        }

        private void begin(MotionEvent e) {
            recycle();
            mVelocity = android.view.VelocityTracker.obtain();
            mVelocity.addMovement(e);
            mDownY = e.getRawY();
            mDragging = false;
        }

        private boolean handle(MotionEvent e, boolean fromHeader) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (!fromHeader) {
                        return true;
                    }
                    begin(e);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (mVelocity == null) {
                        return true;
                    }
                    mVelocity.addMovement(e);
                    float dy = e.getRawY() - mDownY;
                    if (!mDragging && Math.abs(dy) > mSlop) {
                        mDragging = true;
                        mDownY = e.getRawY() - mSheet.getTranslationY();
                        dy = e.getRawY() - mDownY;
                    }
                    if (mDragging) {
                        mSheet.setTranslationY(Math.max(0f, dy)); // hacia arriba no pasa de su sitio
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    float vy = 0f;
                    if (mVelocity != null) {
                        mVelocity.addMovement(e);
                        mVelocity.computeCurrentVelocity(1000);
                        vy = mVelocity.getYVelocity();
                    }
                    boolean was = mDragging;
                    recycle();
                    if (!was) {
                        return true;
                    }
                    boolean close = e.getActionMasked() == MotionEvent.ACTION_UP
                            && (mSheet.getTranslationY() > mSheet.getHeight() * 0.25f || vy > 1500f);
                    if (close) {
                        mSheet.setTranslationY(0f); // limpio para la próxima apertura
                        closeSheet();
                    } else {
                        mSheet.animate().translationY(0f).setDuration(160).start();
                    }
                    return true;
                default:
                    return true;
            }
        }

        private void recycle() {
            mDragging = false;
            if (mVelocity != null) {
                mVelocity.recycle();
                mVelocity = null;
            }
        }
    }

    private final class SheetAdapter extends RecyclerView.Adapter<SongRow.Holder> {
        private final List<Video> mItems = new ArrayList<>();
        private int mCurrent = -1;
        private int mQueueStart;
        private int mQueueCount;
        private int mTailStart = -1;
        // Bloque movido durante el arrastre (1 cola, 2 resto): al soltar se escribe solo ese
        private int mDirtyBlock;

        /**
         * Actualiza con la hoja abierta: si solo se agregaron filas al final (llegó una página) o cambió la fila
         * marcada, notifica solo eso en vez de recargar todo. Cualquier otro cambio recarga entera.
         */
        void update(Sheet sheet) {
            int old = mItems.size();
            boolean append = sheet.items.size() >= old && sheet.queueStart == mQueueStart && sheet.queueCount == mQueueCount && sheet.tailStart == mTailStart;
            for (int i = 0; append && i < old; i++) {
                append = mItems.get(i) == sheet.items.get(i);
            }
            if (!append && insertedInQueue(sheet)) {
                return;
            }
            if (!append) {
                set(sheet);
                return;
            }
            int oldCurrent = mCurrent;
            mCurrent = sheet.current;
            for (int i = old; i < sheet.items.size(); i++) {
                mItems.add(sheet.items.get(i));
            }
            if (sheet.items.size() > old) {
                notifyItemRangeInserted(old, sheet.items.size() - old);
            }
            if (oldCurrent != mCurrent) {
                if (oldCurrent >= 0 && oldCurrent < old) {
                    notifyItemChanged(oldCurrent);
                }
                if (mCurrent >= 0 && mCurrent < old) {
                    notifyItemChanged(mCurrent);
                }
            }
        }

        /**
         * Caso «Agregar a Siguientes» con la hoja abierta: solo crecieron las filas de la cola y todo lo demás sigue igual.
         * Inserta esas filas con animación en vez de recargar todo. false si no encaja (entonces se recarga).
         */
        private boolean insertedInQueue(Sheet sheet) {
            int old = mItems.size();
            int k = sheet.queueCount - mQueueCount;
            int ins = mQueueStart + mQueueCount;
            if (k <= 0 || sheet.queueStart != mQueueStart || sheet.current != mCurrent || mCurrent >= ins
                    || sheet.items.size() != old + k
                    || sheet.tailStart != (mTailStart < 0 ? -1 : mTailStart + k)) {
                return false;
            }
            for (int i = 0; i < ins; i++) {
                if (mItems.get(i) != sheet.items.get(i)) {
                    return false;
                }
            }
            for (int i = ins; i < old; i++) {
                if (mItems.get(i) != sheet.items.get(i + k)) {
                    return false;
                }
            }
            mItems.addAll(ins, sheet.items.subList(ins, ins + k));
            mQueueCount = sheet.queueCount;
            mTailStart = sheet.tailStart;
            // Las filas de abajo solo se desplazan: su «+»/≡ dependen de estar dentro o fuera de la cola, y eso no cambia
            notifyItemRangeInserted(ins, k);
            return true;
        }

        /** null vacía la lista. */
        void set(@Nullable Sheet sheet) {
            mItems.clear();
            if (sheet != null) {
                mItems.addAll(sheet.items);
            }
            mCurrent = sheet == null ? -1 : sheet.current;
            mQueueStart = sheet == null ? 0 : sheet.queueStart;
            mQueueCount = sheet == null ? 0 : sheet.queueCount;
            mTailStart = sheet == null ? -1 : sheet.tailStart;
            notifyDataSetChanged();
        }

        /**
         * Bloque reordenable de la fila (1) o 0 = fija. Con lista, todo lo que sigue a la actual (cola del usuario y resto)
         * es un solo bloque, como lo ve el usuario; sin lista (mix) solo se mueve la cola.
         */
        int block(int position) {
            if (position < 0 || position >= mItems.size()) {
                return 0;
            }
            if (mTailStart >= 0) {
                return position >= mQueueStart ? 1 : 0;
            }
            return position >= mQueueStart && position < mQueueStart + mQueueCount ? 1 : 0;
        }

        private boolean isQueueRow(int position) {
            return position >= mQueueStart && position < mQueueStart + mQueueCount;
        }

        /** Mover dentro de su bloque (agarradera) y quitar deslizando; el modelo del host se escribe al soltar. */
        final ItemTouchHelper.Callback mTouchCallback = new ItemTouchHelper.Callback() {
            @Override
            public int getMovementFlags(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder vh) {
                int pos = vh.getBindingAdapterPosition();
                return pos < 0 || block(pos) == 0 ? 0
                        : makeMovementFlags(ItemTouchHelper.UP | ItemTouchHelper.DOWN, ItemTouchHelper.START | ItemTouchHelper.END);
            }

            @Override
            public boolean isLongPressDragEnabled() {
                return false;
            }

            @Override
            public boolean canDropOver(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder current, @NonNull RecyclerView.ViewHolder target) {
                return block(current.getBindingAdapterPosition()) == block(target.getBindingAdapterPosition());
            }

            @Override
            public boolean onMove(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder vh, @NonNull RecyclerView.ViewHolder target) {
                int from = vh.getBindingAdapterPosition();
                int to = target.getBindingAdapterPosition();
                int b = block(from);
                if (from < 0 || to < 0 || b == 0 || b != block(to)) {
                    return false;
                }
                Collections.swap(mItems, from, to);
                mDirtyBlock = b;
                notifyItemMoved(from, to); // solo mueve la fila; nada se recarga durante el arrastre
                return true;
            }

            @Override
            public void clearView(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder vh) {
                super.clearView(rv, vh);
                if (mDirtyBlock == 0) {
                    return;
                }
                mDirtyBlock = 0;
                if (mTailStart >= 0) {
                    // Con lista la cola se disuelve en ella: el host la deja vacía y la hoja se vuelve a pedir
                    mHost.onNextReordered(new ArrayList<>(mItems.subList(mQueueStart, mItems.size())));
                    mSheetList.post(SongController.this::refreshSheet);
                } else {
                    mHost.onQueueReordered(new ArrayList<>(mItems.subList(mQueueStart, mQueueStart + mQueueCount)));
                }
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder vh, int direction) {
                int pos = vh.getBindingAdapterPosition();
                int b = pos < 0 ? 0 : block(pos);
                if (b == 0) {
                    return;
                }
                boolean fromQueue = isQueueRow(pos);
                Video video = mItems.remove(pos);
                if (fromQueue) {
                    mQueueCount--;
                    if (mTailStart >= 0) {
                        mTailStart--;
                    }
                }
                notifyItemRemoved(pos);
                mHost.onRemoveFromNext(video, fromQueue);
                if (mItems.isEmpty()) {
                    mSheetEmpty.setVisibility(View.VISIBLE);
                    mSheetList.setVisibility(View.GONE);
                }
            }
        };

        private final SongRow.Listener mRowListener = new SongRow.Listener() {
            @Override
            public void onClick(Video video) {
                closeSheet();
                mHost.onVideoClicked(video);
            }

            @Override
            public void onMore(Video video) {
                mHost.onVideoLongClicked(video);
            }
        };

        @NonNull
        @Override
        public SongRow.Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return SongRow.create(parent);
        }

        @Override
        public void onBindViewHolder(@NonNull SongRow.Holder holder, int position) {
            SongRow.bind(holder, mItems.get(position), labelAt(position), position == mCurrent, mRowListener);
            if (block(position) != 0) {
                // Agarradera: el arrastre empieza al tocarla (el toque largo de la fila abre el menú)
                holder.handle.setVisibility(View.VISIBLE);
                holder.handle.setOnTouchListener((v, e) -> {
                    if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        mTouchHelper.startDrag(holder);
                    }
                    return false;
                });
            }
        }

        /**
         * Lo que va en la columna del número: solo las filas de la cola llevan «+»; las demás, nada (la actual pone ▶ en
         * SongRow.bind). La columna conserva su ancho para que los títulos queden alineados.
         */
        private String labelAt(int position) {
            return mQueueCount > 0 && position >= mQueueStart && position < mQueueStart + mQueueCount ? "+" : "";
        }

        @Override
        public int getItemCount() {
            return mItems.size();
        }
    }
}
