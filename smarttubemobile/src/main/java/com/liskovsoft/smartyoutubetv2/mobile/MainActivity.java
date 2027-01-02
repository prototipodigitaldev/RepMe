package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;

import com.liskovsoft.smartyoutubetv2.common.app.views.ChannelUploadsView;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.app.views.SearchView;
import com.liskovsoft.smartyoutubetv2.common.app.views.ViewManager;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

/**
 * Contenedor móvil de la pantalla principal. Equivale a BrowseActivity (TV).<br/>
 * El BrowseView lo implementa el BrowseFragment que contiene (igual que en TV).<br/>
 * También es la anfitriona del reproductor: PlaybackFragment es una capa a pantalla completa en {@code player_frame},
 * encima de la principal (ver ViewManager#registerOverlay). Se agrega una vez y se esconde/muestra; se quita al cerrar.
 */
public class MainActivity extends MobileActivity {
    private static final String TAG_PLAYER = "player";

    // Debe ser un campo: ViewManager guarda los Runnable en un WeakHashSet
    private final Runnable mOnFinish = () -> Utils.forceFinishTheApp(this);

    // Llegó un Intent pidiendo el reproductor: se muestra en onResumeFragments (ahí ya se pueden hacer transacciones)
    private boolean mShowPlayerPending;
    // Pantalla que estaba arriba cuando se pidió el reproductor (Búsqueda, Canal); al bajar se trae de vuelta. null = la principal
    private Class<? extends Activity> mPlayerOrigin;
    // Llegó un Intent pidiendo la lista de playlist/canal (capa hija de BrowseFragment): se muestra en onResumeFragments
    private boolean mShowUploadsPending;
    // Llegó un Intent pidiendo el buscador (capa hija de BrowseFragment): se muestra en onResumeFragments
    private boolean mShowSearchPending;
    // Pantalla desde la que se abrió la lista (Búsqueda); al cerrarla con atrás se vuelve a ella. null = la principal
    private Class<? extends Activity> mUploadsOrigin;
    // Se usa al buscar actualización desde onCreate y al volver a la app
    private Runnable mOnUpdateChanged;
    // Aviso emergente de versión nueva (null si no está abierto)
    private AlertDialog mUpdatePrompt;
    // El Lifecycle todavía no marca RESUMED dentro de onResumeFragments: se lleva aparte
    private boolean mInForeground;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Tema oscuro de la navegación: fondo y barras del sistema oscuros (el tema base sigue al sistema)
        getWindow().setBackgroundDrawable(new ColorDrawable(0xFF0F0F0F));
        getWindow().setStatusBarColor(0xFF0F0F0F);
        getWindow().setNavigationBarColor(0xFF0F0F0F);

        // Busca actualización (como mucho cada 12 h, en un hilo aparte). Antes de la vista: así el menú ya sale con lo guardado.
        // WeakReference: la consulta no debe retener la Activity si se destruye antes de terminar
        final java.lang.ref.WeakReference<MainActivity> self = new java.lang.ref.WeakReference<>(this);
        mOnUpdateChanged = () -> {
            MainActivity a = self.get();
            BrowseFragment browse = a != null ? a.findBrowse() : null;
            if (browse != null) {
                browse.onUpdateOfferChanged();
                a.maybeShowUpdatePrompt();
            }
        };
        UpdateChecker.start(this, mOnUpdateChanged);

        setContentView(R.layout.activity_main);

        // El sistema restaura el fragmento del reproductor al recrearse la Activity, pero su player ya no existe: se descarta
        if (savedInstanceState != null) {
            Fragment stale = getSupportFragmentManager().findFragmentByTag(TAG_PLAYER);
            if (stale != null) {
                commitSafely(getSupportFragmentManager().beginTransaction().remove(stale));
            }
        }

        // Reemplaza el listener de MobileActivity: con la capa en horizontal el video va sin relleno (usa la zona del recorte)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content), (v, insets) -> {
            if (isPlayerShown() && getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) {
                v.setPadding(0, 0, 0, 0);
            } else {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            }
            return insets;
        });
        ViewCompat.requestApplyInsets(findViewById(android.R.id.content));

        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    /** Si el Intent trae el extra de ViewManager, hay que mostrar el reproductor. Se consume para no repetirlo al recrearse. */
    private void handleIntent(Intent intent) {
        String overlay = intent != null ? intent.getStringExtra(ViewManager.EXTRA_SHOW_OVERLAY) : null;
        if (SearchView.class.getName().equals(overlay)) {
            intent.removeExtra(ViewManager.EXTRA_SHOW_OVERLAY);
            BrowseFragment browse = findBrowse();
            // Ya abierto y pedido otra vez (el presenter repite startView): no se recrea
            if (browse == null || !browse.isSearchShown()) {
                mShowSearchPending = true;
            }
            return;
        }
        if (ChannelUploadsView.class.getName().equals(overlay)) {
            intent.removeExtra(ViewManager.EXTRA_SHOW_OVERLAY);
            BrowseFragment browse = findBrowse();
            boolean shown = browse != null && browse.isUploadsShown();
            if (!shown) {
                mUploadsOrigin = null;
            }
            // Todavía no se llamó a onResume: el tope de la pila de ViewManager es la pantalla de la que se viene
            Class<? extends Activity> top = ViewManager.instance(this).getTopActivityClass();
            boolean fromOther = top != null && top != MainActivity.class;
            if (fromOther) {
                mUploadsOrigin = top;
            }
            // Ya abierta y pedida otra vez desde la principal (el presenter repite startView en cada carga): no se recrea
            if (shown && !fromOther) {
                return;
            }
            mShowUploadsPending = true;
            return;
        }
        if (intent == null || !PlaybackView.class.getName().equals(overlay)) {
            return;
        }
        intent.removeExtra(ViewManager.EXTRA_SHOW_OVERLAY);
        if (!isPlayerShown()) {
            // Todavía no se llamó a onResume: el tope de la pila de ViewManager es la pantalla de la que se viene
            Class<? extends Activity> top = ViewManager.instance(this).getTopActivityClass();
            mPlayerOrigin = top != null && top != MainActivity.class ? top : null;
        }
        mShowPlayerPending = true;
    }

    @Override
    protected void onResume() {
        super.onResume();

        // Imprescindible: sin esto ViewManager.getTopView() devuelve null
        getViewManager().addTop(this);
        mInForeground = true;
    }

    @Override
    protected void onPause() {
        mInForeground = false;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        // Sin esto la ventana del diálogo se fuga; cerrarlo así no cuenta como respuesta
        dismissUpdatePrompt();
        super.onDestroy();
    }

    @Override
    protected void onResumeFragments() {
        super.onResumeFragments();
        if (mShowPlayerPending) {
            mShowPlayerPending = false;
            showPlayer();
        }
        if (mShowSearchPending) {
            mShowSearchPending = false;
            BrowseFragment browse = findBrowse();
            if (browse != null) {
                browse.showSearch();
            }
        }
        if (mShowUploadsPending) {
            mShowUploadsPending = false;
            BrowseFragment browse = findBrowse();
            if (browse != null) {
                browse.showUploads();
            }
        }
        // La app puede llevar días abierta en segundo plano: se vuelve a mirar al regresar (respeta las 12 h)
        UpdateChecker.start(this, mOnUpdateChanged);
        maybeShowUpdatePrompt();
    }

    // ---- Aviso de versión nueva ----

    /** Pregunta si quiere actualizar. Si ahora no es buen momento, se intenta al volver a la principal. */
    private void maybeShowUpdatePrompt() {
        UpdateChecker.Offer offer = UpdateChecker.offer();
        BrowseFragment browse = findBrowse();
        if (offer == null || browse == null || mUpdatePrompt != null || !mInForeground || isFinishing()
                || getSupportFragmentManager().isStateSaved() || isInPictureInPictureMode()) {
            return;
        }
        // player_frame visible cubre también el reproductor que está a punto de mostrarse
        if (findViewById(R.id.player_frame).getVisibility() == View.VISIBLE || getViewManager().isPlayerOnlyModeEnabled()
                || browse.isSearchShown() || browse.isUploadsShown() || browse.isUpdateShown()
                || !UpdateChecker.shouldPrompt(this, offer)) {
            return;
        }
        mUpdatePrompt = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(getString(R.string.mobile_update_prompt_title, offer.versionName))
                .setMessage(R.string.mobile_update_prompt_msg)
                .setNegativeButton(R.string.mobile_update_prompt_no, (d, w) -> UpdateChecker.markPrompted(this, offer))
                .setPositiveButton(R.string.mobile_update_prompt_yes, (d, w) -> {
                    UpdateChecker.markPrompted(this, offer);
                    BrowseFragment current = findBrowse();
                    if (current != null) {
                        current.openUpdate();
                    }
                })
                // Atrás o tocar fuera cuentan como «No»
                .setOnCancelListener(d -> UpdateChecker.markPrompted(this, offer))
                .setOnDismissListener(d -> mUpdatePrompt = null)
                .show();
    }

    private void dismissUpdatePrompt() {
        if (mUpdatePrompt != null) {
            mUpdatePrompt.dismiss();
            mUpdatePrompt = null;
        }
    }

    private BrowseFragment findBrowse() {
        Fragment fragment = getSupportFragmentManager().findFragmentById(R.id.main_frame);
        return fragment instanceof BrowseFragment ? (BrowseFragment) fragment : null;
    }

    /** BrowseFragment cerró la lista: con atrás vuelve a la pantalla de origen (Búsqueda); con otra pestaña se olvida. */
    void onUploadsClosed(boolean returnToOrigin) {
        Class<? extends Activity> origin = mUploadsOrigin;
        mUploadsOrigin = null;
        if (returnToOrigin && origin != null && !isFinishing()) {
            startActivity(new Intent(this, origin).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
            overridePendingTransition(0, 0);
        }
    }

    // ---- Capa del reproductor ----

    private PlaybackFragment findPlayer() {
        Fragment fragment = getSupportFragmentManager().findFragmentByTag(TAG_PLAYER);
        return fragment instanceof PlaybackFragment ? (PlaybackFragment) fragment : null;
    }

    /** true si la capa del reproductor está a la vista (como cuadro flotante no cuenta). */
    public boolean isPlayerShown() {
        PlaybackFragment player = findPlayer();
        return player != null && player.isAdded() && !player.isHidden() && !player.isMini();
    }

    /** Muestra la capa del reproductor: la crea si falta (primera vez o tras cerrarla) o la vuelve a mostrar (mini reproductor). */
    public void showPlayer() {
        if (isPlayerShown()) {
            return;
        }
        // Si llega un video (enlace externo, notificación) con el aviso abierto, no se queda encima; no cuenta como respuesta
        dismissUpdatePrompt();
        PlaybackFragment player = findPlayer();
        if (player != null && player.isMini()) {
            player.expandFromMini();
            return;
        }
        findViewById(R.id.player_frame).setVisibility(View.VISIBLE);
        FragmentTransaction transaction = getSupportFragmentManager().beginTransaction();
        if (player == null) {
            transaction.add(R.id.player_frame, new PlaybackFragment(), TAG_PLAYER);
        } else {
            transaction.show(player);
        }
        commitSafely(transaction);
        refreshInsets();
    }

    /** true si el reproductor se abrió desde otra pantalla (Búsqueda, Canal) a la que hay que volver. */
    boolean hasPlayerOrigin() {
        return mPlayerOrigin != null;
    }

    /** Desde el reproductor: abre «Descargas» debajo de su capa; quien llama la baja después. */
    void openDownloads() {
        mPlayerOrigin = null; // al bajar no hay que traer otra pantalla encima de Descargas
        BrowseFragment browse = findBrowse();
        if (browse != null) {
            browse.openDownloads();
        }
    }

    /** Baja la capa sin cerrarla (música sonando). Trae de vuelta la pantalla de origen si la hay. */
    void hidePlayer() {
        PlaybackFragment player = findPlayer();
        if (player != null && !player.isHidden()) {
            commitSafely(getSupportFragmentManager().beginTransaction().hide(player));
        }
        findViewById(R.id.player_frame).setVisibility(View.GONE);
        refreshInsets();
        notifyBrowsePlayerClosed();
        returnToOrigin();
    }

    /** El reproductor bajó al cuadro flotante: sigue a la vista, pero la principal vuelve a mandar. */
    void onPlayerMinimized() {
        notifyBrowsePlayerClosed();
        refreshInsets();
    }

    /** BrowseFragment: cuánto asoma el menú lateral (0 a 1). El cuadro está encima y tiene que apartarse. */
    void onDrawerSlide(float offset) {
        PlaybackFragment player = findPlayer();
        if (player != null) {
            player.setDrawerOffset(offset);
        }
    }

    /** Avisa a la pantalla principal de que el reproductor ya no está (la pestaña Shorts vuelve a Inicio). */
    private void notifyBrowsePlayerClosed() {
        BrowseFragment browse = findBrowse();
        if (browse != null) {
            browse.onPlayerClosed();
        }
    }

    /**
     * Quita la capa del todo (el player ya se liberó). Con returnToOrigin trae de vuelta la pantalla de la que se vino;
     * escondida (música cerrada desde la notificación o el mini reproductor) no se trae ninguna.
     */
    void closePlayer(boolean returnToOrigin) {
        PlaybackFragment player = findPlayer();
        if (player != null) {
            commitSafely(getSupportFragmentManager().beginTransaction().remove(player));
        }
        findViewById(R.id.player_frame).setVisibility(View.GONE);
        refreshInsets();
        if (isFinishing()) {
            return;
        }
        notifyBrowsePlayerClosed();
        if (returnToOrigin) {
            returnToOrigin();
        } else {
            mPlayerOrigin = null;
        }
        // Abierto como solo-reproductor (enlace externo): al cerrar se sale a segundo plano, como hacía startParentView
        if (returnToOrigin && getViewManager().isPlayerOnlyModeEnabled()) {
            moveTaskToBack(true);
        }
    }

    private void returnToOrigin() {
        Class<? extends Activity> origin = mPlayerOrigin;
        mPlayerOrigin = null;
        if (origin != null && !isFinishing()) {
            startActivity(new Intent(this, origin).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
            overridePendingTransition(0, 0);
        }
    }

    /** Re-aplica el relleno de las barras (cambia entre horizontal con la capa y el resto). */
    void refreshInsets() {
        ViewCompat.requestApplyInsets(findViewById(android.R.id.content));
    }

    /** Reparte el toque a las vistas sin pasar por el arrastre del reproductor (lo usa para cancelar a los hijos). */
    boolean dispatchToViews(MotionEvent event) {
        return super.dispatchTouchEvent(event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        // Arrastrar hacia abajo para minimizar el reproductor
        if (isPlayerShown()) {
            PlaybackFragment player = findPlayer();
            if (player != null && player.handleMinimizeDrag(event)) {
                return true;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    /** Aplica la transacción ya (la capa debe existir al volver); si hay otra en curso o el estado se guardó, la deja para después. */
    private void commitSafely(FragmentTransaction transaction) {
        try {
            transaction.commitNowAllowingStateLoss();
        } catch (IllegalStateException e) {
            // «FragmentManager is already executing transactions»: se pide desde un ciclo de vida del propio fragmento
            transaction.commitAllowingStateLoss();
        }
    }

    /**
     * MotherActivity fuerza aquí el tema de color de TV. En móvil no se usa.
     */
    @Override
    protected void initTheme() {
        // NOP
    }

    @Override
    public void finish() {
        if (!getViewManager().hasParentView(this)) {
            // Es la raíz: salir de la app
            getViewManager().addOnFinish(mOnFinish);
            Utils.properlyFinishTheApp(this);
        } else {
            finishReally();
        }
    }

    @Override
    public void finishReally() {
        // Línea obligatoria en TV: corrige el orden de las vistas
        getViewManager().startParentView(this);
        super.finishReally();
    }
}
