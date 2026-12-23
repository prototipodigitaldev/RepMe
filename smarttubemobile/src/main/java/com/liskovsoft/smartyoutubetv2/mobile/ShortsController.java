package com.liskovsoft.smartyoutubetv2.mobile;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.MultiTransformation;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.resource.bitmap.CenterCrop;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.ui.PlayerView;
import com.liskovsoft.mediaserviceinterfaces.data.ReelCounts;
import com.liskovsoft.mediaserviceinterfaces.data.ShortsSound;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Playlist;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerUI;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.utils.AppDialogUtil;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.youtubeapi.service.YouTubeMediaItemService;

import io.reactivex.disposables.Disposable;

/**
 * Modo Shorts del reproductor: video a pantalla completa, sin lista ni controles, con capa propia
 * (me gusta, no me gusta, comentarios, guardar, compartir, sonido, silencio en pausa, canal, título, progreso) y deslizar
 * vertical para cambiar de video.
 * PlaybackFragment solo avisa de los eventos; aquí vive toda la lógica y el estado a restaurar.
 * Los botones usan la misma vía que la lista normal: PlaybackPresenter#onButtonClicked con el estado ACTUAL.
 */
class ShortsController {
    private static final int PROGRESS_TICK_MS = 500;
    private static final float COMPLETE_FRACTION = 0.25f; // arrastre mínimo (del alto) para cambiar de reel
    private static final int COMPLETE_VELOCITY_DP = 300;  // dp/s: un deslizón rápido también cambia aunque el arrastre sea corto
    private static final int ANIM_MS = 220;
    private static final int FIRST_FRAME_TIMEOUT_MS = 3000;
    // Desde el cuadro aún faltan los datos del video: mientras tanto el anterior sigue reproduciendo y no se puede destapar
    private static final int SOURCE_TIMEOUT_MS = 10000;
    private static final int HISTORY_MAX = 20;
    private static final int COUNTS_FALLBACK_MS = 1500;   // por si el player ya estaba listo y no avisa
    private static final int SHORT_SCREEN_DP = 620;       // menos alto que esto (acostado): columna compacta

    private final PlaybackFragment mFragment;
    private final PlaybackPresenter mPresenter;
    private final PlayerView mPlayerView;
    private final RatioFrameLayout mVideoBox;
    private final View mRoot; // contenedor del video y la lista (fondo)
    private final View mList;
    private final ImageButton mFullscreenButton;
    private final int mTouchSlop;
    private final float mCompleteVelocity; // px/s
    private final ViewGroup mContent;
    private final ImageView mThumb; // miniatura del reel que entra (un solo reproductor)

    private final View mOverlay;
    private final View mProgress;
    private final ImageView mLikeIcon;
    private final TextView mLikeCount;
    private final ImageView mDislikeIcon;
    private final TextView mDislikeCount;
    private final ImageView mAvatar;
    private final TextView mChannel;
    private final TextView mSubscribe;
    private final TextView mTitle;
    private final ImageButton mVolumeButton;
    private final LinearLayout mColumn;
    private final TextView mCommentsCount;
    private final TextView mSaveCount;
    private final Runnable mCountsFallback = this::loadCounts;
    private String mVideoId;            // Short que se está mostrando
    private boolean mCountsRequested;
    private Disposable mCountsAction;
    private boolean mMuted;             // silencio de la sesión de Shorts (no se guarda en PlayerData)
    private float mSavedVolume;
    private boolean mCloseCommentsTap;  // el gesto empezó con los comentarios abiertos: solo sirve para cerrarlos
    private boolean mCompact;
    private boolean mLandscapeColumn;
    private final ImageView mSoundButton;
    private ShortsSound mSound;         // sonido del Short actual, o null
    private Disposable mSoundAction;
    private ShortsSoundScreen mSoundScreen;
    private boolean mResumeAfterSound;  // estaba reproduciendo al abrir la pantalla del sonido
    // Shorts del sonido elegido: desde que se abre uno, «anterior» y «siguiente» salen de la cola de la app
    private List<Video> mSoundQueue;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mTick = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            mHandler.postDelayed(this, PROGRESS_TICK_MS);
        }
    };

    private boolean mActive;
    private boolean mResumed;
    private String mChannelIconUrl;
    private int mSavedResizeMode;

    // Arrastre entre reels
    private final ArrayList<Video> mHistory = new ArrayList<>(HISTORY_MAX + 1); // los últimos vistos en modo Shorts
    private VelocityTracker mVelocity;
    private ValueAnimator mAnimator;
    private float mDownX, mDownY;
    private boolean mDragging;
    private boolean mWaiting;       // reel nuevo pedido, esperando su primer cuadro
    private boolean mVideoChanged;  // ya llegó onVideo del reel nuevo
    private boolean mSourceChanged; // el reproductor ya recibió la fuente nueva (un seek también dispara «primer cuadro»)
    private boolean mFirstFramePending; // Short abierto con el cuadro puesto: el TextureView aún muestra el video anterior
    private int mThumbDir;          // 1 = miniatura del siguiente (entra por abajo), -1 = anterior (por arriba), 0 = ninguna
    private int mPendingDir;
    private float mTy;              // desplazamiento actual de la tarjeta
    private final Runnable mFirstFrameTimeout = this::finishWait;

    ShortsController(PlaybackFragment fragment, ViewGroup content, PlayerView playerView, RatioFrameLayout videoBox, View list, ImageButton fullscreenButton) {
        mFragment = fragment;
        final android.app.Activity activity = fragment.requireActivity();
        mPresenter = PlaybackPresenter.instance(activity);
        mPlayerView = playerView;
        mVideoBox = videoBox;
        mRoot = (View) videoBox.getParent();
        mList = list;
        mFullscreenButton = fullscreenButton;
        mTouchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
        mCompleteVelocity = COMPLETE_VELOCITY_DP * activity.getResources().getDisplayMetrics().density;
        mContent = content;

        // Sobre el contenido (que ya lleva padding de barras del sistema): la capa respeta los insets sin más
        mOverlay = LayoutInflater.from(activity).inflate(R.layout.view_shorts_overlay, content, false);
        content.addView(mOverlay);
        // Debajo de la capa (que se desplaza con el video) y encima del video: ahí entra la miniatura del otro reel
        mThumb = new ImageView(activity);
        mThumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mThumb.setBackgroundColor(Color.BLACK);
        mThumb.setVisibility(View.GONE);
        content.addView(mThumb, content.indexOfChild(mOverlay), new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mProgress = mOverlay.findViewById(R.id.shorts_progress);
        mProgress.setPivotX(0);
        mLikeIcon = mOverlay.findViewById(R.id.shorts_like_icon);
        mLikeCount = mOverlay.findViewById(R.id.shorts_like_count);
        mDislikeIcon = mOverlay.findViewById(R.id.shorts_dislike_icon);
        mDislikeCount = mOverlay.findViewById(R.id.shorts_dislike_count);
        mAvatar = mOverlay.findViewById(R.id.shorts_avatar);
        mChannel = mOverlay.findViewById(R.id.shorts_channel);
        mSubscribe = mOverlay.findViewById(R.id.shorts_subscribe);
        mTitle = mOverlay.findViewById(R.id.shorts_title);
        mVolumeButton = mOverlay.findViewById(R.id.shorts_volume);
        mColumn = mOverlay.findViewById(R.id.shorts_column);
        mCommentsCount = mOverlay.findViewById(R.id.shorts_comments_count);
        mSaveCount = mOverlay.findViewById(R.id.shorts_save_count);
        mSoundButton = mOverlay.findViewById(R.id.shorts_sound);
        mSoundButton.setOnClickListener(v -> openSoundScreen());

        mVolumeButton.setOnClickListener(v -> toggleMute());
        mOverlay.findViewById(R.id.shorts_comments).setOnClickListener(v -> mFragment.openComments());
        mOverlay.findViewById(R.id.shorts_save).setOnClickListener(v -> {
            Video video = mFragment.getVideo();
            if (video != null && video.videoId != null) {
                AppDialogUtil.showAddToPlaylistDialog(v.getContext(), video, null);
            }
        });

        // Igual que la lista: se pasa el estado ACTUAL, el presenter alterna por su cuenta
        mOverlay.findViewById(R.id.shorts_like).setOnClickListener(
                v -> mPresenter.onButtonClicked(R.id.action_thumbs_up, mFragment.getButtonState(R.id.action_thumbs_up)));
        mOverlay.findViewById(R.id.shorts_dislike).setOnClickListener(
                v -> mPresenter.onButtonClicked(R.id.action_thumbs_down, mFragment.getButtonState(R.id.action_thumbs_down)));
        mSubscribe.setOnClickListener(
                v -> mPresenter.onButtonClicked(R.id.action_subscribe, mFragment.getButtonState(R.id.action_subscribe)));
        mOverlay.findViewById(R.id.shorts_share).setOnClickListener(v -> {
            Video video = mFragment.getVideo();
            if (video != null && video.videoId != null) {
                Utils.displayShareVideoDialog(mFragment.requireActivity(), video.videoId);
            }
        });

        // Solo para el toque corto (pausar/reanudar); el arrastre se maneja a mano para seguir al dedo
        GestureDetector detector = new GestureDetector(activity, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true; // sin esto no llegan los siguientes eventos del gesto
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                mFragment.setPlayWhenReady(!mFragment.getPlayWhenReady());
                return true;
            }
        });
        // El fondo de la capa recibe los toques que no son de un botón; la PlayerView de abajo nunca los ve
        mOverlay.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                mCloseCommentsTap = mFragment.isCommentsOpen();
                mDownX = event.getRawX();
                mDownY = event.getRawY();
            }
            if (mCloseCommentsTap) {
                // Con la hoja abierta, tocar el video solo la cierra: ni pausa ni cambia de Short
                if (event.getActionMasked() == MotionEvent.ACTION_UP
                        && Math.hypot(event.getRawX() - mDownX, event.getRawY() - mDownY) <= mTouchSlop) {
                    mFragment.closeComments();
                }
                return true;
            }
            detector.onTouchEvent(event);
            handleDrag(event);
            return true;
        });
    }

    /**
     * Arrastre vertical. Se usa rawY porque la capa que recibe los toques es la misma que se desplaza:
     * con getY() la coordenada se movería con ella y el dedo parecería quieto.
     */
    private void handleDrag(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mDownX = event.getRawX();
                mDownY = event.getRawY();
                mDragging = false;
                if (mVelocity == null) {
                    mVelocity = VelocityTracker.obtain();
                } else {
                    mVelocity.clear();
                }
                mVelocity.addMovement(event);
                break;
            case MotionEvent.ACTION_MOVE:
                if (mVelocity == null) {
                    break;
                }
                mVelocity.addMovement(event);
                float dy = event.getRawY() - mDownY;
                if (!mDragging) {
                    // Esperando el primer cuadro del reel anterior no se inicia otro arrastre
                    if (mWaiting || Math.abs(dy) <= mTouchSlop || Math.abs(dy) <= Math.abs(event.getRawX() - mDownX)) {
                        break;
                    }
                    mDragging = true;
                    cancelAnimator();
                }
                applyDrag(dy);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (mDragging) {
                    float vy = 0;
                    if (mVelocity != null && event.getActionMasked() == MotionEvent.ACTION_UP) {
                        mVelocity.addMovement(event);
                        mVelocity.computeCurrentVelocity(1000);
                        vy = mVelocity.getYVelocity();
                    }
                    endDrag(event.getActionMasked() == MotionEvent.ACTION_UP, vy);
                }
                mDragging = false;
                if (mVelocity != null) {
                    mVelocity.recycle();
                    mVelocity = null;
                }
                break;
            default:
                break;
        }
    }

    /** Reel vecino que habría al arrastrar en esa dirección (dir 1 = siguiente, -1 = anterior), o null. */
    private Video neighbor(int dir) {
        if (mSoundQueue != null) {
            // La cola manda sobre el historial de aquí: así la miniatura es la del video que va a sonar
            Video queued = dir > 0 ? Playlist.instance().getNext() : previousForPlayer();
            if (queued != null || dir < 0) {
                return queued;
            }
        }
        if (dir > 0) {
            return mFragment.getNextVideoOrFirstSuggestion();
        }
        int n = mHistory.size();
        return n >= 2 ? mHistory.get(n - 2) : null;
    }

    /** El mismo orden que SuggestionsController#getPrevious: primero el grupo del video y si no, la cola. */
    private Video previousForPlayer() {
        Video current = mFragment.getVideo();
        VideoGroup group = current != null ? current.getGroup() : null;
        if (group != null && !group.isEmpty()) {
            Video previous = null;
            for (Video item : group.getVideos()) {
                if (item.equals(current)) {
                    if (previous != null) {
                        return previous;
                    }
                    break;
                }
                if (item.hasVideo() && !item.isUpcoming) {
                    previous = item;
                }
            }
        }
        return Playlist.instance().getPrevious();
    }

    private void applyDrag(float dy) {
        int dir = dy < 0 ? 1 : -1; // dedo hacia arriba = siguiente
        Video other = dy == 0 ? null : neighbor(dir);
        // Hacia atrás sin historial no hay reel que mostrar: la tarjeta cede un poco (resistencia) y vuelve.
        // Hacia delante sin siguiente conocido (aún no llega) sí se deja pasar, con la tarjeta entrante en negro:
        // onNextClicked lo resuelve igual que el deslizar de siempre
        if (dy == 0 || (dir < 0 && other == null)) {
            setThumbDir(0, null);
            float max = mContent.getHeight() * 0.08f;
            setTranslation(Math.max(-max, Math.min(max, dy * 0.3f)));
            return;
        }
        setThumbDir(dir, other);
        setTranslation(dy);
    }

    private void setThumbDir(int dir, Video other) {
        if (dir == mThumbDir) {
            return;
        }
        mThumbDir = dir;
        if (dir == 0) {
            mThumb.setVisibility(View.GONE);
            return;
        }
        // Glide solo al empezar o al cambiar de lado del arrastre, no en cada movimiento
        String url = other == null ? null : other.getCardImageUrl();
        if (TextUtils.isEmpty(url) && other != null) {
            url = other.bgImageUrl;
        }
        if (TextUtils.isEmpty(url)) {
            Glide.with(mThumb).clear(mThumb);
        } else {
            Glide.with(mThumb).load(url).override(540, 960).centerCrop().diskCacheStrategy(DiskCacheStrategy.ALL).into(mThumb);
        }
        mThumb.setVisibility(View.VISIBLE);
    }

    /** Mueve la tarjeta (video + capa) y, pegada a su borde, la miniatura que entra. */
    private void setTranslation(float ty) {
        mTy = ty;
        mVideoBox.setTranslationY(ty);
        mOverlay.setTranslationY(ty);
        if (mThumbDir != 0) {
            float h = mContent.getHeight();
            mThumb.setTranslationY(mThumbDir > 0 ? ty + h : ty - h);
        }
    }

    private void endDrag(boolean released, float vy) {
        float h = mContent.getHeight();
        int dir = mTy < 0 ? 1 : -1;
        boolean fastEnough = (dir > 0 && vy < -mCompleteVelocity) || (dir < 0 && vy > mCompleteVelocity);
        boolean complete = released && mThumbDir == dir && mThumbDir != 0
                && (Math.abs(mTy) > h * COMPLETE_FRACTION || fastEnough);
        if (complete) {
            mPendingDir = dir;
            animateTo(-dir * h, true);
        } else {
            animateTo(0, false);
        }
    }

    private void animateTo(float target, boolean complete) {
        cancelAnimator();
        ValueAnimator animator = ValueAnimator.ofFloat(mTy, target);
        animator.setDuration(ANIM_MS);
        animator.addUpdateListener(a -> setTranslation((float) a.getAnimatedValue()));
        animator.addListener(new AnimatorListenerAdapter() {
            private boolean mCancelled;

            @Override
            public void onAnimationCancel(Animator a) {
                mCancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator a) {
                if (mCancelled) {
                    return;
                }
                if (complete) {
                    startWait();
                } else {
                    setThumbDir(0, null);
                    setTranslation(0);
                }
            }
        });
        mAnimator = animator;
        animator.start();
    }

    private void cancelAnimator() {
        if (mAnimator != null) {
            mAnimator.cancel();
            mAnimator = null;
        }
    }

    /** La miniatura ya llena la pantalla: se pide el reel y se espera su primer cuadro (con tope de seguridad). */
    private void startWait() {
        mWaiting = true;
        mVideoChanged = false;
        mSourceChanged = false;
        mHandler.removeCallbacks(mFirstFrameTimeout);
        mHandler.postDelayed(mFirstFrameTimeout, FIRST_FRAME_TIMEOUT_MS);
        if (mPendingDir > 0) {
            mPresenter.onNextClicked();
        } else {
            // VideoStateController convierte «anterior» en «volver al inicio» si ya pasaron ~10 s del video: se pone en 0
            // antes para que cambie de verdad al reel anterior (el que muestra la miniatura)
            mFragment.setPositionMs(0);
            mPresenter.onPreviousClicked();
        }
    }

    /** Llegó una fuente nueva al reproductor (la reenvía PlaybackFragment). */
    void onSourceChanged() {
        if (mWaiting || mFirstFramePending) {
            if (!mSourceChanged && mWaiting && mFirstFramePending) {
                // Llegó la fuente del Short tapado: desde aquí solo falta su primer cuadro
                mHandler.removeCallbacks(mFirstFrameTimeout);
                mHandler.postDelayed(mFirstFrameTimeout, FIRST_FRAME_TIMEOUT_MS);
            }
            mSourceChanged = true;
        }
    }

    /** Primer cuadro del reproductor (lo reenvía PlaybackFragment). Solo vale si ya cambió el video. */
    void onFirstFrame() {
        if (mFirstFramePending && mSourceChanged) {
            mFirstFramePending = false;
        }
        if (mWaiting && mVideoChanged && mSourceChanged) {
            finishWait();
        }
    }

    /** Se pidió un Short con el cuadro puesto: hasta su primer cuadro, lo pintado sigue siendo el video anterior. */
    void expectFirstFrame() {
        mFirstFramePending = true;
        mSourceChanged = false;
    }

    /** Lo pedido en el cuadro ya no es un Short. */
    void forgetFirstFrame() {
        mFirstFramePending = false;
    }

    /**
     * Al agrandar (o girar) antes de ese primer cuadro, la miniatura tapa el video sin mover nada: va encima de él y debajo
     * de la capa, así los botones y el título se ven desde ya y no depende del alto (al girar aún es el anterior).
     * mSourceChanged no se toca: la fuente pudo llegar mientras todavía era cuadro.
     */
    void coverUntilFirstFrame(Video video) {
        if (!mActive || !mFirstFramePending) {
            return;
        }
        mWaiting = true;
        mVideoChanged = true;
        mHandler.removeCallbacks(mFirstFrameTimeout);
        mHandler.postDelayed(mFirstFrameTimeout, mSourceChanged ? FIRST_FRAME_TIMEOUT_MS : SOURCE_TIMEOUT_MS);
        setThumbDir(1, video);
        mThumb.setTranslationY(0);
    }

    /** Vuelve la tarjeta a su sitio (ya con la info del reel nuevo) y quita la miniatura en el mismo cuadro. */
    private void finishWait() {
        mHandler.removeCallbacks(mFirstFrameTimeout);
        if (!mWaiting) {
            return;
        }
        mWaiting = false;
        mFirstFramePending = false; // con el tope de tiempo vencido tampoco se vuelve a tapar
        if (mActive) {
            refresh();
        }
        setThumbDir(0, null);
        setTranslation(0);
    }

    /** Todo a su sitio: salir del modo Shorts, girar la pantalla. */
    private void resetDrag() {
        cancelAnimator();
        mHandler.removeCallbacks(mFirstFrameTimeout);
        mDragging = false;
        mWaiting = false;
        setThumbDir(0, null);
        setTranslation(0);
    }

    boolean isActive() {
        return mActive;
    }

    /** Llamado desde setVideo: entra, sigue o sale del modo según el video. */
    void onVideo(Video video) {
        boolean shorts = video != null && video.isShorts;

        if (shorts) {
            if (!mActive) {
                enter();
            }
            trackHistory(video);
            if (!TextUtils.equals(mVideoId, video.videoId)) {
                onShortChanged(video.videoId);
            }
            mVideoChanged = true;
            mProgress.setScaleX(0);
            refresh();
        } else if (mActive) {
            exit();
        }
    }

    /** Historial corto: volver al anterior lo saca de la pila; un video distinto se apila. */
    private void trackHistory(Video video) {
        int n = mHistory.size();
        if (n > 0 && TextUtils.equals(mHistory.get(n - 1).videoId, video.videoId)) {
            return;
        }
        if (n >= 2 && TextUtils.equals(mHistory.get(n - 2).videoId, video.videoId)) {
            mHistory.remove(n - 1);
            return;
        }
        mHistory.add(video);
        if (mHistory.size() > HISTORY_MAX) {
            mHistory.remove(0);
        }
    }

    /** Estado de botones o ícono del canal cambiaron (los reenvía PlaybackFragment). */
    void onStateChanged(String channelIconUrl) {
        if (channelIconUrl != null) {
            mChannelIconUrl = channelIconUrl;
        }
        if (mActive) {
            refresh();
        }
    }

    void onResume() {
        mResumed = true;
        startTick();
    }

    void onPause() {
        mResumed = false;
        mHandler.removeCallbacks(mTick);
    }

    /** Re-aplica el layout a pantalla completa (PlaybackFragment lo llama al girar). */
    void applyLayout() {
        mVideoBox.setRatioEnabled(false);
        ViewGroup.LayoutParams params = mVideoBox.getLayoutParams();
        params.height = ViewGroup.LayoutParams.MATCH_PARENT;
        mVideoBox.setLayoutParams(params);
        mList.setVisibility(View.GONE);
        fitColumn();
        resetDrag(); // al girar, la tarjeta vuelve a su sitio y la miniatura se oculta
        if (mSoundScreen != null) {
            mSoundScreen.relayout();
        }
    }

    /** Acostado (poco alto) los cinco botones no caben a tamaño normal: se achican. Solo al entrar o girar. */
    private void fitColumn() {
        boolean compact = mFragment.getResources().getConfiguration().screenHeightDp < SHORT_SCREEN_DP;
        if (compact == mCompact) {
            return;
        }
        mCompact = compact;
        float density = mFragment.getResources().getDisplayMetrics().density;
        int icon = Math.round((compact ? 38 : 54) * density);
        int iconPad = Math.round((compact ? 5 : 7) * density);
        int itemPad = Math.round((compact ? 1 : 8) * density);
        ViewGroup.LayoutParams soundParams = mSoundButton.getLayoutParams();
        soundParams.width = Math.round((compact ? 32 : 44) * density);
        soundParams.height = soundParams.width;
        mSoundButton.setLayoutParams(soundParams);
        for (int i = 0; i < mColumn.getChildCount(); i++) {
            if (mColumn.getChildAt(i) == mSoundButton) {
                continue;
            }
            LinearLayout item = (LinearLayout) mColumn.getChildAt(i);
            item.setPadding(0, itemPad, 0, itemPad);
            View image = item.getChildAt(0);
            ViewGroup.LayoutParams params = image.getLayoutParams();
            params.width = icon;
            params.height = icon;
            image.setLayoutParams(params);
            image.setPadding(iconPad, iconPad, iconPad, iconPad);
            ((TextView) item.getChildAt(1)).setTextSize(compact ? 12 : 15);
        }
        ViewGroup.MarginLayoutParams columnParams = (ViewGroup.MarginLayoutParams) mColumn.getLayoutParams();
        columnParams.bottomMargin = Math.round((compact ? 8 : 24) * density);
        mColumn.setLayoutParams(columnParams);
    }

    // ---- Silencio ----

    /** El altavoz se ve solo en pausa; cargando (playWhenReady sigue en true) no parpadea. */
    void onPlayerState(boolean playWhenReady, int playbackState) {
        if (!mActive) {
            return;
        }
        // Con la pantalla del sonido encima el Short no suena ni avanza (p. ej. al volver de segundo plano)
        if (mSoundScreen != null && playWhenReady) {
            mFragment.setPlayWhenReady(false);
            return;
        }
        if (playWhenReady) {
            mVolumeButton.setVisibility(View.GONE);
        } else if (playbackState == Player.STATE_READY) {
            mVolumeButton.setVisibility(View.VISIBLE);
        }
        if (playbackState == Player.STATE_READY) {
            loadCounts();
        }
    }

    private void toggleMute() {
        if (mMuted) {
            unmute();
        } else {
            mSavedVolume = mFragment.getVolume();
            mFragment.setVolume(0);
            mMuted = true; // después: con esto puesto, holdVolume retiene lo que se pida
            paintVolume();
        }
    }

    private void unmute() {
        if (mMuted) {
            mMuted = false;
            mFragment.setVolume(mSavedVolume);
            paintVolume();
        }
    }

    /**
     * :common vuelve a poner el volumen al cargar cada video (VideoStateController#restoreVolume). En silencio se
     * anota para después y PlaybackFragment aplica 0, así no se escapa ni un instante de sonido.
     */
    boolean holdVolume(float volume) {
        if (mMuted) {
            mSavedVolume = volume;
        }
        return mMuted;
    }

    private void paintVolume() {
        mVolumeButton.setImageResource(mMuted ? R.drawable.ic_volume_off : R.drawable.ic_volume_on);
        mVolumeButton.setContentDescription(mFragment.getString(mMuted ? R.string.shorts_unmute : R.string.shorts_mute));
    }

    // ---- Contadores de comentarios y guardados ----

    /** Short distinto: fuera los números y el altavoz del anterior. */
    private void onShortChanged(String videoId) {
        cancelCounts();
        closeSoundScreen(false); // era del Short anterior
        clearSoundButton();
        mVideoId = videoId;
        mCountsRequested = false;
        mCommentsCount.setText(null);
        mSaveCount.setText(null);
        mVolumeButton.setVisibility(View.GONE);
        mHandler.postDelayed(mCountsFallback, COUNTS_FALLBACK_MS);
    }

    /** Una sola petición por Short, cuando el video ya está listo para no retrasarlo. Si falla, queda sin número. */
    private void loadCounts() {
        if (!mActive || mCountsRequested || mVideoId == null) {
            return;
        }
        mCountsRequested = true;
        mHandler.removeCallbacks(mCountsFallback);
        final String videoId = mVideoId;
        mCountsAction = YouTubeMediaItemService.instance().getReelCountsObserve(videoId).subscribe(
                counts -> showCounts(videoId, counts),
                error -> { }); // sin número y sin aviso
        // El sonido va aparte (otro cliente de YouTube) pero en el mismo momento: una vez por Short
        mSoundAction = YouTubeMediaItemService.instance().getShortsSoundObserve(videoId).subscribe(
                sound -> showSound(videoId, sound),
                error -> { }); // sin sonido no hay miniatura
    }

    private void showCounts(String videoId, ReelCounts counts) {
        if (TextUtils.equals(videoId, mVideoId)) {
            mCommentsCount.setText(counts.getCommentCount());
            mSaveCount.setText(counts.getSaveCount());
        }
    }

    private void cancelCounts() {
        mHandler.removeCallbacks(mCountsFallback);
        RxHelper.disposeActions(mCountsAction, mSoundAction);
    }

    // ---- Sonido ----

    private void showSound(String videoId, ShortsSound sound) {
        if (!TextUtils.equals(videoId, mVideoId) || sound.getIconUrl() == null) {
            return;
        }
        mSound = sound;
        float density = mFragment.getResources().getDisplayMetrics().density;
        int size = mSoundButton.getLayoutParams().width;
        mSoundButton.setVisibility(View.VISIBLE);
        Glide.with(mSoundButton)
                .load(sound.getIconUrl())
                .override(size, size)
                .transform(new MultiTransformation<>(new CenterCrop(), new RoundedCorners(Math.round(7 * density))))
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .into(mSoundButton);
    }

    private void clearSoundButton() {
        mSound = null;
        Glide.with(mSoundButton).clear(mSoundButton);
        mSoundButton.setVisibility(View.GONE);
    }

    private void openSoundScreen() {
        if (mSound == null || mSoundScreen != null) {
            return;
        }
        mFragment.closeComments();
        mResumeAfterSound = mFragment.getPlayWhenReady();
        mFragment.setPlayWhenReady(false);
        mSoundScreen = new ShortsSoundScreen(mContent, mSound, new ShortsSoundScreen.Listener() {
            @Override
            public void onPick(List<Video> videos, int index) {
                openFromSound(videos, index);
            }

            @Override
            public void onBack() {
                closeSoundScreen();
            }
        });
    }

    /** Atrás o la flecha: el Short sigue donde estaba. false si no estaba abierta. */
    boolean closeSoundScreen() {
        return closeSoundScreen(true);
    }

    private boolean closeSoundScreen(boolean resume) {
        if (mSoundScreen == null) {
            return false;
        }
        mSoundScreen.close();
        mSoundScreen = null; // antes de reanudar: onPlayerState pausa mientras exista
        if (resume && mResumeAfterSound) {
            mFragment.setPlayWhenReady(true);
        }
        return true;
    }

    /**
     * Abre uno de la cuadrícula dejando toda la lista en la cola de la app, en su orden y parada en el elegido: con eso
     * «siguiente» y «anterior» de siempre recorren los Shorts del mismo sonido. La lista va justo después del Short que se
     * estaba viendo, para que antes del primero se vuelva a él.
     */
    private void openFromSound(List<Video> videos, int index) {
        Video video = videos.get(index);
        closeSoundScreen(false);
        Playlist playlist = Playlist.instance();
        // Se aparta lo que había tras el actual para que la lista entre pegada a él. Vuelve detrás, menos lo que quedaba
        // del sonido anterior (lo que el usuario puso en cola se respeta). Video#equals compara por contenido: addAll ya
        // quita de su sitio viejo los que estén repetidos, incluido el Short actual si sale en la cuadrícula
        List<Video> rest = new ArrayList<>();
        if (playlist.getCurrent() != null && playlist.getAllAfterCurrent() != null) {
            rest.addAll(playlist.getAllAfterCurrent());
            playlist.removeAllAfterCurrent();
        }
        if (mSoundQueue != null) {
            rest.removeAll(mSoundQueue);
        }
        rest.removeAll(videos);
        mSoundQueue = new ArrayList<>(videos);
        playlist.addAll(mSoundQueue);
        playlist.addAll(rest);
        playlist.setCurrent(video);
        // Hasta su primer cuadro se ve su miniatura y no el Short anterior
        expectFirstFrame();
        mPresenter.openVideo(video);
        coverUntilFirstFrame(video);
        mFragment.setPlayWhenReady(true);
    }

    /** Se cierra el reproductor. */
    void release() {
        closeSoundScreen(false);
        mSoundQueue = null;
        cancelCounts();
        mVideoId = null;
        unmute();
    }

    private void enter() {
        mActive = true;
        mRoot.setBackgroundColor(Color.BLACK);
        mSavedResizeMode = mPlayerView.getResizeMode();
        // ZOOM y no FIT: el Short vertical (9:16) es más ancho que la pantalla alta y con FIT quedan franjas negras
        // arriba y abajo (~130 px); así llena el alto y recorta un poco los lados, como la app de YouTube
        mPlayerView.setResizeMode(com.google.android.exoplayer2.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM);
        mPlayerView.setUseController(false);
        mFullscreenButton.setVisibility(View.GONE);
        applyLayout();
        mOverlay.setVisibility(View.VISIBLE);
        startTick();
    }

    private void exit() {
        mActive = false;
        unmute(); // fuera de Shorts el volumen siempre vuelve
        closeSoundScreen(false);
        clearSoundButton();
        mSoundQueue = null;
        cancelCounts();
        mVideoId = null;
        mVolumeButton.setVisibility(View.GONE);
        mFragment.closeComments();
        mFirstFramePending = false;
        resetDrag();
        mHistory.clear();
        mHandler.removeCallbacks(mTick);
        mOverlay.setVisibility(View.GONE);
        Glide.with(mAvatar).clear(mAvatar);
        mRoot.setBackgroundColor(Color.parseColor("#0F0F0F"));
        mPlayerView.setResizeMode(mSavedResizeMode);
        mPlayerView.setUseController(true);
        mFullscreenButton.setVisibility(View.VISIBLE);
        // Vuelve al layout normal según la orientación actual
        mFragment.restoreNormalLayout();
    }

    private void startTick() {
        mHandler.removeCallbacks(mTick);
        if (mActive && mResumed) {
            mHandler.post(mTick);
        }
    }

    private void updateProgress() {
        long duration = mFragment.getDurationMs();
        if (duration > 0) {
            float fraction = Math.min(1f, Math.max(0f, mFragment.getPositionMs() / (float) duration));
            mProgress.setScaleX(fraction);
        }
    }

    private static boolean isEmptyText(CharSequence text) {
        return TextUtils.isEmpty(text) || "null".equals(text.toString());
    }

    private void refresh() {
        Video video = mFragment.getVideo();
        if (video == null) {
            return;
        }

        String title = video.getTitle();
        mTitle.setText(isEmptyText(title) ? null : title);

        boolean hasAuthor = !isEmptyText(video.author);
        mChannel.setText(hasAuthor ? video.author : null);
        mSubscribe.setVisibility(hasAuthor ? View.VISIBLE : View.INVISIBLE);

        // Mismos recursos y criterio que la lista: ON = relleno, OFF = contorno
        bindReaction(mLikeIcon, mLikeCount, mFragment.getButtonState(R.id.action_thumbs_up), video.likeCount, R.string.shorts_like);
        bindReaction(mDislikeIcon, mDislikeCount, mFragment.getButtonState(R.id.action_thumbs_down), video.dislikeCount, R.string.shorts_dislike);

        boolean subscribed = mFragment.getButtonState(R.id.action_subscribe) == PlayerUI.BUTTON_ON;
        mSubscribe.setText(subscribed ? R.string.shorts_subscribed : R.string.shorts_subscribe);
        mSubscribe.setBackgroundResource(subscribed ? R.drawable.bg_pill : R.drawable.bg_shorts_subscribe);
        mSubscribe.setTextColor(subscribed ? Color.parseColor("#AAAAAA") : Color.BLACK);

        if (!TextUtils.isEmpty(mChannelIconUrl)) {
            mAvatar.setVisibility(View.VISIBLE);
            Glide.with(mAvatar)
                    .load(mChannelIconUrl)
                    .override(120, 120)
                    .circleCrop()
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .into(mAvatar);
        } else {
            Glide.with(mAvatar).clear(mAvatar);
            mAvatar.setVisibility(View.GONE);
        }
    }

    private void bindReaction(ImageView icon, TextView count, int state, String text, int fallback) {
        boolean on = state == PlayerUI.BUTTON_ON;
        icon.setImageResource(on ? R.drawable.ic_thumb_up : R.drawable.ic_thumb_up_outline);
        count.setTextColor(on ? Color.WHITE : Color.parseColor("#E6FFFFFF"));
        if (!isEmptyText(text)) {
            count.setText(text);
        } else {
            count.setText(fallback);
        }
    }
}
