package com.liskovsoft.smartyoutubetv2.mobile;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.res.Configuration;
import android.graphics.Outline;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageButton;

import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.google.android.exoplayer2.ui.PlayerView;

/**
 * La parte visual del mini reproductor de video (cuadro flotante abajo a la derecha, como YouTube): geometría,
 * animación y la capa de controles. El estado (mini o no) y el player son los de PlaybackFragment.<br/>
 * El video no cambia de padre ni de tamaño: la caja entera se mueve y se escala, así cada cuadro cuesta solo
 * transformaciones (sin relayout ni objetos nuevos). Progreso 0 = reproductor normal, 1 = cuadro.
 */
final class MiniVideoController {
    private final PlaybackFragment mFragment;
    private final View mRoot;
    private final PlayerView mPlayerView;
    private final View mVideoBox;
    private final View mBottom; // la lista (con chat y comentarios)
    private final View mControls;
    private final ImageButton mToggle;
    private final View mPlayed;
    private final View mBuffered;
    private final float mDensity;

    // Extremo p=0: la caja en su sitio; al agrandar estando acostado, encajada y centrada en la pantalla
    private float mStartScale = 1f;
    private float mStartX;
    // Extremo p=1: la caja escalada; y el rectángulo final en coordenadas de la raíz (el que ocupan los controles)
    private float mEndScale = 1f;
    private float mEndX;
    private float mEndY;
    private int mLeft = -1;
    private int mTop;
    private int mWidth;
    private int mHeight;
    private int mBoxWidth;
    private final int[] mLoc = new int[2];

    private float mProgress;
    private float mRadius;
    private float mDrawerOffset;
    private boolean mPrepared;
    private boolean mSavedUseController;
    // Los controles solo se ven con la animación terminada en el cuadro
    private boolean mSettled;
    private boolean mResumed = true;
    private SimpleExoPlayer mPlayer;
    private boolean mPlayIconShown;

    private final ValueAnimator mAnim = new ValueAnimator();
    private Runnable mAnimEnd;
    private boolean mAnimCanceled;
    private boolean mWatching;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mTick = new Runnable() {
        @Override
        public void run() {
            updateProgressLine();
            mHandler.postDelayed(this, 1_000);
        }
    };
    // Teclado, barra inferior, barrita o giro: todos pasan por un layout. Se compara y se sale pronto
    private final ViewTreeObserver.OnGlobalLayoutListener mOnLayout = () -> {
        if (measure()) {
            apply(mProgress);
            placeControls();
        }
    };

    private final ViewOutlineProvider mBoxOutline = new ViewOutlineProvider() {
        @Override
        public void getOutline(View view, Outline outline) {
            outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), mRadius);
        }
    };

    MiniVideoController(PlaybackFragment fragment, View root, PlayerView playerView, View videoBox) {
        mFragment = fragment;
        mRoot = root;
        mPlayerView = playerView;
        mVideoBox = videoBox;
        mBottom = root.findViewById(R.id.playback_bottom);
        mControls = root.findViewById(R.id.playback_mini);
        mToggle = root.findViewById(R.id.playback_mini_toggle);
        mPlayed = root.findViewById(R.id.playback_mini_played);
        mBuffered = root.findViewById(R.id.playback_mini_buffered);
        mDensity = root.getResources().getDisplayMetrics().density;

        // La línea de avance sigue las esquinas redondeadas. Alfa 0: recorta sin echar sombra sobre el video
        mControls.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), 8 * mDensity);
                outline.setAlpha(0f);
            }
        });
        mControls.setClipToOutline(true);
        mControls.setOnClickListener(v -> fragment.expandFromMini());
        mToggle.setOnClickListener(v -> togglePlay());
        root.findViewById(R.id.playback_mini_close).setOnClickListener(v -> fragment.finishReally());

        mAnim.setInterpolator(new DecelerateInterpolator());
        mAnim.addUpdateListener(a -> apply((Float) a.getAnimatedValue()));
        mAnim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationStart(Animator a) {
                mAnimCanceled = false;
            }

            @Override
            public void onAnimationCancel(Animator a) {
                mAnimCanceled = true;
            }

            @Override
            public void onAnimationEnd(Animator a) {
                Runnable end = mAnimEnd;
                mAnimEnd = null;
                if (!mAnimCanceled && end != null) {
                    end.run();
                }
            }
        });
    }

    /**
     * Antes del primer cuadro del gesto: esconde los controles de ExoPlayer y mide el destino una sola vez.
     * false = todavía no hay medidas.
     */
    boolean prepare() {
        if (mPrepared) {
            return true;
        }
        if (mRoot.getWidth() == 0 || mVideoBox.getWidth() == 0) {
            return false;
        }
        mStartScale = 1f;
        mStartX = 0f;
        mLeft = -1; // medida nueva
        measure();
        mSavedUseController = mPlayerView.getUseController();
        mPlayerView.setUseController(false);
        mVideoBox.setPivotX(0f);
        mVideoBox.setPivotY(0f);
        mVideoBox.setOutlineProvider(mBoxOutline);
        mRoot.getBackground().mutate();
        mPrepared = true;
        return true;
    }

    boolean isPrepared() {
        return mPrepared;
    }

    float getProgress() {
        return mProgress;
    }

    /** Lo que baja el cuadro de punta a punta: con el dedo, la parte de arriba del video lo sigue tal cual. */
    float dragRange() {
        return Math.max(1f, mEndY);
    }

    /** Calcula el cuadro destino; true si cambió respecto de la última vez. */
    private boolean measure() {
        int rootW = mRoot.getWidth();
        int rootH = mRoot.getHeight();
        int boxW = mVideoBox.getWidth();
        if (rootW == 0 || boxW == 0) {
            return false;
        }
        mRoot.getLocationOnScreen(mLoc);
        int rootY = mLoc[1];
        int barTop = BrowseFragment.bottomBarTopOnScreen();
        int miniTop = MiniPlayerView.visibleTopOnScreen(mRoot);

        int width = Math.round(rootW * 0.53f);
        if (mRoot.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) {
            width = Math.min(width, Math.round(rootH * 0.45f * 16f / 9f));
        }
        int height = Math.round(width * 9f / 16f);
        int margin = Math.round(8 * mDensity);
        // Sin barra inferior (teclado abierto) se toma el borde de abajo del contenedor
        int bottom = (barTop >= 0 ? barTop - rootY : rootH) - Math.round(57 * mDensity);
        if (miniTop >= 0) {
            bottom = Math.min(bottom, miniTop - rootY - margin); // no tapa la barrita de Música
        }
        int left = rootW - width - margin;
        int top = Math.max(0, bottom - height);
        if (left == mLeft && top == mTop && width == mWidth && boxW == mBoxWidth) {
            return false;
        }
        mLeft = left;
        mTop = top;
        mWidth = width;
        mHeight = height;
        mBoxWidth = boxW;
        mEndScale = width / (float) boxW;
        mEndX = left;
        mEndY = top; // la caja está en (0, 0) de la raíz
        return true;
    }

    /** Solo transformaciones: se llama por cuadro. */
    void apply(float p) {
        mProgress = p;
        float scale = mStartScale + (mEndScale - mStartScale) * p;
        mVideoBox.setScaleX(scale);
        mVideoBox.setScaleY(scale);
        mVideoBox.setTranslationX(mStartX + (mEndX - mStartX) * p);
        mVideoBox.setTranslationY(mEndY * p);
        // El video pasa por encima de la lista y echa sombra
        mVideoBox.setTranslationZ(6 * mDensity * p);
        mRadius = 8 * mDensity * p / scale; // el recorte se escala con la caja
        mVideoBox.setClipToOutline(p > 0f);
        mVideoBox.invalidateOutline();
        mBottom.setAlpha(1f - p);
        mBottom.setVisibility(p >= 1f ? View.INVISIBLE : View.VISIBLE);
        Drawable background = mRoot.getBackground();
        background.setAlpha(Math.round(255 * (1f - p)));
    }

    /** Anima desde donde esté hasta to; end solo corre si llega al final. */
    void animateTo(float to, Runnable end) {
        cancel();
        mSettled = false;
        updateControlsVisibility();
        mAnimEnd = end;
        mAnim.setFloatValues(mProgress, to);
        mAnim.setDuration((long) Math.max(120, 260 * Math.abs(to - mProgress)));
        mAnim.start();
    }

    boolean isAnimating() {
        return mAnim.isStarted();
    }

    void cancel() {
        mAnimEnd = null;
        mAnim.cancel();
    }

    /**
     * Agrandar estando acostado: la caja 16:9 mide más que la pantalla, así que p=0 es encajada y centrada; después
     * PlaybackFragment pone el layout de pantalla completa, que se ve igual.
     */
    void fitStartToScreen() {
        float boxH = mVideoBox.getWidth() * 9f / 16f;
        if (boxH > 0 && mRoot.getHeight() < boxH) {
            mStartScale = mRoot.getHeight() / boxH;
            mStartX = mVideoBox.getWidth() * (1f - mStartScale) / 2f;
        }
    }

    /** Ya es mini: se vigilan los cambios de layout y corre el reloj de la línea. */
    void start() {
        if (!mWatching) {
            mWatching = true;
            mRoot.getViewTreeObserver().addOnGlobalLayoutListener(mOnLayout);
        }
    }

    /** La animación llegó al cuadro: aparecen los controles. */
    void settle() {
        mSettled = true;
        measure();
        apply(1f);
        placeControls();
        updateControlsVisibility();
        schedule();
    }

    /** Deja de ser mini (todavía puede quedar la animación de agrandar). */
    void stop() {
        mSettled = false;
        mHandler.removeCallbacks(mTick);
        if (mWatching) {
            mWatching = false;
            mRoot.getViewTreeObserver().removeOnGlobalLayoutListener(mOnLayout);
        }
        setDrawerOffset(0f);
        updateControlsVisibility();
    }

    /** Todo como antes de prepare(). */
    void reset() {
        cancel();
        stop();
        if (!mPrepared) {
            return;
        }
        mPrepared = false;
        mStartScale = 1f;
        mStartX = 0f;
        apply(0f);
        mVideoBox.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        mPlayerView.setUseController(mSavedUseController);
    }

    /** Controles del tamaño y lugar finales (no van escalados). */
    private void placeControls() {
        ViewGroup.LayoutParams params = mControls.getLayoutParams();
        if (params.width != mWidth || params.height != mHeight) {
            params.width = mWidth;
            params.height = mHeight;
            mControls.setLayoutParams(params);
        }
        mControls.setTranslationX(mLeft);
        mControls.setTranslationY(mTop);
    }

    private void updateControlsVisibility() {
        // Con el menú lateral asomando no reciben toques
        int visibility = mSettled && mDrawerOffset == 0f ? View.VISIBLE : View.GONE;
        if (mControls.getVisibility() != visibility) {
            mControls.setVisibility(visibility);
        }
    }

    /** El menú lateral está debajo de esta capa: el cuadro se desvanece a medida que se abre. */
    void setDrawerOffset(float offset) {
        if (mDrawerOffset == offset) {
            return;
        }
        mDrawerOffset = offset;
        mVideoBox.setAlpha(1f - offset);
        mVideoBox.setVisibility(offset >= 1f ? View.INVISIBLE : View.VISIBLE);
        updateControlsVisibility();
    }

    void setResumed(boolean resumed) {
        mResumed = resumed;
        schedule();
    }

    /** Evento del player (o player nuevo / liberado con null): ícono, línea y reloj. */
    void update(SimpleExoPlayer player) {
        mPlayer = player;
        boolean playIcon = !isPlayRequested();
        if (playIcon != mPlayIconShown) {
            mPlayIconShown = playIcon;
            mToggle.setImageResource(playIcon ? R.drawable.ic_mini_play : R.drawable.ic_mini_pause);
            mToggle.setContentDescription(mToggle.getContext().getString(playIcon ? R.string.playback_play : R.string.playback_pause));
        }
        updateProgressLine();
        schedule();
    }

    private boolean isPlayRequested() {
        if (mPlayer == null) {
            return false;
        }
        int state = mPlayer.getPlaybackState();
        return mPlayer.getPlayWhenReady() && state != Player.STATE_ENDED && state != Player.STATE_IDLE;
    }

    /** Una vez por segundo, y solo mientras el cuadro se ve y reproduce. */
    private void schedule() {
        mHandler.removeCallbacks(mTick);
        if (mSettled && mResumed && isPlayRequested() && mPlayer.getPlaybackState() == Player.STATE_READY) {
            mHandler.postDelayed(mTick, 1_000);
        }
    }

    private void updateProgressLine() {
        long duration = mPlayer != null ? mFragment.getDurationMs() : 0;
        float played = 0f;
        float buffered = 0f;
        if (duration > 0) {
            played = Math.min(1f, mFragment.getPositionMs() / (float) duration);
            buffered = Math.min(1f, mPlayer.getBufferedPosition() / (float) duration);
        }
        mPlayed.setScaleX(played);
        mBuffered.setScaleX(buffered);
    }

    private void togglePlay() {
        if (mPlayer == null) {
            return;
        }
        if (mPlayer.getPlaybackState() == Player.STATE_ENDED) {
            mFragment.setPositionMs(0); // terminado: empieza de nuevo
            mFragment.setPlayWhenReady(true);
        } else {
            mFragment.setPlayWhenReady(!mFragment.getPlayWhenReady());
        }
    }
}
