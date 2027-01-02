package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.OrientationEventListener;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.AnimationUtils;
import android.view.animation.DecelerateInterpolator;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.fragment.app.Fragment;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.SimpleItemAnimator;

import com.google.android.gms.cast.framework.CastButtonFactory;
import com.google.android.gms.cast.framework.CastContext;
import com.google.android.gms.cast.framework.CastSession;
import com.google.android.gms.cast.framework.SessionManagerListener;
import androidx.mediarouter.app.MediaRouteButton;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.DefaultRenderersFactory;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.google.android.exoplayer2.trackselection.AdaptiveTrackSelection;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;
import com.google.android.exoplayer2.ui.PlayerView;
import com.google.android.exoplayer2.ui.SubtitleView;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.other.SubtitleManager;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemMetadata;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.youtubeapi.service.YouTubeMediaItemService;
import io.reactivex.Observable;
import io.reactivex.disposables.Disposable;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.views.ViewManager;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Playlist;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerUI;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.ChatReceiver;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.SeekBarSegment;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.controller.ExoPlayerController;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.other.ExoPlayerInitializer;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.ExoFormatItem;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.FormatItem;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.TrackSelectorManager;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.versions.renderer.CustomOverridesRenderersFactory;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.versions.selector.RestoreTrackSelector;

import java.io.InputStream;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.listener.PlayerEventListener;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerConstants;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;


/**
 * Reproductor móvil: capa a pantalla completa dentro de MainActivity (antes era PlaybackActivity, una Activity aparte).
 * Equivale a PlaybackActivity + PlaybackFragment (TV), sin Leanback.<br/>
 * Implementa PlaybackView directamente (la plantilla es EmbedPlayerView) y usa el PlayerView estándar de ExoPlayer.<br/>
 * Ciclo de vida copiado de PlaybackFragment: el player se crea en onStart y se libera en onStop (salvo música o «Segundo plano»).
 * Se agrega una sola vez y se esconde (hide) al bajar con música sonando; se quita del todo al cerrar.
 * Un video normal, al bajarlo, queda como cuadro flotante sobre la pantalla principal (estado mMini, ver MiniVideoController).
 * Los métodos de interfaz sin equivalente móvil (sugerencias, chat, overlay de TV...) son no-op.
 */
public class PlaybackFragment extends Fragment implements PlaybackView {
    private static final String TAG = PlaybackFragment.class.getSimpleName();

    private PlayerView mPlayerView;
    private SubtitleManager mSubtitleManager;
    private SimpleExoPlayer mPlayer;
    private ExoPlayerInitializer mPlayerInitializer;
    private ExoPlayerController mExoPlayerController;
    // El vivo ya se puso en el borde al abrirlo
    private boolean mLiveStartDone;
    private PlaybackPresenter mPlaybackPresenter;
    private Video mVideo;
    private boolean mIsEngineBlocked;
    // Controles de la notificación y la pantalla de bloqueo; viven con el player
    private PlaybackSession mSession;

    private RatioFrameLayout mVideoBox;
    private RecyclerView mList;
    private ImageButton mFullscreenButton;
    private PlaybackListAdapter mAdapter;
    // Tras salir de pantalla completa, el bloqueo en vertical se suelta cuando el teléfono está parado (waitForUpright)
    private boolean mReleaseOrientationLock;
    // Solo encendido mientras se espera a que el teléfono esté parado para soltar el bloqueo en vertical
    private OrientationEventListener mUprightListener;
    private ShortsController mShorts;
    private static final float SHORTS_COMMENTS_FRACTION = 0.63f; // alto de la hoja de comentarios sobre un Short
    // Chat en vivo (solo lectura): receptor activo, hoja y si el usuario la cerró con la X
    private ChatReceiver mChatReceiver;
    private ChatAdapter mChatAdapter;
    private View mChatSheet;
    private boolean mChatClosedByUser;
    // Panel de comentarios (solo lectura): sube sobre la lista inferior; el video sigue sonando arriba
    private CommentsSheetLayout mCommentsSheet;
    private CommentsAdapter mCommentsAdapter;
    private RecyclerView mCommentsList;
    private boolean mCommentsOpen;
    private ViewGroup mCommentsHome; // contenedor original del panel (abajo, en vertical)
    private Disposable mCommentsAction;
    // Panel «Más videos» (solo horizontal): columna a la derecha con las sugerencias; el botón vive en los controles
    private View mMoreSheet;
    private RecyclerView mMoreList;
    private PlaybackListAdapter.VideosAdapter mMoreAdapter;
    private boolean mMoreOpen;
    private View mMoreButton;
    private ImageView mMoreThumb;
    private String mMoreThumbUrl; // miniatura ya pedida a Glide: no se vuelve a pedir si no cambia
    private Video mNextVideo;
    // Solo audio (videos de Música): el renderer de video se apaga y la pantalla Canción muestra la carátula
    private boolean mAudioOnly;
    // Selector «Música / Video»: encima de los controles para recibir los toques
    private View mModeSwitch;
    private TextView mModeMusic;
    private TextView mModeVideo;
    private DefaultTrackSelector mTrackSelector;
    // Barra superior del controlador: botón CC (resaltado si hay subtítulos prendidos)
    private ImageButton mCcButton;
    private ImageButton mAutoplayButton;
    // Transmitir (Google Cast): el botón solo se muestra si Play Services y Cast arrancaron bien
    private MediaRouteButton mCastButton;
    private YouTubeCastSender mCastSender;
    private CastContext mCastContext;
    private boolean mCastInitStarted;
    // Video nuevo mandado a la tele: el player local se pausa en cuanto empieza a reproducir
    private boolean mCastPausePending;
    private final SessionManagerListener<CastSession> mCastListener = new SessionManagerListener<CastSession>() {
        @Override public void onSessionStarted(@NonNull CastSession session, @NonNull String sessionId) {
            onCastConnected(session, true);
        }
        @Override public void onSessionResumed(@NonNull CastSession session, boolean wasSuspended) {
            onCastConnected(session, false);
        }
        @Override public void onSessionEnded(@NonNull CastSession session, int error) {
            if (mCastSender != null) mCastSender.detach();
        }
        @Override public void onSessionSuspended(@NonNull CastSession session, int reason) { }
        @Override public void onSessionStarting(@NonNull CastSession session) { }
        @Override public void onSessionStartFailed(@NonNull CastSession session, int error) { }
        @Override public void onSessionEnding(@NonNull CastSession session) {
            // «Terminar transmisión»: se le avisa a la tele que pare (salir de la app no llega aquí)
            if (mCastSender != null) mCastSender.stop();
        }
        @Override public void onSessionResuming(@NonNull CastSession session, @NonNull String sessionId) { }
        @Override public void onSessionResumeFailed(@NonNull CastSession session, int error) { }
    };
    // Raíz del layout del fragmento
    private View mRoot;
    // onDestroy ya corrió (los callbacks tardíos no deben tocar vistas)
    private boolean mDestroyed;
    // Cierre en curso: equivale al isFinishing() de la Activity
    private boolean mClosing;
    // Vista y presenter ya enlazados (un fragmento restaurado por el sistema nunca llega a onCreateView)
    private boolean mBound;
    // El fragmento está resumido y visible (onResume / mostrarse de nuevo); evita repetir onViewResumed
    private boolean mLayerResumed;
    // Atrás: activo solo mientras la capa se ve
    private OnBackPressedCallback mBackCallback;


    private MainActivity host() {
        return (MainActivity) requireActivity();
    }

    private Window window() {
        return requireActivity().getWindow();
    }

    private ViewManager getViewManager() {
        return ViewManager.instance(requireContext());
    }

    /** Ejecuta en el hilo de UI si el fragmento sigue vivo (los callbacks de red pueden llegar tarde). */
    private void runOnUi(Runnable action) {
        Activity activity = getActivity();
        if (activity != null && !mDestroyed) {
            activity.runOnUiThread(action);
        }
    }

    /** Fragmento destruido o cerrándose: no hay nada que actualizar. */
    private boolean isGone() {
        return mDestroyed || mClosing || getActivity() == null;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sInstance = this;
        // Sin animación de ventana (no se recorta): la subida la hace slideIn() sobre la vista, por encima de la barra inferior
        mEnterPending = true;
        mSlop = ViewConfiguration.get(requireContext()).getScaledTouchSlop();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        mRoot = inflater.inflate(R.layout.fragment_playback, container, false);
        mContent = mRoot;
        final Activity activity = requireActivity();

        // El relleno de las barras del sistema lo pone MainActivity en su contenido (y lo quita en horizontal)
        mPlayerView = mRoot.findViewById(R.id.playback_player_view);
        // El SubtitleView propio del PlayerView respeta la posición/alineación de cada cue de YouTube (a veces a la izquierda
        // o con una línea vacía que pinta un rectángulo). Se oculta y se usa otro, alimentado por SubtitleManager, que
        // centra los cues abajo, quita líneas repetidas y aplica el estilo de PlayerData (igual que en TV)
        mPlayerView.getSubtitleView().setVisibility(View.GONE);
        SubtitleView subtitles = new SubtitleView(requireContext());
        mPlayerView.getOverlayFrameLayout().addView(subtitles, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mSubtitleManager = new SubtitleManager(subtitles);
        // Solo los controles se apartan del borde curvo / recorte de cámara (el fondo y el video no se mueven).
        // En vertical el contenido ya lleva padding de barras, así que aquí no se suma nada.
        ViewCompat.setOnApplyWindowInsetsListener(mPlayerView.findViewById(R.id.playback_controls_root), (v, insets) -> {
            if (isLandscape()) {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else {
                v.setPadding(0, 0, 0, 0);
            }
            return insets;
        });
        View controller = mPlayerView.findViewById(com.google.android.exoplayer2.ui.R.id.exo_controller);
        if (controller instanceof com.google.android.exoplayer2.ui.PlayerControlView) {
            LiveBar.attach((com.google.android.exoplayer2.ui.PlayerControlView) controller, mLiveSource);
        }
        mModeSwitch = inflater.inflate(R.layout.view_mode_switch, mPlayerView, false);
        mModeMusic = mModeSwitch.findViewById(R.id.mode_music);
        mModeVideo = mModeSwitch.findViewById(R.id.mode_video);
        mModeMusic.setOnClickListener(v -> setAudioOnly(true));
        mModeVideo.setOnClickListener(v -> setAudioOnly(false));
        mPlayerView.addView(mModeSwitch);
        // En horizontal el selector baja con la barra de estado, igual que los controles
        final int modeMargin = (int) (10 * getResources().getDisplayMetrics().density);
        ViewCompat.setOnApplyWindowInsetsListener(mModeSwitch, (v, insets) -> {
            int top = isLandscape() ? insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()).top : 0;
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
            if (lp.topMargin != modeMargin + top) {
                lp.topMargin = modeMargin + top;
                v.setLayoutParams(lp);
            }
            return insets;
        });
        // En horizontal el selector aparece y se esconde con los controles (solo en el evento, nunca por cuadro)
        mPlayerView.setControllerVisibilityListener(visibility -> {
            updateModeSwitchVisibility();
            if (visibility == View.VISIBLE) {
                updateAutoplayButton();
            }
        });
        mVideoBox = mRoot.findViewById(R.id.playback_video_box);
        mList = mRoot.findViewById(R.id.playback_list);
        // El botón vive dentro del controlador de ExoPlayer: aparece y se esconde con los controles
        mFullscreenButton = mPlayerView.findViewById(R.id.playback_fullscreen);

        mPlaybackPresenter = PlaybackPresenter.instance(activity);
        mAdapter = new PlaybackListAdapter(requireContext(), (int) (160 * getResources().getDisplayMetrics().density), new PlaybackListAdapter.Listener() {
            @Override
            public void onButton(int buttonId, int currentState) {
                if (buttonId == R.id.action_channel) {
                    ChannelOpener.open(getContext(), mVideo, PlaybackFragment.this::leaveForChannel);
                    return;
                }
                mPlaybackPresenter.onButtonClicked(buttonId, currentState);
            }

            @Override
            public void onVideoClicked(Video video) {
                openSuggestion(video);
                // Un capítulo solo salta dentro del video: la lista no se mueve
                if (!video.isChapter) {
                    mList.scrollToPosition(0);
                }
            }

            @Override
            public void onVideoLongClicked(Video video) {
                mPlaybackPresenter.onSuggestionItemLongClicked(video);
            }

            @Override
            public void onCommentsClicked() {
                openComments();
            }

            @Override
            public void onChatClicked() {
                if (mChatReceiver != null) {
                    mChatClosedByUser = false;
                    updateChatSheet();
                } else {
                    // Sin receptor el chat está apagado (PlayerData.isLiveChatEnabled viene falso por defecto): se activa como el botón de TV
                    mPlaybackPresenter.onButtonClicked(R.id.action_chat, PlayerUI.BUTTON_OFF);
                }
            }
        });
        mList.setLayoutManager(new LinearLayoutManager(activity));
        mList.setAdapter(mAdapter);
        // La cabecera se reenlaza varias veces al llegar los datos: sin animación de cambio para que no parpadee
        if (mList.getItemAnimator() instanceof SimpleItemAnimator) {
            ((SimpleItemAnimator) mList.getItemAnimator()).setSupportsChangeAnimations(false);
        }

        mChatSheet = mRoot.findViewById(R.id.live_chat_sheet);
        mChatAdapter = new ChatAdapter();
        RecyclerView chatList = mRoot.findViewById(R.id.live_chat_list);
        chatList.setLayoutManager(new LinearLayoutManager(activity));
        chatList.setAdapter(mChatAdapter);
        chatList.setItemAnimator(null); // mensajes rápidos: sin animaciones
        mRoot.findViewById(R.id.live_chat_close).setOnClickListener(v -> {
            mChatClosedByUser = true; // sigue recibiendo mensajes
            updateChatSheet();
        });

        mCommentsSheet = mRoot.findViewById(R.id.comments_sheet);
        mCommentsHome = (ViewGroup) mCommentsSheet.getParent();
        mCommentsSheet.setOnDragClose(this::closeComments);
        // En horizontal el panel va a la derecha: respeta recortes y barras igual que los controles
        ViewCompat.setOnApplyWindowInsetsListener(mCommentsSheet, (v, insets) -> {
            if (isLandscape()) {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
                v.setPadding(0, bars.top, bars.right, bars.bottom);
            } else {
                v.setPadding(0, 0, 0, 0);
            }
            return insets;
        });
        mCommentsList = mRoot.findViewById(R.id.comments_list);
        mCommentsAdapter = new CommentsAdapter(mRoot.findViewById(R.id.comments_status));
        mCommentsList.setLayoutManager(new LinearLayoutManager(activity));
        mCommentsList.setAdapter(mCommentsAdapter);
        mCommentsList.setItemAnimator(null);
        mCommentsAdapter.setLoadMore(last -> loadCommentsPage(last.getNextCommentsKey()));
        mRoot.findViewById(R.id.comments_close).setOnClickListener(v -> closeComments());

        mMoreSheet = mRoot.findViewById(R.id.more_videos_sheet);
        // Mismo trato de recortes y barras que el panel de comentarios en horizontal
        ViewCompat.setOnApplyWindowInsetsListener(mMoreSheet, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(0, bars.top, bars.right, bars.bottom);
            return insets;
        });
        mMoreList = mRoot.findViewById(R.id.more_videos_list);
        mMoreAdapter = mAdapter.new VideosAdapter(video -> {
            closeMore();
            openSuggestion(video);
        });
        mMoreList.setLayoutManager(new LinearLayoutManager(activity));
        mMoreList.setAdapter(mMoreAdapter);
        mMoreList.setItemAnimator(null);
        mRoot.findViewById(R.id.more_videos_close).setOnClickListener(v -> closeMore());

        mFullscreenButton.setOnClickListener(v -> toggleFullscreen());
        // Barra superior: salir (igual que atrás), CC y ajustes. Viven en el controlador, así que se esconden con él
        // y en Shorts / pantalla de música (controlador apagado) no aparecen
        mPlayerView.findViewById(R.id.playback_close).setOnClickListener(v -> handleBack());
        mTitleBox = mPlayerView.findViewById(R.id.playback_title_box);
        mTitleText = mPlayerView.findViewById(R.id.playback_title);
        mActionsRow = mPlayerView.findViewById(R.id.playback_actions_row);
        mMoreButton = mPlayerView.findViewById(R.id.playback_more_videos);
        mMoreThumb = mPlayerView.findViewById(R.id.playback_more_videos_thumb);
        mMoreButton.setOnClickListener(v -> openMore());
        mActLike = mPlayerView.findViewById(R.id.playback_act_like);
        mActDislike = mPlayerView.findViewById(R.id.playback_act_dislike);
        mActComments = mPlayerView.findViewById(R.id.playback_act_comments);
        mActLike.setOnClickListener(v -> mPlaybackPresenter.onButtonClicked(R.id.action_thumbs_up, mAdapter.getButtonState(R.id.action_thumbs_up)));
        mActDislike.setOnClickListener(v -> mPlaybackPresenter.onButtonClicked(R.id.action_thumbs_down, mAdapter.getButtonState(R.id.action_thumbs_down)));
        mActComments.setOnClickListener(v -> openComments());
        mPlayerView.findViewById(R.id.playback_act_save).setOnClickListener(v -> mPlaybackPresenter.onButtonClicked(R.id.action_playlist_add, PlayerUI.BUTTON_OFF));
        mPlayerView.findViewById(R.id.playback_act_share).setOnClickListener(v -> mPlaybackPresenter.onButtonClicked(R.id.action_share, PlayerUI.BUTTON_OFF));
        // «⋯»: hoja inferior móvil (en español) con lo que sirve en el celular; el menú TV cubre toda la pantalla
        mPlayerView.findViewById(R.id.playback_act_more).setOnClickListener(v -> showMoreSheet());
        mChannelText = mPlayerView.findViewById(R.id.playback_channel);
        mCcButton = mPlayerView.findViewById(R.id.playback_cc);
        mCcButton.setOnClickListener(v -> toggleSubtitles());
        mAutoplayButton = mPlayerView.findViewById(R.id.playback_autoplay);
        mAutoplayButton.setOnClickListener(v -> toggleAutoplay());
        mCastButton = mPlayerView.findViewById(R.id.playback_cast);
        // Su ícono (18 de 24dp de alto) no se estira al botón y sale a la densidad del sistema, no a la que impone
        // la app: la escala se calcula para que mida 25dp como los vecinos en cualquier teléfono
        DisplayMetrics metrics = mPlayerView.getResources().getDisplayMetrics();
        float castScale = 25f / 18f * metrics.density * DisplayMetrics.DENSITY_DEFAULT / metrics.densityDpi;
        mCastButton.setScaleX(castScale);
        mCastButton.setScaleY(castScale);
        mPlayerView.findViewById(R.id.playback_settings).setOnClickListener(v -> new PlayerSettingsSheet(this, this::refreshCcButton).show());
        mShorts = new ShortsController(this, (ViewGroup) mRoot, mPlayerView, mVideoBox, mList, mFullscreenButton);
        mMiniVideo = new MiniVideoController(this, mRoot, mPlayerView, mVideoBox);
        setupDoubleTapSeek(activity);
        applyLayoutForOrientation(isLandscape());

        mPlayerInitializer = new ExoPlayerInitializer(activity);
        mPlaybackPresenter.setView(this);
        mExoPlayerController = new ExoPlayerController(activity, interceptSongEnd(mPlaybackPresenter));
        // Igual que TV: onViewInitialized inicia los controladores
        mPlaybackPresenter.onViewInitialized();
        mBound = true;

        // Android 13+: sin este permiso la notificación (y los controles de la pantalla de bloqueo) no se muestran
        if (Build.VERSION.SDK_INT >= 33
                && activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        return mRoot;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        // Se registra después de los callbacks de BrowseFragment, así que atiende primero; solo activo con la capa visible
        mBackCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                handleBack();
            }
        };
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), mBackCallback);
        markVisible(true);
    }

    @Override
    public void onStart() {
        super.onStart();

        if (mEnterPending && !isHidden()) {
            slideIn();
        }

        if (mPlayer != null) {
            // Volvió de segundo plano con el player vivo: no se crea otro ni se reinicia el video.
            // PlayerView sigue enlazado al player y su superficie se recrea sola.
            mIsEngineBlocked = false;
            setVideoRendererOff(false);
            mPlaybackPresenter.setView(this);
            return;
        }
        initializePlayer();
    }

    @Override
    public void onStop() {
        super.onStop();
        if (!mBound) {
            return;
        }

        // Música: siempre sigue sonando. Video normal: solo con «Segundo plano» activado en la tuerca.
        Activity activity = getActivity();
        boolean finishing = mClosing || activity == null || activity.isFinishing();
        if (mPlayer != null && !finishing && (mMusicSession || MobilePlaybackService.isVideoBackgroundEnabled(requireContext()))) {
            mIsEngineBlocked = true;
            // «Segundo plano» con video normal: en segundo plano no se ve, así que no se baja video
            if (!mMusicSession) {
                setVideoRendererOff(true);
            }
        }
        if (!mIsEngineBlocked) {
            releasePlayer();
            MobilePlaybackService.stop(requireContext());
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (mBound && !isHidden()) {
            layerResumed();
        }
        if (mMiniVideo != null) {
            mMiniVideo.setResumed(true);
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        if (mMiniVideo != null) {
            mMiniVideo.setResumed(false);
        }
        layerPaused();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        if (mSong != null) {
            mSong.release();
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mDestroyed = true;
        stopWaitingUpright();
        if (mMiniVideo != null) {
            mMiniVideo.cancel();
            mMiniVideo.stop();
        }
        if (mCastContext != null) {
            mCastContext.getSessionManager().removeSessionManagerListener(mCastListener, CastSession.class);
        }
        if (mCastSender != null) {
            mCastSender.detach();
        }
        RxHelper.disposeActions(mCommentsAction);
        if (mShorts != null) {
            mShorts.release();
        }
        MiniPlayerView.setCovered(false);
        if (mVelocity != null) {
            mVelocity.recycle();
            mVelocity = null;
        }
        if (sInstance == this) {
            sInstance = null;
        }

        // Lo que hacía onDestroy de la Activity; idempotente (finishReally ya pudo hacerlo)
        endMusicSession();
        releasePlayer();
        Context context = getContext();
        if (context != null) {
            MobilePlaybackService.stop(context);
        }
        if (mBound) {
            mBound = false;
            markVisible(false);
            mPlaybackPresenter.onViewDestroyed();
        }
    }

    // ---- Capa visible / escondida ----

    /** Pasa a verse (true) o a esconderse (false): ventana, ViewManager y atrás. Idempotente. */
    private void markVisible(boolean visible) {
        if (mBackCallback != null) {
            mBackCallback.setEnabled(visible);
        }
        ViewManager.instance(requireContext().getApplicationContext()).setOverlayShown(PlaybackView.class, visible);
        Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        if (visible) {
            // Mientras se reproduce, la pantalla no se apaga
            window().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            // La pantalla principal vuelve a su estado: barras visibles, recorte por defecto, orientación libre
            window().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (!activity.isFinishing()) {
                if (Build.VERSION.SDK_INT >= 28) {
                    window().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
                    window().setAttributes(window().getAttributes());
                }
                MobileActivity.restoreSystemBars(activity);
                activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                mReleaseOrientationLock = false;
                stopWaitingUpright();
            }
        }
    }

    /** Lo que hacía onResume de la Activity. */
    private void layerResumed() {
        if (mLayerResumed) {
            return;
        }
        mLayerResumed = true;
        applyBarsForOrientation();

        mHidden = false;
        applyResizeSetting(); // por si se cambió en Ajustes mientras la capa estaba oculta
        mPlaybackPresenter.onViewResumed();
        mShorts.onResume();
        if (mReleaseOrientationLock && !isLandscape()) {
            waitForUpright();
        }
        initCast();
    }

    /**
     * Ajuste del video elegido en Ajustes (PlayerData: Ajustar / Rellenar / Zoom). :common solo lo aplica en
     * PlayerUIController#onInit, que el reproductor móvil no dispara, por eso se hace aquí.
     * Con un Short a pantalla completa manda su ZOOM temporal (ShortsController guarda y restaura el modo).
     */
    private void applyResizeSetting() {
        if (mPlayerView != null && (mShorts == null || !mShorts.isActive())) {
            mPlayerView.setResizeMode(PlayerData.instance(requireContext()).getResizeMode());
        }
    }

    /** Lo que hacía onPause de la Activity. */
    private void layerPaused() {
        if (!mLayerResumed) {
            return;
        }
        mLayerResumed = false;
        stopWaitingUpright(); // sin sensor en segundo plano; layerResumed lo vuelve a encender

        mPlaybackPresenter.onViewPaused();
        mShorts.onPause();
    }

    /** MainActivity la muestra o la esconde con show()/hide(). */
    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (!mBound) {
            return;
        }
        if (hidden) {
            mHidden = true;
            layerPaused();
            markVisible(false);
            // Equivale al onStop de antes (la música sigue en segundo plano)
            if (mPlayer != null && mMusicSession) {
                mIsEngineBlocked = true;
            }
        } else {
            // Equivale a abrir desde el mini reproductor: el player sigue vivo, solo se muestra y sube
            mHidden = false;
            mIsEngineBlocked = false;
            mPlaybackPresenter.setView(this);
            resetContent();
            markVisible(true);
            applyLayoutForOrientation(isLandscape());
            if (!isLandscape()) {
                // Escondido en horizontal y girado: onConfigurationChanged no lo vio, el padding de los controles se quita aquí
                mPlayerView.findViewById(R.id.playback_controls_root).setPadding(0, 0, 0, 0);
            }
            updateChatSheet();
            updateAudioOnlyUi();
            slideIn(true);
            if (sOpenQueueOnShow) {
                sOpenQueueOnShow = false;
                // Tras la subida desde la barrita (280 ms): abierta antes, el morph la desvanecería
                mContent.postDelayed(() -> {
                    if (mSong != null && !mHidden) {
                        mSong.openQueue();
                    }
                }, 330);
            }
            if (isResumed()) {
                layerResumed();
            }
        }
    }

    /**
     * Notificación descartada en pausa con el reproductor escondido: la música se da por cerrada y desaparece
     * también el mini reproductor. Si el reproductor está a la vista no se toca.
     */
    static void closeIfHidden() {
        if (sInstance != null && sInstance.mHidden) {
            sInstance.finishReally();
        }
    }

    /** Igual que TV: finish() cierra el reproductor. */
    public void finish() {
        finishReally();
    }

    /**
     * Cierra el reproductor: termina la música, libera el player y quita el fragmento. Si estaba visible, MainActivity
     * trae de vuelta la pantalla de la que se vino (Búsqueda, Canal) como hacía el finish de la Activity.
     */
    public void finishReally() {
        if (mClosing) {
            return;
        }
        mClosing = true;
        endMusicSession(); // salir del reproductor termina la sesión de Música
        if (mShorts != null) {
            mShorts.release(); // corta los contadores y devuelve el volumen
        }
        // Cerrar desde el cuadro no debe traer otra pantalla ni mandar la app a segundo plano: ya se está en la principal
        boolean wasVisible = !mHidden && !mMini;
        releasePlayer();
        Context context = getContext();
        if (context != null) {
            MobilePlaybackService.stop(context); // sale la notificación
        }
        if (mPlaybackPresenter != null) {
            mPlaybackPresenter.onFinish();
        }
        if (getActivity() instanceof MainActivity) {
            host().closePlayer(wasVisible);
        }
    }

    /**
     * En vertical las barras quedan visibles (MobileActivity ya pone padding con los insets, así los controles
     * no quedan bajo la barra de navegación). En horizontal: inmersivo como YouTube, las barras
     * se esconden y reaparecen al deslizar desde el borde; al aparecer, el padding de MobileActivity
     * mueve los controles para que no queden tapados.
     */
    @SuppressWarnings("deprecation")
    private void applyBarsForOrientation() {
        if (mMini) {
            return; // en el cuadro mandan las barras de la pantalla principal (onNewIntent pausa y resume esta capa)
        }
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;

        // El video usa también la zona del recorte de cámara solo en horizontal
        if (Build.VERSION.SDK_INT >= 28) {
            window().getAttributes().layoutInDisplayCutoutMode = landscape
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
            window().setAttributes(window().getAttributes());
        }

        if (!landscape) {
            return; // MobileActivity ya las dejó visibles
        }

        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = window().getInsetsController();
            // Sin esto el sistema reserva el espacio de las barras ocultas
            window().setDecorFitsSystemWindows(false);
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.systemBars());
            }
        } else {
            window().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    private boolean isLandscape() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    /**
     * Horizontal: solo el video a pantalla completa. Vertical: video 16:9 y lista debajo.
     */
    private void applyLayoutForOrientation(boolean landscape) {
        if (mShorts != null && mShorts.isActive()) {
            if (mTitleBox != null) {
                mTitleBox.setVisibility(View.GONE);
            }
            if (mActionsRow != null) {
                mActionsRow.setVisibility(View.GONE);
                liftBottomControls(false);
            }
            updateMoreButton();
            updateAutoplayButton();
            closeComments(); // al girar se cierran
            mShorts.applyLayout(); // modo Shorts: siempre a pantalla completa
            mShorts.coverUntilFirstFrame(mVideo); // girando antes del primer cuadro: applyLayout quitó el tapado
            return;
        }
        if (mTitleBox != null) {
            mTitleBox.setVisibility(landscape ? View.VISIBLE : View.GONE);
        }
        if (mActionsRow != null) {
            mActionsRow.setVisibility(landscape ? View.VISIBLE : View.GONE);
            liftBottomControls(landscape);
        }
        updateFullscreenTitle();
        updateMoreButton();
        mList.setVisibility(landscape ? View.GONE : View.VISIBLE);
        mVideoBox.setRatioEnabled(!landscape);
        ViewGroup.LayoutParams params = mVideoBox.getLayoutParams();
        params.height = landscape ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT;
        mVideoBox.setLayoutParams(params);
        mFullscreenButton.setImageResource(landscape ? R.drawable.ic_fullscreen_exit : R.drawable.ic_fullscreen);
    }

    /** Título y canal de la barra superior en pantalla completa; solo setText si cambió (no corre por cuadro). */
    private void updateFullscreenTitle() {
        if (mTitleText == null || mChannelText == null) {
            return;
        }
        String title = mTitle != null ? mTitle : (mVideo != null ? mVideo.getTitle() : null);
        String channel = mVideo != null ? mVideo.getAuthor() : null;
        if (!TextUtils.equals(mTitleText.getText(), title == null ? "" : title)) {
            mTitleText.setText(title);
        }
        if (!TextUtils.equals(mChannelText.getText(), channel == null ? "" : channel)) {
            mChannelText.setText(channel);
        }
        updateFullscreenActions();
    }

    /** En horizontal el tiempo, la barra y fullscreen suben para dejar la fila de íconos debajo de la barra (solo translationY, sin relayout). */
    private void liftBottomControls(boolean lift) {
        float dy = lift ? -62 * getResources().getDisplayMetrics().density : 0f;
        mPlayerView.findViewById(R.id.playback_time_box).setTranslationY(dy);
        mPlayerView.findViewById(com.google.android.exoplayer2.ui.R.id.exo_progress).setTranslationY(dy);
        mFullscreenButton.setTranslationY(dy);
    }

    /** Estado de la fila de íconos: comentarios ocultos en vivos/próximos; me gusta / no me gusta rellenos si están activos. */
    private void updateFullscreenActions() {
        if (!isAdded()) {
            return; // toques repetidos: onNewVideo puede llegar con el fragmento ya desprendido
        }
        updateAutoplayButton();
        if (mActionsRow == null) {
            return;
        }
        boolean comments = mVideo != null && !mVideo.isLive && !mVideo.isUpcoming;
        mActComments.setVisibility(comments ? View.VISIBLE : View.GONE);
        boolean like = mAdapter.getButtonState(R.id.action_thumbs_up) == PlayerUI.BUTTON_ON;
        boolean dislike = mAdapter.getButtonState(R.id.action_thumbs_down) == PlayerUI.BUTTON_ON;
        if (like != mActLikeOn || mActLike.getDrawable() == null || mActLike.getTag() == null) {
            mActLikeOn = like;
            mActLike.setTag(Boolean.TRUE);
            mActLike.setImageResource(like ? R.drawable.ic_thumb_up : R.drawable.ic_thumb_up_outline);
        }
        if (dislike != mActDislikeOn || mActDislike.getTag() == null) {
            mActDislikeOn = dislike;
            mActDislike.setTag(Boolean.TRUE);
            mActDislike.setImageResource(dislike ? R.drawable.ic_thumb_up : R.drawable.ic_thumb_up_outline);
        }
    }

    /**
     * Interruptor de reproducción automática: en horizontal y vertical, donde el ajuste aplica (ver stopAfterVideo: no en
     * Shorts ni Música). Se refresca al cambiar de video, de orientación o al mostrar los controles; nunca por cuadro.
     */
    private void updateAutoplayButton() {
        updateCastButton();
        if (mAutoplayButton == null || !isAdded()) {
            return;
        }
        boolean show = mVideo != null && !mMusicSession && !mVideo.isShorts && !mVideo.belongsToMusic()
                && (mShorts == null || !mShorts.isActive());
        mAutoplayButton.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            // Se relee el ajuste por si se cambió en Ajustes
            mAutoplayButton.setImageResource(DataSaver.isAutoplayEffective(requireContext())
                    ? R.drawable.ic_autoplay_on : R.drawable.ic_autoplay_off);
        }
    }

    /** Transmitir: visible en vertical y horizontal, no en Shorts (y solo si Cast arrancó; sin aparatos en la red el botón se oculta solo). */
    private void updateCastButton() {
        if (mCastButton == null || mCastContext == null) {
            return;
        }
        boolean show = mVideo != null && !mVideo.isShorts && (mShorts == null || !mShorts.isActive());
        int vis = show ? View.VISIBLE : View.GONE;
        if (mCastButton.getVisibility() != vis) {
            mCastButton.setVisibility(vis);
        }
    }

    /** Arranca Google Cast una vez, sin bloquear la UI; si el teléfono no tiene Play Services el botón queda oculto. */
    private void initCast() {
        if (mCastInitStarted || mCastButton == null) {
            return;
        }
        mCastInitStarted = true;
        try {
            mCastSender = new YouTubeCastSender(requireContext());
            CastContext.getSharedInstance(requireContext().getApplicationContext(), mCastSender.executor())
                    .addOnSuccessListener(ctx -> {
                        if (mDestroyed) {
                            return;
                        }
                        try {
                            CastButtonFactory.setUpMediaRouteButton(requireContext().getApplicationContext(), mCastButton);
                            mCastContext = ctx;
                            ctx.getSessionManager().addSessionManagerListener(mCastListener, CastSession.class);
                            CastSession current = ctx.getSessionManager().getCurrentCastSession();
                            if (current != null && current.isConnected()) {
                                onCastConnected(current, false);
                            }
                            updateCastButton();
                        } catch (Exception e) {
                            Log.e(TAG, "Cast no disponible: " + e);
                        }
                    })
                    .addOnFailureListener(e -> Log.e(TAG, "Cast no disponible: " + e));
        } catch (Throwable e) {
            Log.e(TAG, "Cast no disponible: " + e);
        }
    }

    /** Sesión Cast lista. Si la inició el usuario ahora (send), manda el video actual con su posición. */
    private void onCastConnected(CastSession session, boolean send) {
        if (mCastSender == null) {
            return;
        }
        mCastSender.attach(session);
        if (send && mVideo != null && mPlayer != null) {
            castCurrentVideo(mPlayer.getCurrentPosition() / 1000, false);
        }
    }

    private void castCurrentVideo(long positionSec, boolean newVideo) {
        if (mVideo == null || mVideo.videoId == null || mCastSender == null) {
            return;
        }
        CastSession session = mCastContext != null ? mCastContext.getSessionManager().getCurrentCastSession() : null;
        final String device = session != null && session.getCastDevice() != null ? session.getCastDevice().getFriendlyName() : "";
        if (newVideo) {
            mCastPausePending = true; // el player local aún no arrancó: se pausa al llegar a READY
        } else if (mPlayer != null) {
            mPlayer.setPlayWhenReady(false);
        }
        mCastSender.play(mVideo.videoId, positionSec, ok -> {
            if (mDestroyed || getContext() == null) {
                return;
            }
            Toast.makeText(getContext(), ok ? getString(R.string.player_cast_started, device) : getString(R.string.player_cast_failed),
                    Toast.LENGTH_SHORT).show();
            if (!ok) {
                mCastPausePending = false;
                Log.e(TAG, "No se pudo transmitir " + mVideo.videoId);
            }
        });
    }

    private void toggleAutoplay() {
        boolean on = !DataSaver.isAutoplayEffective(requireContext());
        if (DataSaver.isActive(requireContext())) {
            // Con datos móviles el cambio vale hasta cerrar la app y no toca el ajuste guardado
            MobileSettings.setDataAutoplayOn(on);
        } else {
            MobileSettings.setAutoplayEnabled(requireContext(), on);
        }
        updateAutoplayButton();
        Toast.makeText(requireContext(), on ? R.string.player_autoplay_on : R.string.player_autoplay_off, Toast.LENGTH_SHORT).show();
    }

    /** Lo llama ShortsController al salir del modo Shorts. */
    void restoreNormalLayout() {
        applyLayoutForOrientation(isLandscape());
    }

    /**
     * La hoja se ve solo con receptor, en vertical, sin Shorts y si el usuario no la cerró.
     * En horizontal se oculta y al volver a vertical reaparece (mChatClosedByUser no cambia).
     */
    /**
     * Deja libre la pantalla para la lista del canal, que vive en MainActivity debajo de esta capa. Música baja al mini
     * reproductor y sigue sonando; un video se cierra (el cuadro flotante es solo del gesto de bajar). Si estaba en
     * horizontal, vuelve a vertical.
     */
    private void leaveForChannel() {
        if (isLandscape()) {
            exitFullscreen();
        }
        if (mMusicSession && mPlayer != null) {
            hideToMiniBar();
        } else {
            finishReally();
        }
    }

    /** Abre «Descargas» debajo de esta capa y baja el reproductor: la música sigue en la barrita. */
    private void openDownloads() {
        if (!(getActivity() instanceof MainActivity)) {
            return;
        }
        ((MainActivity) getActivity()).openDownloads();
        if (isLandscape()) {
            leaveForChannel(); // como «Ir al artista»: vuelve a vertical y baja sin animación
        } else {
            minimize();
        }
    }

    /** Hoja del «⋯»: ir al canal, (des)suscribirse y, si el video lo permite, «No me interesa». */
    private void showMoreSheet() {
        final Video video = mVideo;
        if (video == null || getContext() == null) {
            return;
        }
        final Context c = getContext();
        final int subState = mAdapter.getButtonState(R.id.action_subscribe);
        final ListMenuSheet sheet = new ListMenuSheet().compact()
                .add(R.drawable.ic_account, c.getString(R.string.mobile_menu_go_channel),
                        () -> ChannelOpener.open(c, video, this::leaveForChannel))
                .add(subState == PlayerUI.BUTTON_ON ? R.drawable.ic_check : R.drawable.ic_accounts_plus,
                        c.getString(subState == PlayerUI.BUTTON_ON ? R.string.mobile_menu_unsubscribe : R.string.shorts_subscribe),
                        () -> mPlaybackPresenter.onButtonClicked(R.id.action_subscribe, subState));
        if (SongMenuSheet.isSigned() && SongMenuSheet.canMarkNotInterested(video)) {
            sheet.add(R.drawable.ic_block, c.getString(R.string.mobile_menu_not_interested),
                    () -> SongMenuSheet.markNotInterested(c, video));
        }
        sheet.show(c, video.getTitle(), video.getAuthor(), video.getCardImageUrl());
    }

    /**
     * Botón «Más videos»: solo en horizontal normal y con algo que mostrar (siguiente video o, si no, la primera sugerencia).
     * La miniatura se pide a Glide solo si cambió la URL; no corre por cuadro ni al aparecer los controles.
     */
    private void updateMoreButton() {
        if (mMoreButton == null || !isAdded()) {
            return;
        }
        Video v = mNextVideo != null ? mNextVideo : mAdapter.getFirstSuggestion();
        boolean show = v != null && isLandscape() && !(mShorts != null && mShorts.isActive());
        int vis = show ? View.VISIBLE : View.GONE;
        if (mMoreButton.getVisibility() != vis) {
            mMoreButton.setVisibility(vis);
        }
        String url = show ? v.getCardImageUrl() : null;
        if (!TextUtils.equals(url, mMoreThumbUrl)) {
            mMoreThumbUrl = url;
            if (url != null) {
                Glide.with(mMoreThumb).load(url).override(144, 81).centerCrop().diskCacheStrategy(DiskCacheStrategy.ALL).into(mMoreThumb);
            } else {
                Glide.with(mMoreThumb).clear(mMoreThumb);
            }
        }
    }

    /** Siguiente video (o la primera sugerencia): lo usa el modo Shorts para mostrar su miniatura al arrastrar. */
    Video getNextVideoOrFirstSuggestion() {
        return mNextVideo != null ? mNextVideo : mAdapter.getFirstSuggestion();
    }

    private void openMore() {
        if (mMoreOpen) {
            return;
        }
        closeComments(); // un solo panel a la vez
        mMoreOpen = true;
        mMoreAdapter.sync();
        updateMoreSheet();
    }

    private void closeMore() {
        if (!mMoreOpen) {
            return;
        }
        mMoreOpen = false;
        mMoreAdapter.clear();
        updateMoreSheet();
    }

    /** Panel a la derecha (mismo ancho que comentarios) y el video se achica; al salir de horizontal o entrar a Shorts se cierra. */
    private void updateMoreSheet() {
        if (mMoreOpen && (!isLandscape() || (mShorts != null && mShorts.isActive()))) {
            mMoreOpen = false;
            mMoreAdapter.clear();
        }
        if (mMoreOpen) {
            int w = sideWidthPx();
            ViewGroup.LayoutParams lp = mMoreSheet.getLayoutParams();
            if (lp.width != w) {
                lp.width = w;
                mMoreSheet.setLayoutParams(lp);
            }
            mMoreSheet.requestApplyInsets();
        }
        mMoreSheet.setVisibility(mMoreOpen ? View.VISIBLE : View.GONE);
        applySideMargin();
    }

    private int sideWidthPx() {
        // screenWidthDp sí está al día al girar (widthPixels todavía trae el valor de vertical)
        return (int) (Math.min(getResources().getConfiguration().screenWidthDp * 0.4f, 380f) * getResources().getDisplayMetrics().density);
    }

    /** El video deja libre la columna lateral mientras haya un panel (comentarios o más videos) abierto en horizontal. */
    private void applySideMargin() {
        boolean side = !mMini && isLandscape() && (mCommentsOpen || mMoreOpen); // en Shorts «Más videos» ya se cerró
        int margin = side ? sideWidthPx() : 0;
        ViewGroup.MarginLayoutParams videoLp = (ViewGroup.MarginLayoutParams) mVideoBox.getLayoutParams();
        if (videoLp.rightMargin != margin) {
            videoLp.rightMargin = margin;
            mVideoBox.setLayoutParams(videoLp);
        }
    }

    boolean isCommentsOpen() {
        return mCommentsOpen;
    }

    /** Abre el panel y carga los comentarios del video actual (metadata para la clave, luego la primera tanda). */
    void openComments() {
        Video video = mVideo;
        if (video == null || video.videoId == null || video.isLive || video.isUpcoming || mCommentsOpen) {
            return;
        }

        closeMore(); // un solo panel a la vez
        mCommentsOpen = true;
        mCommentsAdapter.reset();
        updateCommentsSheet();

        RxHelper.disposeActions(mCommentsAction);
        Observable<MediaItemMetadata> metadata = video.mediaItem != null
                ? YouTubeMediaItemService.instance().getMetadataObserve(video.mediaItem)
                : YouTubeMediaItemService.instance().getMetadataObserve(video.videoId, video.getPlaylistId(), video.playlistIndex, video.playlistParams);
        mCommentsAction = metadata.subscribe(
                m -> {
                    if (mCommentsOpen && m.getCommentsKey() != null) {
                        loadCommentsPage(m.getCommentsKey());
                    } else {
                        mCommentsList.post(() -> mCommentsAdapter.addGroup(null)); // comentarios desactivados
                    }
                },
                error -> mCommentsList.post(() -> mCommentsAdapter.addGroup(null)));
    }

    private void loadCommentsPage(String key) {
        RxHelper.disposeActions(mCommentsAction);
        mCommentsAction = YouTubeServiceManager.instance().getCommentsService().getCommentsObserve(key).subscribe(
                group -> mCommentsList.post(() -> mCommentsAdapter.addGroup(group)),
                error -> mCommentsList.post(() -> mCommentsAdapter.addGroup(null)));
    }

    /** Cierra el panel y suelta la descarga y las filas; no toca el player. */
    void closeComments() {
        if (!mCommentsOpen) {
            return;
        }
        mCommentsOpen = false;
        RxHelper.disposeActions(mCommentsAction);
        mCommentsAdapter.reset();
        updateCommentsSheet();
    }

    private void updateCommentsSheet() {
        // En el cuadro no se ven (acostado el panel saldría a un costado); al agrandar vuelven
        boolean show = mCommentsOpen && !mMini;
        boolean side = show && isLandscape();
        // Short en vertical: hoja desde abajo por encima de su capa (la lista está escondida), con el video visible arriba
        boolean overShorts = show && !side && mShorts != null && mShorts.isActive();
        // Horizontal: columna a la derecha (hija de la raíz) y el video se achica para no quedar debajo.
        // Vertical: de vuelta en su sitio, sobre la lista. Solo se reubica si cambió, nunca por cuadro
        ViewGroup want = side || overShorts ? (ViewGroup) mRoot : mCommentsHome;
        int width = side ? sideWidthPx() : ViewGroup.LayoutParams.MATCH_PARENT;
        int height = overShorts ? Math.round(mRoot.getHeight() * SHORTS_COMMENTS_FRACTION) : ViewGroup.LayoutParams.MATCH_PARENT;
        ViewGroup.LayoutParams current = mCommentsSheet.getLayoutParams();
        if (mCommentsSheet.getParent() != want || current.width != width || current.height != height) {
            if (mCommentsSheet.getParent() != null) {
                ((ViewGroup) mCommentsSheet.getParent()).removeView(mCommentsSheet);
            }
            if (side) {
                mCommentsSheet.setBackgroundColor(0xFF212121);
            } else {
                mCommentsSheet.setBackgroundResource(R.drawable.bg_chat_sheet);
            }
            want.addView(mCommentsSheet, new FrameLayout.LayoutParams(width, height,
                    side ? Gravity.END : overShorts ? Gravity.BOTTOM : Gravity.NO_GRAVITY));
            mCommentsSheet.requestApplyInsets();
        }
        mCommentsSheet.reset(); // al abrir, cerrar o girar no debe quedar corrida
        mCommentsSheet.setDragEnabled(!isLandscape());
        mCommentsSheet.setVisibility(show ? View.VISIBLE : View.GONE);
        applySideMargin();
    }

    private void updateChatSheet() {
        boolean show = mChatReceiver != null && !mChatClosedByUser && !isLandscape() && !(mShorts != null && mShorts.isActive());
        mChatSheet.setVisibility(show ? View.VISIBLE : View.GONE);
        mAdapter.setChatSheetShown(show);
        updateCommentsSheet(); // mismas condiciones de pantalla que el chat
        if (mMoreSheet != null) {
            updateMoreSheet(); // al girar a vertical se cierra
        }
    }

    /**
     * El Video que llega al reproductor ya no conserva su grupo (belongsToMusic() da falso aunque se abra desde Música),
     * por eso BrowseFragment anota de dónde se abrió: sOpenedFromMusic dice si fue la sección Música y sOriginFresh que
     * hay una apertura nueva sin consumir. Los videos que se tocan dentro del reproductor no pasan por BrowseFragment,
     * así que la sesión de Música (mMusicSession) se decide solo con la primera apertura y dura hasta salir.
     */
    /**
     * Prueba de radio automática: en sesión de Música el video se abre con la lista Mix (RD + id), así Watch Next
     * devuelve las canciones del Mix y «siguiente» avanza por ellas. Solo si el video no trae ya una lista.
     */
    /**
     * true si el playlistId es una radio/mix infinito (RD + videoId, RDAMVM, RDEM, RDMM, RDTMAK...). Todo lo que empieza
     * con "RD" lo es, salvo RDCLAK5uy_ y RDTMAK5uy_ (Replay Mix y similares): son listas curadas de YouTube Music,
     * finitas, y se tratan como una PL.
     */
    static boolean isRadioListId(String listId) {
        return listId != null && listId.startsWith("RD")
                && !listId.startsWith("RDCLAK5uy_") && !listId.startsWith("RDTMAK5uy_");
    }

    static void applyMusicMix(Video video) {
        if (video != null && video.playlistId == null && video.videoId != null) {
            video.playlistId = "RD" + video.videoId;
        }
    }

    private void openSuggestion(Video video) {
        if (mMusicSession && !video.isChapter) {
            applyMusicMix(video);
        }
        mPlaybackPresenter.onSuggestionItemClicked(video);
    }

    static boolean sOpenedFromMusic;
    static boolean sOriginFresh;
    // «Ir a Siguientes»: al mostrarse el reproductor desde la barrita, abre la hoja Siguientes
    private static boolean sOpenQueueOnShow;

    /** ¿Hay una sesión de Música sonando (o en pausa) que se pueda abrir? */
    static boolean isMusicActive() {
        PlaybackFragment f = sInstance;
        return f != null && f.isAdded() && f.mMusicSession && f.mPlayer != null;
    }

    /** Cambió la cola del usuario desde fuera (menú ⋮): con la hoja Siguientes abierta, se ve al momento. */
    static void onUserQueueChanged() {
        PlaybackFragment f = sInstance;
        if (f != null && f.isAdded() && f.mSong != null) {
            f.mSong.refreshSheet();
        }
    }

    /** Trae el reproductor de Música al frente con la hoja Siguientes abierta (como tocar la barrita y luego «Siguientes»). */
    static void openMusicQueue(Context context) {
        if (!isMusicActive()) {
            return;
        }
        sOpenQueueOnShow = true;
        ViewManager.instance(context).startView(PlaybackView.class);
        if (context instanceof android.app.Activity) {
            ((android.app.Activity) context).overridePendingTransition(R.anim.hold, R.anim.hold); // la subida la hace el reproductor
        }
    }
    /** Lista completa que ChannelUploadsFragment deja al abrir un tema desde Música; setVideo la toma y la pone en null. */
    static List<Video> sPendingSongList;
    static String sPendingSongListId;
    /** Grupo con la clave de la página siguiente, si la lista no terminó de paginar; se consume junto a sPendingSongList. */
    static MediaGroup sPendingSongGroup;
    private static final int SONG_MAX_PAGES = 40;
    // Páginas seguidas sin ningún tema nuevo tras las que se da por terminada la carga
    private static final int SONG_MAX_EMPTY_PAGES = 3;
    // Carga en segundo plano de las páginas que faltan de mSongList; una sola suscripción a la vez
    private Disposable mSongPager;
    private boolean mMusicSession;
    // Instancia viva (para cerrarla desde la notificación) y si está escondida con la música sonando (atrás en Música)
    private static PlaybackFragment sInstance;
    private boolean mHidden;
    // Vista raíz que se arrastra y se anima al minimizar; mLeaving = animación de salida en curso (se ignora atrás y arrastre)
    private View mContent;
    private boolean mLeaving;
    // Apertura nueva: la primera vez que se muestra sube con slideIn()
    private boolean mEnterPending;
    private int mSlop;
    private boolean mDragArmed;
    private boolean mDragging;
    private float mDownX;
    private float mDownY;
    private VelocityTracker mVelocity;
    // Lista completa de la playlist en curso (sesión de Música): no se encoge con las recargas de página del adapter
    private List<Video> mSongList;
    private String mSongListId;
    // videoId quitados de «Siguientes» en esta sesión: la paginación no debe volver a agregarlos
    private final HashSet<String> mSongRemoved = new HashSet<>();
    // Canción | Video elegido en esta sesión de Música; se olvida al salir (no va a ajustes)
    private boolean mMusicAudioOnly;

    // Página siguiente por pedir de mSongList (grupo con su nextPageKey); null = nada en curso
    private MediaGroup mSongNext;
    // La lista llegó a su fin o se dio por completa: no hay más que pedir
    private boolean mSongDone;
    // Cambia cada vez que mSongList se reemplaza o descarta: invalida las páginas en vuelo (no se compara la identidad
    // de la lista, que se completa en el sitio)
    private int mSongGen;
    private int mSongEmptyRun;

    private void stopSongPaging() {
        if (mSongPager != null) {
            mSongPager.dispose();
            mSongPager = null;
        }
    }

    /** Cambia la lista de la sesión (null = sin lista) y deja la paginación limpia. */
    private void setSongList(List<Video> list, String listId) {
        stopSongPaging();
        mSongGen++;
        mSongRemoved.clear();
        mSongList = list;
        mSongListId = list == null ? null : listId;
        mSongNext = null;
        mSongDone = false;
        mSongEmptyRun = 0;
    }

    /**
     * Encadena página tras página agregando a mSongList los videoId que faltan. Sigue aunque una página no aporte nada
     * nuevo (puede venir toda filtrada o repetida) y para solo al terminar la lista, tras varias páginas vacías seguidas
     * o al llegar al tope. Un fallo o una página que no llega se reintenta una vez. Corre solo al llegar cada página y
     * no depende de que el reproductor esté a la vista: sigue con el mini reproductor.
     */
    private void loadMoreSongs(MediaGroup group, int page, int retry) {
        stopSongPaging();
        if (!mMusicSession || mSongList == null || group == null) {
            return;
        }
        if (group.getNextPageKey() == null) {
            mSongNext = null;
            mSongDone = true; // sin clave de página siguiente: la lista terminó
            return;
        }
        if (page >= SONG_MAX_PAGES) {
            mSongNext = null;
            mSongDone = true;
            return;
        }
        final int gen = mSongGen;
        final boolean[] got = {false};
        mSongNext = group;
        mSongPager = YouTubeServiceManager.instance().getContentService().continueGroupObserve(group)
                .subscribe(
                        next -> {
                            got[0] = true;
                            runOnUi(() -> onSongPage(gen, next, page));
                        },
                        error -> {
                            Log.e(TAG, "No se pudo cargar más de la lista: " + error.getMessage());
                            runOnUi(() -> onSongPageLost(gen, group, page, retry));
                        },
                        () -> {
                            if (!got[0]) {
                                runOnUi(() -> onSongPageLost(gen, group, page, retry));
                            }
                        }
                );
    }

    private void onSongPageLost(int gen, MediaGroup group, int page, int retry) {
        if (isGone() || gen != mSongGen || !mMusicSession) {
            return;
        }
        if (retry < 1) {
            loadMoreSongs(group, page, retry + 1);
        } else {
            // Se rinde por ahora: la siguiente lista de Watch Next de la misma playlist retoma la carga (adoptSongPaging)
            mSongNext = null;
        }
    }

    private void onSongPage(int gen, MediaGroup next, int page) {
        // La lista se reemplazó o se descartó mientras llegaba la página
        if (isGone() || !mMusicSession || gen != mSongGen || mSongList == null) {
            return;
        }
        final List<Video> list = mSongList;
        final String listId = mSongListId;
        HashSet<String> ids = new HashSet<>(mSongRemoved);
        for (Video v : list) {
            ids.add(v.videoId);
        }
        VideoGroup vg = VideoGroup.from(next);
        int added = 0;
        for (int i = 0; i < vg.getSize(); i++) {
            Video v = vg.get(i);
            if (v == null || v.videoId == null || (v.playlistId != null && !v.playlistId.equals(listId)) || !ids.add(v.videoId)) {
                continue;
            }
            if (v.playlistId == null) {
                v.playlistId = listId;
            }
            if (v.playlistIndex < 0) {
                v.playlistIndex = list.size();
            }
            list.add(v);
            added++;
        }
        mSongEmptyRun = added == 0 ? mSongEmptyRun + 1 : 0;
        if (added > 0 && mSong != null) {
            mSong.refreshSheet();
        }
        if (mSongEmptyRun >= SONG_MAX_EMPTY_PAGES) {
            mSongNext = null;
            mSongDone = true;
            return;
        }
        loadMoreSongs(next, page + 1, 0);
    }

    /**
     * Si la lista de la sesión no está cargándose ni terminada (ChannelUploads no pasó la clave de página, un fallo la
     * cortó...), retoma la carga desde la sección de la playlist que trae Watch Next: así el reproductor se las arregla
     * solo con el playlistId. Se llama al recibir sugerencias, no por cuadro.
     */
    private void adoptSongPaging(VideoGroup group) {
        if (mSongList == null || mSongDone || mSongPager != null || group == null || group.isEmpty()) {
            return;
        }
        MediaGroup media = group.getMediaGroup();
        Video first = group.get(0);
        if (media == null || media.getNextPageKey() == null || first == null || !mSongListId.equals(first.playlistId)) {
            return;
        }
        loadMoreSongs(media, 0, 0);
    }

    /**
     * X o deslizar el mini reproductor: para la música de verdad. Termina el reproductor (sesión, player, notificación
     * y mini barra); sin instancia viva solo asegura que no quede barra ni servicio.
     */
    static void closeMusic(Context context) {
        if (sInstance != null) {
            sInstance.finishReally();
        } else {
            MiniPlayerView.publish(null);
            MobilePlaybackService.stop(context);
        }
    }

    /** El mini reproductor solo existe en sesión de Música y mientras haya player y sesión. */
    private void publishMiniPlayer() {
        boolean on = mMusicSession && mPlayer != null && mSession != null && !mClosing;
        MiniPlayerView.publish(on ? mSession.getSession().getSessionToken() : null);
    }

    private void endMusicSession() {
        mMusicSession = false;
        MiniPlayerView.publish(null);
        mMusicAudioOnly = false;
        setSongList(null, null);
    }

    private int songIndex(Video video) {
        if (mSongList == null || video == null || video.videoId == null) {
            return -1;
        }
        for (int i = 0; i < mSongList.size(); i++) {
            if (video.videoId.equals(mSongList.get(i).videoId)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Une a mSongList lo que trae la sección de la playlist del adapter (llega por páginas de 15 y se recarga desde
     * la primera en cada cambio de tema): solo agrega al final los videoId que faltan, sin reordenar ni encoger.
     * Se llama al recibir sugerencias, no por cuadro.
     */
    private void mergeSongList(VideoGroup group) {
        String pl = mVideo == null ? null : mVideo.playlistId;
        // Un Mix sin tocar no crea lista sola: solo se «congela» (freezeMixIfNeeded) al primer cambio del usuario
        if (!mMusicSession || pl == null || (isRadioListId(pl) && mSongList == null) || (mSongList != null && !pl.equals(mSongListId))) {
            return;
        }
        List<Video> section = mAdapter.getPlaylistVideos();
        if (section == null || section.isEmpty()) {
            return;
        }
        if (mSongList == null) {
            setSongList(new ArrayList<>(), pl);
        }
        // Mix congelado: la sección es una ventana que se recarga en cada tema e incluye canciones anteriores a la
        // actual; solo cuenta lo que va después de la actual. Tampoco se pagina (traería esas anteriores al final).
        boolean mix = isRadioListId(mSongListId);
        int from = 0;
        if (mix) {
            int cur = -1;
            for (int i = 0; i < section.size(); i++) {
                if (sameVideo(section.get(i), mVideo)) {
                    cur = i;
                    break;
                }
            }
            if (cur < 0) {
                return;
            }
            from = cur + 1;
        } else {
            adoptSongPaging(group);
            if (section.size() <= mSongList.size()) {
                return;
            }
        }
        HashSet<String> ids = new HashSet<>(mSongRemoved);
        for (Video v : mSongList) {
            ids.add(v.videoId);
        }
        boolean added = false;
        for (int i = from; i < section.size(); i++) {
            Video v = section.get(i);
            if (v.videoId != null && ids.add(v.videoId)) {
                mSongList.add(v);
                added = true;
            }
        }
        if (added && mSong != null) {
            mSong.refreshSheet();
        }
    }

    /**
     * common decide el «siguiente» con su propio onPlayEnd (VideoLoaderController) y no hay punto de enganche ahí, así que
     * el ExoPlayerController recibe un proxy del presenter que atiende solo onPlayEnd; lo demás pasa tal cual.
     * Los eventos son por transición de estado, no por cuadro.
     */
    private PlayerEventListener interceptSongEnd(PlayerEventListener target) {
        return (PlayerEventListener) Proxy.newProxyInstance(PlayerEventListener.class.getClassLoader(),
                new Class<?>[]{PlayerEventListener.class}, (proxy, method, args) -> {
                    if ("onPlayEnd".equals(method.getName()) && (onSongEnded() || stopAfterVideo())) {
                        return null; // ya abrimos el siguiente (o nos quedamos quietos): common no debe saltar además
                    }
                    try {
                        return method.invoke(target, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    /**
     * Fin de tema en sesión de Música con lista: sigue la siguiente de mSongList; tras la última, el relacionado que
     * trae el video (autoplay de watch-next). Devuelve false si debe decidir common (repetir una, aleatorio, cola
     * del usuario, sin lista, o sin relacionado).
     */
    private boolean onSongEnded() {
        if (!mMusicSession || mSongList == null || mVideo == null || mVideo.finishOnEnded) {
            return false;
        }
        int mode = PlayerData.instance(requireContext()).getPlaybackMode();
        if ((mode != PlayerConstants.PLAYBACK_MODE_LIST && mode != PlayerConstants.PLAYBACK_MODE_ALL) || Playlist.instance().getNext() != null) {
            return false;
        }
        int idx = songIndex(mVideo);
        if (idx < 0) {
            return false;
        }
        if (idx + 1 < mSongList.size()) {
            openSuggestion(mSongList.get(idx + 1));
            return true;
        }
        if (isRadioListId(mSongListId)) {
            return false; // Mix congelado: tras la última sigue el mix, que lo decide common
        }
        if (mVideo.nextMediaItem != null) {
            openSuggestion(Video.from(mVideo.nextMediaItem));
            return true;
        }
        return false;
    }

    /**
     * Botón Siguiente en sesión de Música con lista y cola vacía: sigue mSongList[idx+1] como al terminar el tema, para
     * que el orden armado en «Siguientes» valga también aquí (common sigue el mix/relacionados, no esta lista).
     * Devuelve false si debe decidir common (aleatorio, cola del usuario, sin lista, última de la lista).
     */
    /** Para la notificación / sesión de medios: misma lógica, solo si el fragmento de la sesión de música sigue vivo. */
    static boolean skipNextInSongList() {
        PlaybackFragment f = sInstance;
        return f != null && f.isAdded() && f.onNextFromSongList();
    }

    private boolean onNextFromSongList() {
        if (!mMusicSession || mSongList == null || mVideo == null || mVideo.finishOnEnded || Playlist.instance().getNext() != null
                || PlayerData.instance(requireContext()).getPlaybackMode() == PlayerConstants.PLAYBACK_MODE_SHUFFLE) {
            return false;
        }
        int idx = songIndex(mVideo);
        if (idx < 0 || idx + 1 >= mSongList.size()) {
            return false;
        }
        openSuggestion(mSongList.get(idx + 1));
        return true;
    }

    /** Soltó la cola del usuario en otro orden: se reescribe en Playlist sin tocar :common. */
    private void reorderQueue(List<Video> newOrder) {
        Playlist playlist = Playlist.instance();
        // Primero se sacan todas y luego se agregan en orden: add() deja cada una al final y, si fuera ya la última,
        // movería el índice de la actual
        for (Video v : newOrder) {
            playlist.remove(v);
        }
        for (Video v : newOrder) {
            playlist.add(v);
        }
    }

    /**
     * Con lista, todo lo que sigue a la actual es una sola lista para el usuario: la cola de Playlist se disuelve en
     * mSongList tras la actual, en el orden de la hoja. La copia vieja de cada tema más abajo se quita (las de antes de
     * la actual no se tocan). Lo que llegó por paginación mientras arrastraba se conserva al final.
     */
    private void reorderNext(List<Video> newNext) {
        freezeMixIfNeeded();
        int cur = songIndex(mVideo);
        if (mSongList == null || cur < 0) {
            return;
        }
        List<Video> queue = Playlist.instance().getAllAfterCurrent();
        if (queue != null) {
            for (Video v : new ArrayList<>(queue)) { // copia: getAllAfterCurrent es una vista
                Playlist.instance().remove(v);
            }
        }
        // Un tema en la cola y también más abajo en la lista aparece dos veces en la hoja: se queda la primera copia
        List<Video> ordered = new ArrayList<>();
        HashSet<String> ids = new HashSet<>();
        for (Video v : newNext) {
            if (ids.add(v.videoId)) {
                ordered.add(v);
            }
        }
        List<Video> rest = new ArrayList<>();
        for (int i = cur + 1; i < mSongList.size(); i++) {
            if (!ids.contains(mSongList.get(i).videoId)) {
                rest.add(mSongList.get(i));
            }
        }
        mSongList.subList(cur + 1, mSongList.size()).clear();
        mSongList.addAll(ordered);
        mSongList.addAll(rest);
    }

    /**
     * Un Mix (radio sin lista) pasa a ser lista al primer cambio del usuario en «Siguientes»: mSongList queda con la
     * actual y lo que el mix trae después, y de ahí en adelante todo funciona como con lista. Solo de la actual en
     * adelante: las anteriores no deben aparecer de golpe arriba. Solo vale para la sesión.
     */
    private void freezeMixIfNeeded() {
        if (!mMusicSession || mSongList != null || mVideo == null || mVideo.videoId == null || !isRadioListId(mVideo.playlistId)) {
            return;
        }
        List<Video> list = new ArrayList<>();
        HashSet<String> ids = new HashSet<>();
        list.add(mVideo);
        ids.add(mVideo.videoId);
        List<Video> mix = mAdapter.getPlaylistVideos();
        if (mix != null) {
            int cur = -1;
            for (int i = 0; i < mix.size(); i++) {
                if (sameVideo(mix.get(i), mVideo)) {
                    cur = i;
                    break;
                }
            }
            for (int i = cur + 1; i < mix.size(); i++) {
                Video v = mix.get(i);
                if (v != null && v.videoId != null && ids.add(v.videoId)) {
                    list.add(v);
                }
            }
        }
        setSongList(list, mVideo.playlistId);
    }

    private void removeFromNext(Video video, boolean fromQueue) {
        if (!fromQueue) {
            freezeMixIfNeeded(); // antes de anotar el quitado: setSongList limpia mSongRemoved
        }
        if (fromQueue) {
            Playlist.instance().remove(video);
        } else if (mSongList != null && video != null && video.videoId != null) {
            mSongRemoved.add(video.videoId);
            int idx = songIndex(video);
            if (idx >= 0 && !sameVideo(video, mVideo)) {
                mSongList.remove(idx);
            }
        }
        Toast.makeText(requireContext(), R.string.song_removed, Toast.LENGTH_SHORT).show();
    }

    // ---- Doble toque para avanzar / retroceder ----

    /** Tras un doble toque, los toques simples siguientes (dentro de esta ventana) siguen sumando segundos. */
    private static final long SEEK_CHAIN_MS = 700;
    private TextView mSeekHint;
    private boolean mSeekChain;
    private long mSeekTotalMs;
    private boolean mSeekForward;
    private final Runnable mHideSeekHint = () -> {
        mSeekChain = false;
        mSeekTotalMs = 0;
        if (mSeekHint != null) {
            mSeekHint.setVisibility(View.GONE);
        }
    };

    /**
     * Detector sobre la PlayerView: los botones de los controles consumen sus propios toques y no llegan aquí. El toque
     * simple confirmado alterna los controles como lo hacía la PlayerView (que ya no ve el gesto porque lo consumimos
     * aquí). Si no hay controles (pantalla de música) o es Shorts, se devuelve false y todo queda
     * como antes. El único coste es la espera de ~300 ms del detector antes de confirmar un toque simple.
     */
    private void setupDoubleTapSeek(Context context) {
        mSeekHint = mVideoBox.findViewById(R.id.playback_seek_hint);
        final GestureDetector detector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                seekByDoubleTap(e.getX());
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                if (mSeekChain) { // cadena activa: suma sin esperar la confirmación
                    seekByDoubleTap(e.getX());
                }
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (!mSeekChain) {
                    if (mPlayerView.isControllerVisible()) {
                        mPlayerView.hideController();
                    } else {
                        mPlayerView.showController();
                    }
                }
                return true;
            }
        });
        mPlayerView.setOnTouchListener((v, event) -> {
            if (!mPlayerView.getUseController() || (mShorts != null && mShorts.isActive())) {
                return false;
            }
            return detector.onTouchEvent(event);
        });
    }

    private void seekByDoubleTap(float x) {
        boolean forward = x >= mPlayerView.getWidth() / 2f;
        long step = PlayerData.instance(requireContext()).getSeekIncrementMs();
        if (step <= 0) {
            step = 10_000;
        }
        if (mSeekChain && forward != mSeekForward) { // cambió de lado: empieza de cero
            mSeekTotalMs = 0;
        }
        mSeekForward = forward;
        mSeekChain = true;
        mSeekTotalMs += step;

        long pos = getPositionMs();
        long duration = getDurationMs();
        long target = forward ? pos + step : pos - step;
        target = Math.max(0, duration > 0 ? Math.min(target, duration) : target);
        setPositionMs(target);

        if (mSeekHint != null) {
            ((FrameLayout.LayoutParams) mSeekHint.getLayoutParams()).gravity = Gravity.CENTER_VERTICAL | (forward ? Gravity.END : Gravity.START);
            mSeekHint.setText((forward ? "+" : "\u2212") + (mSeekTotalMs / 1000) + " s");
            mSeekHint.requestLayout();
            mSeekHint.setVisibility(View.VISIBLE);
            mSeekHint.removeCallbacks(mHideSeekHint);
            mSeekHint.postDelayed(mHideSeekHint, SEEK_CHAIN_MS);
        }
    }

    /**
     * Reproducción automática apagada: un video normal se queda detenido al terminar. No aplica a Música, Shorts ni a
     * videos que deben cerrarse solos (finishOnEnded), que siguen su camino de siempre.
     */
    private boolean stopAfterVideo() {
        if (mVideo == null || mMusicSession || mVideo.finishOnEnded || mVideo.isShorts || mVideo.belongsToMusic()
                || (mShorts != null && mShorts.isActive())) {
            return false;
        }
        return !DataSaver.isAutoplayEffective(requireContext());
    }

    private boolean mModeAvailable;
    private SongController mSong;
    private String mTitle;
    private View mTitleBox;
    // Fila de íconos de pantalla completa (me gusta, no me gusta, comentarios, guardar, compartir, más)
    private View mActionsRow;
    private ImageButton mActLike;
    private ImageButton mActDislike;
    private View mActComments;
    private boolean mActLikeOn;
    private boolean mActDislikeOn;
    private TextView mTitleText;
    private TextView mChannelText;

    /** Solo horizontal, junto con los controles: en vertical el selector es el de la pantalla de música. */
    private void updateModeSwitchVisibility() {
        boolean show = mModeAvailable && isLandscape() && mPlayerView.isControllerVisible();
        int v = show ? View.VISIBLE : View.GONE;
        if (mModeSwitch.getVisibility() != v) {
            mModeSwitch.setVisibility(v);
        }
    }

    private boolean isAudioOnlyAvailable() {
        return mVideo != null && !mShorts.isActive() && (mMusicSession || mVideo.belongsToMusic());
    }

    // El video está apagado por estar en segundo plano (camino aparte de setAudioOnly: no toca mAudioOnly ni la UI de Canción)
    private boolean mBgVideoOff;

    private void setVideoRendererOff(boolean off) {
        DefaultTrackSelector selector = mTrackSelector;
        if (mPlayer == null || selector == null || mBgVideoOff == off) {
            return;
        }
        for (int i = 0; i < mPlayer.getRendererCount(); i++) {
            if (mPlayer.getRendererType(i) == C.TRACK_TYPE_VIDEO) {
                selector.setParameters(selector.buildUponParameters().setRendererDisabled(i, off));
            }
        }
        mBgVideoOff = off;
    }

    /** Enciende o apaga solo audio sin recargar: se deshabilita el renderer de video del track selector. */
    private void setAudioOnly(boolean on) {
        if (mPlayer == null || (on && !isAudioOnlyAvailable())) {
            return;
        }

        DefaultTrackSelector selector = mTrackSelector;
        if (selector == null) {
            return;
        }

        for (int i = 0; i < mPlayer.getRendererCount(); i++) {
            if (mPlayer.getRendererType(i) == C.TRACK_TYPE_VIDEO) {
                selector.setParameters(selector.buildUponParameters().setRendererDisabled(i, on));
            }
        }

        mAudioOnly = on;
        if (!on && mMusicSession && getContext() != null && DataSaver.isActive(getContext())) {
            // De Canción a Video con datos móviles: el video baja con el tope de Música (Ajustes), no con la calidad guardada
            setFormat(PlayerData.instance(getContext()).getFormat(FormatItem.TYPE_VIDEO));
        }
        if (mMusicSession) {
            mMusicAudioOnly = on; // el siguiente tema arranca en el mismo modo
        }
        updateAudioOnlyUi();
    }

    /**
     * Muestra la pantalla Canción (SongController) y el estado del selector según mAudioOnly. Se llama solo en eventos,
     * nunca por cuadro.
     */
    private void updateAudioOnlyUi() {
        if (mMini) {
            return; // la pantalla Canción no va dentro del cuadro: se aplica al agrandar
        }
        boolean available = isAudioOnlyAvailable();
        boolean audio = mAudioOnly && available;
        // Sesión de Música: la pantalla de música, salvo en modo Video acostado (video a pantalla completa)
        boolean songScreen = available && (!isLandscape() || audio);
        mModeAvailable = available;
        SongController.paintModeSwitch(mModeMusic, mModeVideo, audio);
        updateModeSwitchVisibility();

        if (songScreen) {
            // Paneles de horizontal: quedarían abiertos detrás de la pantalla y se llevarían el «atrás»
            closeMore();
            closeComments();
            if (mSong == null) {
                mSong = new SongController(requireActivity(), (ViewGroup) mRoot, mSongHost);
            }
            mSong.show(mPlayer, audio);
        } else if (mSong != null) {
            mSong.hide();
        }
    }

    /**
     * Mueve la PlayerView al hueco de la pantalla de música (o de vuelta a su caja). El player no se toca, así que
     * el audio no se corta; solo se recrea la superficie del video. En la pantalla de música los controles
     * de ExoPlayer van apagados: mandan los de SongController.
     */
    private void moveVideoTo(ViewGroup slot) {
        ViewGroup target = slot != null ? slot : mVideoBox;
        if (mPlayerView.getParent() != target) {
            ((ViewGroup) mPlayerView.getParent()).removeView(mPlayerView);
            target.addView(mPlayerView, 0, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        mPlayerView.setUseController(slot == null);
    }

    private String coverFallbackUrl() {
        return mVideo == null ? null : mVideo.bgImageUrl != null ? mVideo.bgImageUrl : mVideo.getCardImageUrl();
    }

    /** maxres si existe; si no (404), la mejor miniatura que traiga el Video. */
    private String coverUrl() {
        return mVideo == null ? null : mVideo.videoId != null ? "https://i.ytimg.com/vi/" + mVideo.videoId + "/maxresdefault.jpg" : coverFallbackUrl();
    }

    private static boolean sameVideo(Video a, Video b) {
        return a != null && b != null && (a == b || (a.videoId != null && a.videoId.equals(b.videoId)));
    }

    /**
     * «Siguientes» del modo Canción. Con lista completa (mSongList): todas las canciones en orden, la actual marcada y,
     * justo después de ella, la cola del usuario. Sin lista (radio): la cola y lo que sigue a la actual en el Mix,
     * que es el orden en que las reproduce SmartTube.
     */
    private SongController.Sheet getNextSongs() {
        List<Video> result = new ArrayList<>();
        List<Video> queue = Playlist.instance().getAllAfterCurrent(); // null con la cola vacía

        if (mSongList != null && !mSongList.isEmpty()) {
            int cur = songIndex(mVideo);
            int queueCount = 0;
            for (int i = 0; i < mSongList.size(); i++) {
                result.add(mSongList.get(i));
                if (i == cur && queue != null) {
                    for (Video q : queue) {
                        result.add(q);
                        queueCount++;
                    }
                }
            }
            return new SongController.Sheet(result, cur, cur + 1, queueCount, cur >= 0 ? cur + 1 + queueCount : -1);
        }

        // El tema que suena va arriba y marcado; queueStart/queueCount quedan en 0 como antes
        int currentRow = -1;
        if (mVideo != null && mVideo.videoId != null) {
            result.add(mVideo);
            currentRow = 0;
        }
        // Las filas de la cola del usuario van pegadas tras la actual y se cuentan: así la hoja les da ≡ y deslizar
        int queueCount = 0;
        if (queue != null) {
            for (Video q : queue) {
                if (!containsVideo(result, q)) {
                    result.add(q);
                    queueCount++;
                }
            }
        }

        List<Video> mix = mAdapter.getPlaylistVideos();
        if (mix != null) {
            int current = -1;
            for (int i = 0; i < mix.size(); i++) {
                if (sameVideo(mix.get(i), mVideo)) {
                    current = i;
                    break;
                }
            }
            for (int i = current + 1; i < mix.size(); i++) {
                Video video = mix.get(i);
                if (!containsVideo(result, video)) {
                    result.add(video);
                }
            }
        }
        // En un Mix todo lo que sigue a la actual (cola y mix) es un solo bloque movible, como con lista
        boolean mixBlock = currentRow >= 0 && isRadioListId(mVideo.playlistId);
        return new SongController.Sheet(result, currentRow, currentRow + 1, queueCount, mixBlock ? currentRow + 1 + queueCount : -1);
    }

    private static boolean containsVideo(List<Video> list, Video video) {
        for (Video item : list) {
            if (sameVideo(item, video)) {
                return true;
            }
        }
        return false;
    }

    /** Lo que necesita la pantalla Canción de la activity. Tocar un similar sigue el camino de los recomendados de la lista. */
    // Borde vivo para la barra de tiempo (reproductor y modo canción)
    private final LiveBar.Source mLiveSource = new LiveBar.Source() {
        @Override
        public boolean isLive() {
            return mVideo != null && mVideo.isLive && mPlayer != null;
        }

        @Override
        public long edgeMs() {
            return mPlayer != null ? LiveBar.edgeMs(mPlayer, mExoPlayerController.getLiveDurationMs()) : -1;
        }

        @Override
        public void seekTo(long positionMs) {
            if (mPlayer == null) {
                return;
            }
            // Ventana dinámica: el player sabe cuál es su borde; si no (SABR), se va a la posición calculada
            if (mPlayer.isCurrentWindowDynamic()) {
                mPlayer.seekToDefaultPosition();
            } else {
                mExoPlayerController.setPositionMs(positionMs);
            }
        }
    };

    private final SongController.Host mSongHost = new SongController.Host() {
        @Override
        public void onBack() {
            handleBack();
        }

        @Override
        public void onModeSelected(boolean audio) {
            setAudioOnly(audio);
        }

        @Override
        public void moveVideoTo(ViewGroup slot) {
            PlaybackFragment.this.moveVideoTo(slot);
        }

        @Override
        public void onThumb(int buttonId) {
            mPlaybackPresenter.onButtonClicked(buttonId, mAdapter.getButtonState(buttonId));
        }

        @Override
        public void onPrevious() {
            mPlaybackPresenter.onPreviousClicked();
        }

        @Override
        public void onNext() {
            if (!onNextFromSongList()) {
                mPlaybackPresenter.onNextClicked();
            }
        }

        @Override
        public void onOpenDownloads() {
            PlaybackFragment.this.openDownloads();
        }

        @Override
        public void onVideoClicked(Video video) {
            openSuggestion(video);
        }

        @Override
        public void onVideoLongClicked(Video video) {
            // Hoja de Siguientes (solo existe en sesión de Música): la hoja de opciones de canción
            SongMenuSheet.Options options = new SongMenuSheet.Options();
            options.inPlayerQueue = true;
            SongMenuSheet.show(requireActivity(), video, options);
        }

        @Override
        public void onQueueReordered(List<Video> newOrder) {
            reorderQueue(newOrder);
        }

        @Override
        public void onNextReordered(List<Video> newNext) {
            reorderNext(newNext);
        }

        @Override
        public void onRemoveFromNext(Video video, boolean fromQueue) {
            removeFromNext(video, fromQueue);
        }

        @Override
        public SongController.Sheet getNextSongs() {
            return PlaybackFragment.this.getNextSongs();
        }

        @Override
        public int getButtonState(int buttonId) {
            return mAdapter.getButtonState(buttonId);
        }

        @Override
        public Video getVideo() {
            return mVideo;
        }

        @Override
        public LiveBar.Source getLiveSource() {
            return mLiveSource;
        }

        @Override
        public String getTitle() {
            return mTitle;
        }

        @Override
        public String getCoverUrl() {
            return coverUrl();
        }

        @Override
        public String getCoverFallbackUrl() {
            return coverFallbackUrl();
        }
    };

    /**
     * Toque en CC: apaga los subtítulos o los prende según {@link #pickSubtitle}. No se usa
     * PlayerUIController.onSubtitleClicked porque la primera vez abre el diálogo de TV.
     */
    private void toggleSubtitles() {
        List<FormatItem> formats = getSubtitleFormats();
        if (mPlayer == null || formats == null || formats.size() <= 1) {
            Toast.makeText(requireContext(), R.string.player_no_subtitles, Toast.LENGTH_SHORT).show();
            return;
        }

        FormatItem current = getSubtitleFormat();
        boolean on = current != null && !current.isDefault();
        FormatItem target = null;

        if (on) {
            for (FormatItem item : formats) {
                if (item.isDefault()) {
                    target = item; // el ítem «sin subtítulos»
                    break;
                }
            }
        } else {
            target = pickSubtitle(formats);
        }

        if (target == null) {
            return;
        }

        setFormat(target);
        PlayerData.instance(requireContext()).setFormat(target);
        updateCcButton(!target.isDefault());
    }

    /**
     * Qué subtítulo prender: (a) el del idioma del teléfono (manual antes que autogenerado/traducido), (b) el del
     * historial de PlayerData, (c) el idioma original del video (la pista de audio «original»), (d) el primero manual.
     * Los idiomas se comparan por código base (es, es-419, es-US son es).
     */
    private FormatItem pickSubtitle(List<FormatItem> formats) {
        FormatItem deviceAuto = null;
        for (FormatItem item : formats) {
            if (item.isDefault() || !PlayerSettingsSheet.isDeviceLanguage(item)) {
                continue;
            }
            if (!PlayerSettingsSheet.isAutoSubtitle(item)) {
                return item;
            }
            if (deviceAuto == null) {
                deviceAuto = item;
            }
        }
        if (deviceAuto != null) {
            return deviceAuto;
        }

        for (FormatItem last : PlayerData.instance(requireContext()).getLastSubtitleFormats()) {
            if (!last.isDefault() && formats.contains(last)) {
                return formats.get(formats.indexOf(last));
            }
        }

        String original = originalLanguage();
        FormatItem firstManual = null;
        FormatItem first = null;
        FormatItem originalAuto = null;
        for (FormatItem item : formats) {
            if (item.isDefault()) {
                continue;
            }
            boolean auto = PlayerSettingsSheet.isAutoSubtitle(item);
            if (original != null && original.equals(PlayerSettingsSheet.baseLanguage(item.getLanguage()))) {
                if (!auto) {
                    return item;
                }
                if (originalAuto == null) {
                    originalAuto = item;
                }
            }
            if (first == null) {
                first = item;
            }
            if (firstManual == null && !auto) {
                firstManual = item;
            }
        }
        if (originalAuto != null) {
            return originalAuto;
        }
        return firstManual != null ? firstManual : first;
    }

    /** Idioma base de la pista de audio original del video (si no hay marcada, la que suena); null si no se sabe. */
    private String originalLanguage() {
        List<FormatItem> audio = getAudioFormats();
        if (audio != null) {
            for (FormatItem item : audio) {
                String lang = item.getLanguage();
                if (lang != null && lang.contains("(original)")) {
                    return PlayerSettingsSheet.baseLanguage(lang);
                }
            }
        }
        FormatItem current = getAudioFormat();
        return current != null ? PlayerSettingsSheet.baseLanguage(current.getLanguage()) : null;
    }

    /** Relee el subtítulo activo (tras cambiarlo desde la tuerca). */
    private void refreshCcButton() {
        FormatItem current = getSubtitleFormat();
        updateCcButton(current != null && !current.isDefault());
    }

    private void updateCcButton(boolean on) {
        if (mCcButton == null) {
            return;
        }
        mCcButton.setAlpha(on ? 1f : 0.55f);
        mCcButton.setBackgroundResource(on ? R.drawable.bg_toggle_active : 0);
    }

    private void toggleFullscreen() {
        if (isLandscape()) {
            exitFullscreen();
        } else {
            mReleaseOrientationLock = false;
            stopWaitingUpright();
            requireActivity().setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        }
    }

    private void exitFullscreen() {
        mReleaseOrientationLock = true;
        requireActivity().setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
    }

    /**
     * Ya en vertical, el bloqueo se suelta solo cuando el teléfono está parado de verdad: con él acostado, soltarlo
     * enseguida hace que el sensor lo vuelva a girar. Sin sensor de giro se suelta al momento.
     */
    private void waitForUpright() {
        // Uno nuevo en cada espera: reutilizado no avisa si el ángulo es el mismo de la última vez y quedaría trabado
        stopWaitingUpright();
        mUprightListener = new OrientationEventListener(requireContext().getApplicationContext()) {
            @Override
            public void onOrientationChanged(int degrees) {
                // Plano sobre la mesa (ORIENTATION_UNKNOWN) no cuenta como parado
                if (degrees != ORIENTATION_UNKNOWN && (degrees <= 30 || degrees >= 330)) {
                    releaseOrientationLock();
                }
            }
        };
        if (mUprightListener.canDetectOrientation()) {
            mUprightListener.enable();
        } else {
            releaseOrientationLock();
        }
    }

    /** Deja que la pantalla vuelva a seguir al sensor. */
    private void releaseOrientationLock() {
        stopWaitingUpright();
        Activity activity = getActivity();
        if (mReleaseOrientationLock && activity != null) {
            mReleaseOrientationLock = false;
            activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
    }

    private void stopWaitingUpright() {
        if (mUprightListener != null) {
            mUprightListener.disable();
            mUprightListener = null;
        }
    }

    /** Atrás (botón del sistema, la X de la barra superior o la pantalla Canción). */
    void handleBack() {
        // La pantalla del sonido tapa todo: atrás cierra solo eso
        if (mShorts != null && mShorts.closeSoundScreen()) {
            return;
        }
        if (mMoreOpen) {
            closeMore();
            return;
        }
        if (mCommentsOpen) {
            closeComments();
            return;
        }

        // Con la hoja de Siguientes abierta, atrás solo la cierra
        if (mSong != null && mSong.handleBack()) {
            return;
        }

        // Atrás en horizontal vuelve a vertical en vez de cerrar el reproductor. En Música no: con el teléfono acostado
        // el sensor gira de nuevo enseguida y no habría forma de salir a las listas, así que se minimiza directo
        if (isLandscape() && !(mMusicSession && mPlayer != null)) {
            exitFullscreen();
            return;
        }

        minimize();
    }

    // ---- Cuadro flotante de video (ajuste «Mini reproductor») ----

    private MiniVideoController mMiniVideo;
    // true desde que se decide bajar al cuadro hasta que se empieza a agrandar: el resto de la app ve el reproductor cerrado
    private boolean mMini;
    // El arrastre en curso lleva al cuadro (y no a la salida de siempre)
    private boolean mMiniDrag;

    boolean isMini() {
        return mMini;
    }

    /** Solo videos normales abiertos desde la pantalla principal; en cualquier otro caso bajar hace lo de siempre. */
    private boolean canUseMini() {
        return mMiniVideo != null && mPlayer != null && !mMusicSession && !mClosing
                && !(mShorts != null && mShorts.isActive()) && !(mSong != null && mSong.isShown())
                && !host().hasPlayerOrigin() && !getViewManager().isPlayerOnlyModeEnabled()
                && MobileSettings.isMiniPlayerEnabled(requireContext());
    }

    /** Deja lista la transformación al cuadro, quitando antes cualquier resto de la subida. */
    private boolean prepareMini() {
        cancelAnims();
        mMiniVideo.cancel();
        mContent.setTranslationY(0f);
        clearClip();
        return mMiniVideo.prepare();
    }

    private void enterMini() {
        mMini = true;
        mLeaving = true; // sin gestos hasta que termine de achicarse
        mHideSeekHint.run();
        // Para el resto de la app el reproductor no está a la vista: atrás, barras, recorte y orientación son de la principal
        markVisible(false);
        updateMiniState();
        mRoot.setClickable(false); // lo de fuera del cuadro llega a la pantalla principal
        host().onPlayerMinimized();
        mMiniVideo.start();
        mMiniVideo.animateTo(1f, () -> {
            mLeaving = false;
            mMiniVideo.settle();
            updateMiniState();
        });
    }

    /** Toque en el cuadro, u otro video abierto con el cuadro puesto. Música y Shorts entran como siempre, sin agrandar. */
    void expandFromMini() {
        if (!mMini) {
            return;
        }
        boolean other = mMusicSession || (mVideo != null && (mVideo.isShorts || mVideo.belongsToMusic()));
        mMini = false;
        mMiniVideo.stop();
        mRoot.setClickable(true);
        markVisible(true);
        host().refreshInsets();
        if (other) {
            finishExpand();
            if (mVideo == null || !mVideo.isShorts) {
                slideIn();
            }
            return;
        }
        mLeaving = true;
        if (isLandscape()) {
            mMiniVideo.fitStartToScreen();
        }
        mMiniVideo.animateTo(0f, this::finishExpand);
    }

    /** El reproductor ocupa todo otra vez: layout, barras y lo que se dejó pendiente mientras era cuadro. */
    private void finishExpand() {
        mMiniVideo.reset();
        mLeaving = false;
        MiniPlayerView.setCovered(true);
        applyBarsForOrientation();
        applyLayoutForOrientation(isLandscape());
        // Si mientras tanto llegó un Short o una canción, su pantalla se arma recién ahora
        mShorts.onVideo(mVideo);
        mShorts.coverUntilFirstFrame(mVideo); // después: entrar al modo Shorts deshace cualquier tapado
        updateChatSheet();
        updateAudioOnlyUi();
        host().refreshInsets();
    }

    /** MainActivity: el menú lateral se abre por debajo del cuadro. */
    void setDrawerOffset(float offset) {
        if (mMini) {
            mMiniVideo.setDrawerOffset(offset);
        }
    }

    /** En el cuadro, la pantalla solo queda encendida mientras el video reproduce. */
    private void updateMiniState() {
        mMiniVideo.update(mPlayer);
        if (getActivity() == null) {
            return;
        }
        int state = mPlayer != null ? mPlayer.getPlaybackState() : Player.STATE_IDLE;
        if (mPlayer != null && mPlayer.getPlayWhenReady() && (state == Player.STATE_READY || state == Player.STATE_BUFFERING)) {
            window().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            window().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    /**
     * Atrás, la flecha hacia abajo o el arrastre. Música: el reproductor baja y se esconde (sigue sonando y queda el
     * mini reproductor). Video normal: se achica al cuadro flotante; con el ajuste apagado, o donde no aplica, baja y
     * se cierra.
     */
    private void minimize() {
        if (mLeaving) {
            return;
        }
        MiniPlayerView.setCovered(false); // la barrita vuelve a verse: su título reanuda desde 0
        if (canUseMini() && (mMiniVideo.isPrepared() || prepareMini())) {
            enterMini();
            return;
        }
        if (mMiniVideo != null && mMiniVideo.isPrepared()) {
            mMiniVideo.reset(); // dejó de aplicar en mitad del arrastre
        }
        if (mMusicSession && mPlayer != null && prepareMorph()) {
            // Una sola animación hasta la barrita: baja transformándose en ella (o, en modo Video, se funde)
            mLeaving = true;
            applyClip();
            float rem = mEndY - mContent.getTranslationY();
            long dur = (long) Math.max(80, Math.min(250, 250 * rem / mEndY));
            animateY(mEndY, dur, new AccelerateInterpolator(1.5f), this::hideToMiniBar);
        } else if (mMusicSession && mPlayer != null) {
            animateOut(this::hideToMiniBar);
        } else {
            animateOut(this::finishReally);
        }
    }

    /**
     * Esconde la capa sin cerrarla: el player sigue vivo y suena. MainActivity oculta el fragmento y, si el reproductor
     * se abrió desde Búsqueda o un Canal, trae esa pantalla de nuevo al frente.
     */
    private void hideToMiniBar() {
        mHidden = true;
        // Pase lo que pase con la animación o el cambio de pantalla, de aquí en adelante este reproductor no se dibuja;
        // al mostrarse de nuevo (onLayerShown) se restablece
        mContent.setVisibility(View.INVISIBLE);
        if (mSong != null) {
            mSong.closeSheetNow(); // la hoja de Siguientes se desvaneció en el morph: queda cerrada al volver
        }
        host().hidePlayer();
        // Ya oculto: se deja todo listo para la próxima vez (el recorte y el fundido ya no hacen falta)
        mContent.setTranslationY(0f);
        mContent.setAlpha(1f);
        clearClip();
    }

    // ---- Bajada y subida continuas con el mini reproductor (solo Música) ----
    // mEndY: translationY en la que el borde superior del reproductor coincide con el de la barrita (0 = no disponible)
    private float mEndY;
    private boolean mFadeDrag;
    private boolean mAnimCanceled;
    private Runnable mAnimEnd;
    private android.animation.ValueAnimator mAnim;

    /**
     * Mide una vez (al empezar el gesto) hasta dónde baja el reproductor. Devuelve false si no se puede hacer la animación
     * continua (video, abierto desde Búsqueda/Canal, sin barra inferior o sin barrita visible): queda la salida de siempre.
     */
    private boolean prepareFade() {
        mEndY = 0f;
        ViewGroup parent = (ViewGroup) mContent.getParent();
        int barTop = BrowseFragment.bottomBarTopOnScreen();
        if (!mMusicSession || parent == null || barTop < 0 || host().hasPlayerOrigin()) {
            return false;
        }
        int miniTop = MiniPlayerView.visibleTopOnScreen(mContent);
        if (miniTop < 0 || miniTop > barTop) {
            return false;
        }
        int[] loc = new int[2];
        parent.getLocationOnScreen(loc);
        float endY = miniTop - loc[1] - mContent.getTop();
        if (endY <= 0f) {
            return false;
        }
        mEndY = endY;
        return true;
    }

    // Con true, setFadeY hace el morph de la pantalla Canción en la barrita; con false, el fundido de siempre (modo Video)
    private boolean mMorph;

    /**
     * Como prepareFade, y además mide el morph (una sola vez) si la pantalla Canción está en modo carátula. El devuelto es
     * el de prepareFade: false = salida sin barrita; true con mMorph = morph, true sin mMorph = traslación con fundido.
     */
    private boolean prepareMorph() {
        mMorph = false;
        if (mSong != null) {
            mSong.morphClear();
        }
        if (!prepareFade()) {
            return false;
        }
        MiniPlayerView mini = MiniPlayerView.visibleFor(mContent);
        ViewGroup parent = (ViewGroup) mContent.getParent();
        int barTop = BrowseFragment.bottomBarTopOnScreen();
        if (mini != null && parent != null && barTop >= 0 && mSong != null) {
            int[] loc = new int[2];
            parent.getLocationOnScreen(loc);
            mMorph = mSong.morphPrepare(mini, loc[0] + mContent.getLeft(), loc[1] + mContent.getTop(), barTop);
        }
        return true;
    }

    /**
     * Posición por cuadro. Morph: el panel baja y sus piezas se transforman en la barrita (el alpha del panel queda en 1).
     * Sin morph: opaco hasta el 70 % del recorrido y luego se funde con la barrita que hay debajo.
     */
    private void setFadeY(float y) {
        mContent.setTranslationY(y);
        if (mMorph) {
            mSong.morphTo(1f - y / mEndY, y);
            return;
        }
        float p = y / mEndY;
        mContent.setAlpha(p < 0.7f ? 1f : Math.max(0f, (1f - p) / 0.3f));
    }

    private void cancelAnims() {
        mContent.animate().cancel();
        if (mAnim != null) {
            mAnim.cancel();
        }
    }

    /** Anima la translationY (con su fundido) hasta to; end solo corre si la animación llega al final sin cancelarse. */
    private void animateY(float to, long duration, android.animation.TimeInterpolator interpolator, Runnable end) {
        if (mAnim == null) {
            mAnim = new android.animation.ValueAnimator();
            mAnim.addUpdateListener(a -> setFadeY((Float) a.getAnimatedValue()));
            mAnim.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override
                public void onAnimationStart(android.animation.Animator a) {
                    mAnimCanceled = false;
                }

                @Override
                public void onAnimationCancel(android.animation.Animator a) {
                    mAnimCanceled = true;
                }

                @Override
                public void onAnimationEnd(android.animation.Animator a) {
                    Runnable r = mAnimEnd;
                    mAnimEnd = null;
                    if (!mAnimCanceled && r != null) {
                        r.run();
                    }
                }
            });
        }
        cancelAnims();
        mAnimEnd = end;
        mAnim.setFloatValues(mContent.getTranslationY(), to);
        mAnim.setDuration(duration);
        mAnim.setInterpolator(interpolator);
        mAnim.start();
    }

    private void resetContent() {
        cancelAnims();
        mContent.setTranslationY(0f);
        mContent.setAlpha(1f);
        mContent.setVisibility(View.VISIBLE);
        clearClip();
        mLeaving = false;
    }

    /**
     * Recorta el dibujo en el borde superior de la barra inferior de la pantalla principal (medido, no estimado): lo que baja
     * se va por debajo de la barra y la barra, que está debajo de la capa en el árbol, queda siempre por encima. El recorte va
     * en el contenedor padre porque el de la vista hija se trasladaría con ella.
     */
    private void applyClip() {
        int limit = BrowseFragment.bottomBarTopOnScreen();
        ViewGroup parent = (ViewGroup) mContent.getParent();
        if (parent == null) {
            return;
        }
        if (limit < 0) {
            parent.setClipBounds(null);
            return;
        }
        int[] loc = new int[2];
        parent.getLocationOnScreen(loc);
        parent.setClipBounds(new android.graphics.Rect(0, 0, parent.getWidth(), Math.max(0, limit - loc[1])));
    }

    private void clearClip() {
        mMorph = false;
        if (mSong != null) {
            mSong.morphClear();
        }
        ViewGroup parent = (ViewGroup) mContent.getParent();
        if (parent != null) {
            parent.setClipBounds(null);
        }
    }

    /** Entrada: antes del primer cuadro la vista se pone abajo del todo y sube desde detrás de la barra inferior. */
    private void slideIn() {
        slideIn(false);
    }

    /**
     * fromMini: se abre desde la barrita con la música oculta; en vez de subir desde abajo del todo, el reproductor sale de
     * la barrita (mismo lugar y tamaño), se funde y sube hasta ocupar todo.
     */
    private void slideIn(boolean fromMini) {
        mEnterPending = false;
        mContent.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                mContent.getViewTreeObserver().removeOnPreDrawListener(this);
                int h = mContent.getHeight();
                if (h > 0 && getContext() != null && fromMini && mMusicSession && mPlayer != null && prepareMorph()) {
                    mLeaving = true; // bloquea gestos mientras sube
                    applyClip();
                    setFadeY(mEndY);
                    animateY(0f, 280, new DecelerateInterpolator(), () -> {
                        clearClip();
                        mLeaving = false;
                        MiniPlayerView.setCovered(true); // ya tapa la barrita: su título se detiene
                    });
                } else if (h > 0 && getContext() != null) {
                    applyClip();
                    mContent.setTranslationY(h);
                    mContent.animate().translationY(0f).setDuration(260)
                            .setInterpolator(AnimationUtils.loadInterpolator(requireContext(), android.R.interpolator.decelerate_cubic))
                            .withEndAction(() -> {
                                clearClip();
                                MiniPlayerView.setCovered(true);
                            });
                }
                return true;
            }
        });
    }

    /**
     * Baja la vista raíz desde donde esté hasta salir por abajo, rápido y acelerando (150 ms). Siempre a todo el ancho:
     * no se encoge. Después ejecuta end.
     */
    private void animateOut(Runnable end) {
        mLeaving = true;
        MiniPlayerView.setCovered(false);
        applyClip();
        mContent.animate().translationY(mContent.getHeight()).setDuration(150)
                .setInterpolator(AnimationUtils.loadInterpolator(requireContext(), android.R.interpolator.accelerate_cubic))
                .withEndAction(end);
    }

    /** Arrastre hacia abajo: solo en vertical, empezando sobre el video (o la carátula) y fuera de la barra de progreso. */
    private boolean canStartDrag(float rawX, float rawY) {
        if (mLeaving || isLandscape() || (mShorts != null && mShorts.isActive())) {
            return false;
        }
        int[] loc = new int[2];
        if (mSong != null && mSong.isShown()) {
            int bottom = mSong.dragZoneBottom();
            return bottom > 0 && rawY < bottom;
        }
        mVideoBox.getLocationOnScreen(loc);
        if (rawY < 0 || rawY > loc[1] + mVideoBox.getHeight()) {
            return false;
        }
        // La barra de progreso es de ExoPlayer: no se le quitan los toques (con un margen para el dedo)
        View bar = mPlayerView.findViewById(com.google.android.exoplayer2.ui.R.id.exo_progress);
        if (bar != null && bar.getVisibility() == View.VISIBLE) {
            bar.getLocationOnScreen(loc);
            int pad = (int) (16 * getResources().getDisplayMetrics().density);
            if (rawY >= loc[1] - pad && rawY <= loc[1] + bar.getHeight() + pad) {
                return false;
            }
        }
        return true;
    }

    /**
     * Lo llama MainActivity antes de repartir cada toque. Detecta el arrastre hacia abajo sin quitarles los toques a los hijos hasta que es claramente vertical y hacia abajo;
     * entonces cancela el toque de los hijos y la vista raíz sigue al dedo. Devuelve true si consume el evento.
     */
    boolean handleMinimizeDrag(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mDragging = false;
                mDragArmed = canStartDrag(ev.getRawX(), ev.getRawY());
                if (mDragArmed) {
                    mDownX = ev.getRawX();
                    mDownY = ev.getRawY();
                    if (mVelocity == null) {
                        mVelocity = VelocityTracker.obtain();
                    } else {
                        mVelocity.clear();
                    }
                    mVelocity.addMovement(ev);
                }
                return false;
            case MotionEvent.ACTION_MOVE:
                if (mDragging) {
                    mVelocity.addMovement(ev);
                    dragTo(ev.getRawY() - mDownY);
                    return true;
                }
                if (!mDragArmed) {
                    return false;
                }
                mVelocity.addMovement(ev);
                float dx = ev.getRawX() - mDownX;
                float dy = ev.getRawY() - mDownY;
                if (dy > mSlop && dy > Math.abs(dx)) {
                    mDragging = true;
                    cancelAnims();
                    mMiniDrag = canUseMini() && prepareMini();
                    mFadeDrag = !mMiniDrag && prepareMorph();
                    if (!mMiniDrag) {
                        applyClip();
                    }
                    MotionEvent cancel = MotionEvent.obtain(ev);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    host().dispatchToViews(cancel);
                    cancel.recycle();
                    return true;
                }
                if (Math.abs(dx) > mSlop || dy < -mSlop) {
                    mDragArmed = false; // gesto horizontal o hacia arriba: no es para minimizar
                }
                return false;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (!mDragging) {
                    mDragArmed = false;
                }
                return mDragging;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean was = mDragging;
                if (was) {
                    mVelocity.addMovement(ev);
                    endDrag(ev.getActionMasked() == MotionEvent.ACTION_UP);
                }
                mDragging = false;
                mDragArmed = false;
                return was;
            default:
                return mDragging;
        }
    }

    /** La vista sigue al dedo solo en vertical y hacia abajo. */
    private void dragTo(float dy) {
        if (mMiniDrag) {
            mMiniVideo.apply(Math.max(0f, Math.min(1f, dy / mMiniVideo.dragRange())));
            return;
        }
        if (mFadeDrag) {
            setFadeY(Math.max(0f, Math.min(mEndY, dy)));
            return;
        }
        mContent.setTranslationY(Math.max(0f, dy));
    }

    /** Al soltar: pasó 1/3 de la altura o iba rápido = minimizar; si no, vuelve arriba. */
    private void endDrag(boolean up) {
        float density = getResources().getDisplayMetrics().density;
        mVelocity.computeCurrentVelocity(1000);
        boolean far = mMiniDrag ? mMiniVideo.getProgress() > 1f / 3f
                : mContent.getTranslationY() > (mFadeDrag ? mEndY : mContent.getHeight()) / 3f;
        boolean fast = mVelocity.getYVelocity() > 700 * density;
        if (up && (far || fast)) {
            minimize();
        } else if (mMiniDrag) {
            mMiniVideo.animateTo(0f, mMiniVideo::reset);
        } else if (mFadeDrag) {
            animateY(0f, 180, new DecelerateInterpolator(), this::clearClip);
        } else {
            mContent.animate().translationY(0f).setDuration(180)
                    .setInterpolator(new DecelerateInterpolator()).withEndAction(this::clearClip).start();
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (!isAdded() || isHidden()) {
            return; // escondido: al mostrarse (onLayerShown) se aplica la orientación actual
        }

        // Girar no recrea la Activity (configChanges): hay que mostrar u ocultar las barras a mano
        boolean landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE;
        if (mMini) {
            // Sigue en el cuadro: la caja se queda en 16:9 y el cuadro se recoloca solo con el layout nuevo
            applyLayoutForOrientation(false);
            updateChatSheet();
            return;
        }
        if (mMiniVideo.isPrepared() && mMiniVideo.isAnimating()) {
            mMiniVideo.cancel();
            finishExpand(); // giró mientras se agrandaba
        }
        applyLayoutForOrientation(landscape);
        updateChatSheet();
        updateAudioOnlyUi(); // reacomoda la pantalla Canción o pasa al video acostado

        if (landscape) {
            applyBarsForOrientation();
            host().refreshInsets();
        } else {
            applyBarsForOrientation(); // solo restablece el modo de recorte
            MobileActivity.restoreSystemBars(requireActivity());
            // El padding de horizontal no siempre se recibe de vuelta por insets: se quita a mano
            mPlayerView.findViewById(R.id.playback_controls_root).setPadding(0, 0, 0, 0);
            host().refreshInsets();

            if (mReleaseOrientationLock && mLayerResumed) {
                waitForUpright(); // en pausa lo enciende layerResumed
            }
        }
    }

    private void initializePlayer() {
        if (mPlayer != null) {
            return;
        }

        // Mismo orden que PlaybackFragment#createPlayer
        DefaultTrackSelector trackSelector = new RestoreTrackSelector(new AdaptiveTrackSelection.Factory());
        mTrackSelector = trackSelector;
        mBgVideoOff = false; // selector nuevo: el video arranca activo
        mExoPlayerController.setTrackSelector(trackSelector);

        DefaultRenderersFactory renderersFactory = new CustomOverridesRenderersFactory(requireContext());
        // El LoadControl se fija al crear el player: con datos móviles el búfer por delante es corto
        ExoPlayerInitializer.sMaxBufferMs = DataSaver.isActive(requireContext()) ? DataSaver.MAX_BUFFER_MS : 0;
        mPlayer = mPlayerInitializer.createPlayer(requireContext(), renderersFactory, trackSelector);
        mExoPlayerController.setPlayer(mPlayer);
        mPlayerView.setPlayer(mPlayer);
        registerDataSaverWatcher();
        // Primer cuadro pintado: el modo Shorts quita la miniatura que tapa mientras carga el reel nuevo
        mPlayer.addVideoListener(new com.google.android.exoplayer2.video.VideoListener() {
            @Override
            public void onRenderedFirstFrame() {
                if (mShorts != null) {
                    mShorts.onFirstFrame();
                }
            }
        });
        mPlayer.addListener(new Player.EventListener() {
            @Override
            public void onTimelineChanged(com.google.android.exoplayer2.Timeline timeline, Object manifest, int reason) {
                // Fuente nueva: el modo Shorts distingue así el primer cuadro del reel nuevo del que sigue a un seek
                if (mShorts != null) {
                    mShorts.onSourceChanged();
                }
            }

            @Override
            public void onPlayerStateChanged(boolean playWhenReady, int playbackState) {
                if (mMini) {
                    updateMiniState();
                }
                if (mShorts != null) {
                    mShorts.onPlayerState(playWhenReady, playbackState); // altavoz en pausa y contadores del Short
                }
                if (mCastPausePending && playWhenReady && playbackState == Player.STATE_READY) {
                    mCastPausePending = false;
                    mPlayer.setPlayWhenReady(false);
                }
                // Un vivo se abre en el borde (no donde quedó la posición guardada ni al inicio de la ventana), una vez por video
                if (playbackState == Player.STATE_READY && !mLiveStartDone && mLiveSource.isLive()) {
                    long edge = mLiveSource.edgeMs();
                    if (edge > 0) {
                        mLiveStartDone = true;
                        if (edge - mPlayer.getCurrentPosition() > LiveBar.EDGE_MARGIN_MS) {
                            mLiveSource.seekTo(Math.max(0, edge - 5_000));
                        }
                    }
                }
            }
        });
        if (mPlayer.getTextComponent() != null) {
            mPlayer.getTextComponent().addTextOutput(mSubtitleManager);
        }
        createSession();
        if (mMusicSession && mMusicAudioOnly) {
            setAudioOnly(true); // player nuevo (restartEngine): recupera el modo Canción de la sesión
        }
        updateAudioOnlyUi(); // la barra de la pantalla de música necesita el player nuevo

        applyResizeSetting();
        mPlaybackPresenter.setView(this); // por si otra vista (embed) la reemplazó
        mPlaybackPresenter.onEngineInitialized(); // aquí arranca la carga del video
        if (mMini) {
            updateMiniState(); // volvió de segundo plano en el cuadro: los controles pasan al player nuevo
        }
    }

    /**
     * MediaSession + aviso al servicio en primer plano. El servicio se arranca la primera vez que el player reproduce
     * (la pantalla está visible: Android 14 no deja arrancarlo desde segundo plano) y se reflejan sus cambios por eventos.
     */
    private void createSession() {
        mSession = PlaybackSession.create(requireContext(), mPlayer, this, mPlaybackPresenter);
        if (mSession == null) {
            return;
        }
        MobilePlaybackService.setSession(mSession.getSession());
        publishMiniPlayer();
        mPlayer.addListener(new Player.EventListener() {
            @Override
            public void onPlayerStateChanged(boolean playWhenReady, int playbackState) {
                if (playWhenReady && (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING)
                        && !MobilePlaybackService.isRunning()) {
                    MobilePlaybackService.start(requireContext());
                }
            }
        });
    }

    private void releasePlayer() {
        if (mPlayer == null) {
            return;
        }

        Log.d(TAG, "Liberando el player...");
        unregisterDataSaverWatcher();
        mPlaybackPresenter.onEngineReleased();
        // El track selector se descarta con el player: el estado de solo audio no sobrevive
        mAudioOnly = false;
        updateAudioOnlyUi();
        if (mSong != null) {
            mSong.detachPlayer();
        }
        mPlayerView.setPlayer(null);
        if (mSession != null) {
            MobilePlaybackService.setSession(null);
            MiniPlayerView.publish(null);
            mSession.release();
            mSession = null;
        }
        mPlayerInitializer.release();
        // Evita llamadas al controlador cuando el player ya no existe
        mExoPlayerController.release();
        mPlayer = null;
        if (mMiniVideo != null) {
            mMiniVideo.update(null);
        }
    }

    // ---- Interfaz PlaybackView / PlayerManager ----

    // Sugerencias: sin equivalente móvil todavía

    @Override
    public void updateSuggestions(VideoGroup group) {
        mAdapter.updateSuggestions(group);
        if (group != null && group.getAction() != VideoGroup.ACTION_SYNC) {
            mergeSongList(group);
            if (mMoreOpen) {
                mMoreAdapter.sync(); // sin continuación en la lista vertical: solo lo ya cargado
            }
            updateMoreButton();
        }
    }

    @Override
    public void removeSuggestions(VideoGroup group) {
        mAdapter.removeSuggestions(group);
        if (mMoreOpen) {
            mMoreAdapter.sync();
        }
        updateMoreButton();
    }

    @Override
    public int getSuggestionsIndex(VideoGroup group) {
        return mAdapter.getSuggestionsIndex(group);
    }

    @Override
    public VideoGroup getSuggestionsByIndex(int index) {
        return mAdapter.getSuggestionsByIndex(index);
    }

    // Sin foco de control remoto en móvil
    @Override
    public void focusSuggestedItem(int index) {
    }

    @Override
    public void focusSuggestedItem(Video video) {
    }

    @Override
    public void resetSuggestedPosition() {
        mList.scrollToPosition(0);
    }

    @Override
    public boolean isSuggestionsEmpty() {
        return mAdapter.isSuggestionsEmpty();
    }

    @Override
    public void clearSuggestions() {
        mAdapter.clearSuggestions();
        if (mMoreOpen) {
            mMoreAdapter.sync();
        }
        updateMoreButton();
    }

    @Override
    public void showSuggestions(boolean show) {
        // Las sugerencias siempre están en la lista inferior
    }

    @Override
    public boolean isSuggestionsShown() {
        // Siempre falso: SuggestionsController no recarga las sugerencias de un video nuevo si cree que el usuario las está viendo
        return false;
    }

    // Overlay y controles de TV: los controles estándar de PlayerView se manejan solos

    @Override
    public void showOverlay(boolean show) {
        showControls(show);
    }

    @Override
    public boolean isOverlayShown() {
        return isControlsShown();
    }

    @Override
    public void showControls(boolean show) {
        if (mPlayerView == null) {
            return;
        }

        if (show) {
            mPlayerView.showController();
        } else {
            mPlayerView.hideController();
        }
    }

    @Override
    public boolean isControlsShown() {
        return mPlayerView != null && mPlayerView.isControllerVisible();
    }

    @Override
    public int getButtonState(int buttonId) {
        return mAdapter.getButtonState(buttonId);
    }

    @Override
    public void setButtonState(int buttonId, int buttonState) {
        if (buttonId == R.id.lb_control_closed_captioning) {
            updateCcButton(buttonState == PlayerUI.BUTTON_ON);
        }
        mAdapter.setButtonState(buttonId, buttonState);
        if (buttonId == R.id.action_thumbs_up || buttonId == R.id.action_thumbs_down) {
            updateFullscreenActions();
        }
        mShorts.onStateChanged(null);
        if (mSong != null) {
            mSong.updateThumbs();
        }
    }

    @Override
    public void setChannelIcon(String iconUrl) {
        mAdapter.setChannelIcon(iconUrl);
        mShorts.onStateChanged(iconUrl);
    }

    @Override
    public void setSeekPreviewTitle(String title) {
    }

    @Override
    public void setNextTitle(Video nextVideo) {
        mNextVideo = nextVideo;
        updateMoreButton();
    }

    @Override
    public void showDebugInfo(boolean show) {
    }

    @Override
    public void showSubtitles(boolean show) {
    }

    @Override
    public void loadStoryboard() {
    }

    @Override
    public void setTitle(String title) {
        mTitle = title;
        updateFullscreenTitle();
        mAdapter.setTitle(title);
        if (mSong != null) {
            mSong.updateInfo();
        }
    }

    @Override
    public void showProgressBar(boolean show) {
        // PlayerView ya muestra su propio indicador de carga (show_buffering)
    }

    @Override
    public void setSeekBarSegments(List<SeekBarSegment> segments) {
    }

    @Override
    public void updateEndingTime() {
    }

    @Override
    public void setChatReceiver(ChatReceiver chatReceiver) {
        if (mChatReceiver == chatReceiver) {
            return;
        }
        if (mChatReceiver != null) {
            mChatReceiver.setCallback(null);
        }
        mChatReceiver = chatReceiver;
        mChatAdapter.clear();
        mChatClosedByUser = false;
        if (chatReceiver != null) {
            chatReceiver.setCallback(item -> mChatAdapter.add(item));
        }
        updateChatSheet();
    }

    @Override
    public void showBackground(String url) {
    }

    @Override
    public void showBackgroundColor(int colorResId) {
    }

    @Override
    public void resetPlayerState() {
    }

    // Video actual

    @Override
    public void setVideo(Video item) {
        // Solo audio no es persistente: otro video (A continuación, siguiente) vuelve a video.
        // setVideo puede llegar varias veces con el mismo video, por eso se compara el id.
        boolean sameVideo = mVideo != null && item != null && mVideo.videoId != null && mVideo.videoId.equals(item.videoId);
        MediaGroup pagingGroup = null;
        mVideo = item;
        if (!sameVideo) {
            mLiveStartDone = false;
            // Con la tele conectada, el video nuevo también se manda allá (desde el inicio)
            if (item != null && mCastSender != null && mCastSender.isAttached()) {
                castCurrentVideo(0, true);
            }
        }
        updateFullscreenTitle();
        if (sOriginFresh) {
            // Apertura nueva desde Browse (también si la activity ya estaba viva): decide la sesión de nuevo
            mMusicSession = sOpenedFromMusic;
            sOriginFresh = false;
            // La lista anterior no vale; si viene de una lista de Música, ChannelUploadsFragment dejó la completa
            setSongList(mMusicSession ? sPendingSongList : null, sPendingSongListId);
            pagingGroup = mMusicSession ? sPendingSongGroup : null;
            // La sesión de Música arranca en Canción (solo audio); pasa a Video solo si el usuario lo toca,
            // y esa elección se mantiene hasta salir de la sesión
            mMusicAudioOnly = mMusicSession;
            publishMiniPlayer();
        }
        // Antes de que cargue: SponsorBlockController lo lee en onVideoLoaded. Se reasigna en cada apertura
        if (item != null) {
            item.isMusicSession = mMusicSession;
        }
        sPendingSongList = null;
        sPendingSongListId = null;
        sPendingSongGroup = null;
        // Otra lista, o fuera de la playlist: la lista deja de valer (salvo que el tema esté en ella)
        if (mSongList != null && item != null && !(mSongListId != null && mSongListId.equals(item.playlistId)) && songIndex(item) < 0) {
            setSongList(null, null);
            pagingGroup = null;
        }
        // Mix congelado y se abre un tema que no está en él: se descarta y el Mix vuelve a su comportamiento normal
        if (mSongList != null && item != null && isRadioListId(mSongListId) && songIndex(item) < 0) {
            setSongList(null, null);
            pagingGroup = null;
        }
        // El tema que suena debe estar en la lista (si se tocó antes de que llegara su página, se coloca en su
        // posición): así «Siguientes» siempre lo marca
        if (mSongList != null && item != null && item.videoId != null && songIndex(item) < 0) {
            int at = item.playlistIndex >= 0 && item.playlistIndex <= mSongList.size() ? item.playlistIndex : mSongList.size();
            mSongList.add(at, item);
        }
        if (pagingGroup != null && mSongList != null) {
            loadMoreSongs(pagingGroup, 0, 0);
        }
        if (mSong != null) {
            mSong.refreshSheet(); // la marca sigue al tema que suena
        }
        // Solo audio solo persiste dentro de la sesión de Música; fuera, otro video vuelve a video
        if (mAudioOnly && !sameVideo && !mMusicSession) {
            setAudioOnly(false);
        }
        // Última canción de Música: al volver a la sección (aunque la app se haya cerrado) el mini reproductor la ofrece
        if (!sameVideo && mMusicSession && item != null && item.videoId != null && !item.isLive && getContext() != null) {
            MobileSettings.setLastMusicSong(getContext(), item.toString());
        }
        if (!sameVideo) {
            closeComments(); // los comentarios eran del video anterior
            closeMore();
            mNextVideo = null; // el siguiente llega después con setNextTitle
        }
        mAdapter.setVideo(item);
        if (!mMini) {
            mShorts.onVideo(item); // en el cuadro se aplaza hasta agrandar (finishExpand)
        } else if (!sameVideo) {
            // Un Short que entra desde el cuadro se tapa al agrandar si aún no pintó nada
            if (item != null && item.isShorts) {
                mShorts.expectFirstFrame();
            } else {
                mShorts.forgetFirstFrame();
            }
        }
        if (mMusicSession && mMusicAudioOnly && !mAudioOnly) {
            setAudioOnly(true);
        }
        updateChatSheet(); // si entró o salió del modo Shorts
        updateAudioOnlyUi();

        if (mExoPlayerController != null) {
            mExoPlayerController.setVideo(mVideo);
        }
        if (mSession != null) {
            mSession.invalidateMetadata();
        }
    }

    @Override
    public Video getVideo() {
        return mVideo;
    }

    @Override
    public boolean isEmbed() {
        return false;
    }

    // Apertura de medios: delegan en ExoPlayerController

    @Override
    public void openSabr(MediaItemFormatInfo formatInfo) {
        mExoPlayerController.openSabr(formatInfo);
    }

    @Override
    public void openDash(MediaItemFormatInfo formatInfo) {
        mExoPlayerController.openDash(formatInfo);
    }

    @Override
    public void openDash(InputStream dashManifest) {
        mExoPlayerController.openDash(dashManifest);
    }

    @Override
    public void openDashUrl(String dashManifestUrl) {
        mExoPlayerController.openDashUrl(dashManifestUrl);
    }

    @Override
    public void openHlsUrl(String hlsPlaylistUrl) {
        mExoPlayerController.openHlsUrl(hlsPlaylistUrl);
    }

    @Override
    public void openUrlList(List<String> urlList) {
        mExoPlayerController.openUrlList(urlList);
    }

    @Override
    public void openMerged(MediaItemFormatInfo formatInfo, String hlsPlaylistUrl) {
        mExoPlayerController.openMerged(formatInfo, hlsPlaylistUrl);
    }

    @Override
    public void openMerged(InputStream dashManifest, String hlsPlaylistUrl) {
        mExoPlayerController.openMerged(dashManifest, hlsPlaylistUrl);
    }

    // Estado del motor

    @Override
    public long getPositionMs() {
        return mPlayer != null ? mExoPlayerController.getPositionMs() : 0;
    }

    @Override
    public void setPositionMs(long positionMs) {
        if (mPlayer != null) {
            mExoPlayerController.setPositionMs(positionMs);
        }
    }

    @Override
    public long getDurationMs() {
        return mPlayer != null ? mExoPlayerController.getDurationMs() : 0;
    }

    @Override
    public void setPlayWhenReady(boolean play) {
        if (mPlayer != null) {
            mExoPlayerController.setPlayWhenReady(play);
        }
    }

    @Override
    public boolean getPlayWhenReady() {
        return mPlayer != null && mExoPlayerController.getPlayWhenReady();
    }

    @Override
    public boolean isPlaying() {
        return mPlayer != null && mExoPlayerController.isPlaying();
    }

    @Override
    public boolean isLoading() {
        return mPlayer != null && mExoPlayerController.isLoading();
    }

    @Override
    public List<FormatItem> getVideoFormats() {
        return mExoPlayerController.getVideoFormats();
    }

    @Override
    public List<FormatItem> getAudioFormats() {
        return mExoPlayerController.getAudioFormats();
    }

    @Override
    public List<FormatItem> getSubtitleFormats() {
        return mExoPlayerController.getSubtitleFormats();
    }

    @Override
    public void setFormat(FormatItem option) {
        if (mPlayer != null) {
            mExoPlayerController.selectFormat(applyDataSaver(option));
        }
    }

    // Video en el que el usuario eligió la calidad a mano en la tuerca: ahí su elección manda sobre el tope de datos
    private Video mManualQualityVideo;

    /** La calidad elegida en la tuerca manda para el video actual aunque haya ahorro de datos. */
    void markManualQuality() {
        mManualQualityVideo = mVideo;
    }

    /**
     * Lo que se pide a common antes de elegir pista. Audio: fija mejor/menor bitrate (vale siempre). Video: con ahorro
     * de datos activo, si la calidad guardada supera el tope (480p, o la de Música con datos) se pide un preset del
     * tope; lo guardado en PlayerData no se toca. Se llama al cargar cada video, nunca por cuadro.
     */
    private FormatItem applyDataSaver(FormatItem option) {
        if (option == null || getContext() == null) {
            return option;
        }
        if (option.getType() == FormatItem.TYPE_AUDIO) {
            TrackSelectorManager.sLowestAudio = MobileSettings.isLowAudio(getContext());
            return option;
        }
        if (option.getType() != FormatItem.TYPE_VIDEO || (mVideo != null && mVideo == mManualQualityVideo)
                || option.getTrack() == null || option.getTrack().format == null || !DataSaver.isActive(getContext())) {
            return option;
        }
        int cap = mMusicSession ? MobileSettings.getMusicDataHeight(getContext()) : DataSaver.MAX_HEIGHT;
        int height = option.getHeight();
        if (height <= 0 || height <= cap) {
            return option;
        }
        // Presets 16:9 a 30 cuadros en AVC, el códec que reproduce cualquier equipo
        switch (cap) {
            case 144: return CAP_144;
            case 240: return CAP_240;
            case 360: return CAP_360;
            default: return CAP_480;
        }
    }

    // Escucha de red del ahorro de datos: una sola mientras exista el player (también en segundo plano). Solo eventos.
    private ConnectivityManager.NetworkCallback mDataSaverCallback;
    private boolean mDataSaverLast;

    private void registerDataSaverWatcher() {
        Context context = getContext();
        if (mDataSaverCallback != null || context == null) {
            return; // ya registrada: sin doble registro
        }
        ConnectivityManager cm = (ConnectivityManager) context.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) {
            return;
        }
        final Context app = context.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        mDataSaverLast = DataSaver.isActive(app);
        mDataSaverCallback = new ConnectivityManager.NetworkCallback() {
            private void check() {
                // Hilo de red: solo se compara; al principal se pasa únicamente si Wi-Fi/datos cambió
                boolean now = DataSaver.isActive(app);
                if (now != mDataSaverLast) {
                    mDataSaverLast = now;
                    main.post(PlaybackFragment.this::reapplyDataSaverFormat);
                }
            }

            @Override
            public void onAvailable(Network network) {
                check();
            }

            @Override
            public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                check();
            }

            @Override
            public void onLost(Network network) {
                check();
            }
        };
        try {
            cm.registerDefaultNetworkCallback(mDataSaverCallback); // API 24 = minSdk
        } catch (RuntimeException e) {
            mDataSaverCallback = null;
        }
    }

    private void unregisterDataSaverWatcher() {
        ConnectivityManager.NetworkCallback callback = mDataSaverCallback;
        mDataSaverCallback = null;
        Context context = getContext();
        if (callback == null || context == null) {
            return;
        }
        ConnectivityManager cm = (ConnectivityManager) context.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
        try {
            if (cm != null) {
                cm.unregisterNetworkCallback(callback);
            }
        } catch (RuntimeException ignored) {
            // ya no estaba registrada
        }
    }

    /**
     * Cambió Wi-Fi/datos con un video en curso: se vuelve a elegir la pista de video para bajar al tope o recuperar la
     * calidad guardada. Canción (solo audio) no se toca; con el video apagado en segundo plano el cambio queda
     * puesto para cuando vuelva (el selector conserva la restricción).
     */
    private void reapplyDataSaverFormat() {
        Context context = getContext();
        if (!isAdded() || context == null || mPlayer == null || mVideo == null || mAudioOnly) {
            return;
        }
        FormatItem saved = PlayerData.instance(context).getFormat(FormatItem.TYPE_VIDEO);
        if (saved != null) {
            mExoPlayerController.selectFormat(applyDataSaver(saved));
        }
    }

    private static final FormatItem CAP_144 = ExoFormatItem.fromVideoSpec("256,144,30,avc", true);
    private static final FormatItem CAP_240 = ExoFormatItem.fromVideoSpec("426,240,30,avc", true);
    private static final FormatItem CAP_360 = ExoFormatItem.fromVideoSpec("640,360,30,avc", true);
    private static final FormatItem CAP_480 = ExoFormatItem.fromVideoSpec("854,480,30,avc", true);

    @Override
    public FormatItem getVideoFormat() {
        return mExoPlayerController.getVideoFormat();
    }

    @Override
    public FormatItem getAudioFormat() {
        return mExoPlayerController.getAudioFormat();
    }

    @Override
    public FormatItem getSubtitleFormat() {
        return mExoPlayerController.getSubtitleFormat();
    }

    @Override
    public boolean isEngineInitialized() {
        return mPlayer != null;
    }

    @Override
    public void restartEngine() {
        releasePlayer();
        initializePlayer();
    }

    @Override
    public void reloadPlayback() {
        if (mPlayer != null) {
            mPlaybackPresenter.onEngineReleased();
            mPlaybackPresenter.onEngineInitialized();
        }
    }

    @Override
    public void blockEngine(boolean block) {
        mIsEngineBlocked = block;
    }

    @Override
    public boolean isEngineBlocked() {
        return mIsEngineBlocked;
    }

    @Override
    public boolean isInPIPMode() {
        return false;
    }

    @Override
    public boolean containsMedia() {
        return mExoPlayerController != null && mExoPlayerController.containsMedia();
    }

    @Override
    public void setSpeed(float speed) {
        if (mExoPlayerController != null) {
            mExoPlayerController.setSpeed(speed);
        }
    }

    @Override
    public float getSpeed() {
        return mExoPlayerController != null ? mExoPlayerController.getSpeed() : 1f;
    }

    @Override
    public void setPitch(float pitch) {
        if (mExoPlayerController != null) {
            mExoPlayerController.setPitch(pitch);
        }
    }

    @Override
    public float getPitch() {
        return mExoPlayerController != null ? mExoPlayerController.getPitch() : 1f;
    }

    @Override
    public void setVolume(float volume) {
        if (mExoPlayerController != null) {
            // Short silenciado: se anota el volumen pedido y suena en 0 hasta que se reactive
            mExoPlayerController.setVolume(mShorts != null && mShorts.holdVolume(volume) ? 0 : volume);
        }
    }

    @Override
    public float getVolume() {
        return mExoPlayerController != null ? mExoPlayerController.getVolume() : 1f;
    }

    // Geometría del video: sin ajustes por ahora

    @Override
    public void setZoomPercents(int percents) {
    }

    @Override
    public int getResizeMode() {
        return mPlayerView != null ? mPlayerView.getResizeMode() : 0;
    }

    @Override
    public void setResizeMode(int mode) {
        if (mPlayerView != null) {
            mPlayerView.setResizeMode(mode);
        }
    }

    @Override
    public void setAspectRatio(float ratio) {
    }

    @Override
    public void setRotationAngle(int angle) {
    }

    @Override
    public void setVideoFlipEnabled(boolean enabled) {
    }

    @Override
    public void setVideoGravity(int gravity) {
    }

    @Override
    public Throwable getUnthrownError() {
        return mPlayer != null ? mExoPlayerController.getUnthrownError() : null;
    }
}
