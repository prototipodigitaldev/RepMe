package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.CommentsReceiver;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionCategory;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.AppDialogView;
import com.liskovsoft.smartyoutubetv2.common.misc.MotherActivity;

import java.util.ArrayList;
import java.util.List;

/**
 * Vista móvil de AppDialogView (selector de cuentas y otros diálogos de opciones). Equivale a
 * AppDialogActivity + AppDialogFragment (TV), sin Leanback: una Activity con tema de diálogo y una lista simple.<br/>
 * Soporta categorías de tipo radio, casillas, interruptor, botón, lista de textos y texto largo.
 * Comentarios se pintan con CommentsAdapter; el chat no se soporta aún: se omite con una línea en el log.
 */
public class MobileAppDialogActivity extends MotherActivity implements AppDialogView {
    private static final String TAG = MobileAppDialogActivity.class.getSimpleName();
    private AppDialogPresenter mPresenter;
    private TextView mTitleView;
    private LinearLayout mContent;
    private boolean mIsPaused;
    private boolean mIsTransparent;
    private boolean mIsOverlay;
    private boolean mIsFinished;
    private int mId;
    // Receptor de comentarios activo: se suelta al destruir para no retener la Activity
    private CommentsReceiver mCommentsReceiver;
    // Lista de comentarios, si la hay: mientras pueda subir, el dedo sobre ella la desplaza y no arrastra la hoja
    private RecyclerView mList;

    @Override
    public android.content.res.Resources getResources() {
        // No hereda de MobileActivity, pero arma sus filas con dp(): misma protección contra el cambio de densidad
        return MobileActivity.keepAppDensity(super.getResources());
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(buildLayout());

        // Igual que TV: setView en onCreate y onViewInitialized cuando la vista ya está armada
        mPresenter = AppDialogPresenter.instance(this);
        mPresenter.setView(this);
        mPresenter.onViewInitialized();
    }

    @Override
    protected void onPause() {
        super.onPause();
        mIsPaused = true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        mIsPaused = false;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        if (mCommentsReceiver != null) {
            mCommentsReceiver.setCallback(null);
            mCommentsReceiver = null;
        }

        if (mPresenter != null && mPresenter.getView() == this) {
            mPresenter.onViewDestroyed();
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
        // Igual que TV: avisar al presenter (ejecuta los onFinish pendientes) y destruir el diálogo
        if (!mIsFinished) {
            mIsFinished = true;

            if (mPresenter != null) {
                mPresenter.onFinish();
            }
        }

        finishReally();
    }

    private static final int COLOR_SHEET = 0xFF212121;
    private static final int COLOR_TEXT = 0xFFF1F1F1;
    private static final int COLOR_TEXT_DIM = 0xFFAAAAAA;
    private static final int COLOR_ACCENT = 0xFF3EA6FF;

    /**
     * Hoja oscura anclada abajo con esquinas superiores redondeadas; el resto de la pantalla queda atenuado
     * (tema translúcido) y tocarlo cierra el diálogo.
     */
    private View buildLayout() {
        FrameLayout outer = new FrameLayout(this);
        outer.setOnClickListener(v -> finish());

        ScrollView scroll = new DragSheet();
        scroll.setFillViewport(false);
        float r = dp(12);
        GradientDrawable sheet = new GradientDrawable();
        sheet.setColor(COLOR_SHEET);
        sheet.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        scroll.setBackground(sheet);
        // Para que tocar la hoja no cierre el diálogo
        scroll.setOnClickListener(v -> { });
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        outer.addView(scroll, sp);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, 0, 0, dp(8));
        scroll.addView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Agarradera: indica que la hoja se puede arrastrar hacia abajo
        View handle = new View(this);
        handle.setBackgroundResource(R.drawable.bg_settings_handle);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(36), dp(4));
        hp.gravity = Gravity.CENTER_HORIZONTAL;
        hp.topMargin = dp(10);
        hp.bottomMargin = dp(8);
        root.addView(handle, hp);

        mTitleView = new TextView(this);
        mTitleView.setTextColor(COLOR_TEXT);
        mTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        mTitleView.setTypeface(Typeface.DEFAULT_BOLD);
        mTitleView.setPadding(dp(24), dp(12), dp(24), dp(12));
        mTitleView.setVisibility(View.GONE);
        root.addView(mTitleView);

        mContent = new LinearLayout(this);
        mContent.setOrientation(LinearLayout.VERTICAL);
        root.addView(mContent);

        root.addView(divider());
        TextView close = new TextView(this);
        close.setText(R.string.mobile_dialog_close);
        styleItem(close);
        close.setGravity(Gravity.CENTER_VERTICAL);
        close.setOnClickListener(v -> finish());
        root.addView(close, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        return outer;
    }

    /** ScrollView de la hoja que además se cierra arrastrándola hacia abajo (como MusicSheet.DragLayout). */
    private final class DragSheet extends ScrollView {
        private final int mSlop = ViewConfiguration.get(MobileAppDialogActivity.this).getScaledTouchSlop();
        private final int mGrabZone = dp(48);
        private final int[] mListPos = new int[2];
        private float mDownY;
        private boolean mDecided; // el gesto ya es arrastre o desplazamiento: no cambia hasta levantar el dedo
        private boolean mDragging;
        private boolean mFromGrab;
        private boolean mOnList;
        private boolean mClosing;
        private VelocityTracker mVelocity;

        DragSheet() {
            super(MobileAppDialogActivity.this);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent e) {
            if (mClosing) {
                return true;
            }

            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    mDownY = e.getRawY();
                    mFromGrab = e.getY() < mGrabZone;
                    mOnList = isOnList(e);
                    mDragging = false;
                    recycleVelocity();
                    mVelocity = VelocityTracker.obtain();
                    track(e);
                    // true en el DOWN: estaba en fling, así que este gesto es de desplazamiento
                    mDecided = super.onInterceptTouchEvent(e);
                    return mDecided;
                case MotionEvent.ACTION_MOVE:
                    track(e);
                    // Antes que super: ScrollView también intercepta y se quedaría con el gesto
                    if (startsDrag(e)) {
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    recycleVelocity();
                    break;
                default:
                    break;
            }

            return super.onInterceptTouchEvent(e);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (mClosing) {
                return true;
            }

            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    if (!mDragging) {
                        // Aquí llega directo cuando el DOWN cayó sin hijos clicables (título, agarradera)
                        track(e);
                        if (startsDrag(e)) {
                            // super ya recibió el DOWN: se le cancela el gesto
                            MotionEvent cancel = MotionEvent.obtain(e);
                            cancel.setAction(MotionEvent.ACTION_CANCEL);
                            super.onTouchEvent(cancel);
                            cancel.recycle();
                        }
                    } else {
                        track(e);
                    }
                    if (mDragging) {
                        setTranslationY(Math.max(0f, e.getRawY() - mDownY));
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (mDragging) {
                        release(e);
                        return true;
                    }
                    recycleVelocity();
                    break;
                default:
                    if (mDragging) {
                        return true;
                    }
                    break;
            }

            return super.onTouchEvent(e);
        }

        private boolean startsDrag(MotionEvent e) {
            float dy = e.getRawY() - mDownY;

            if (mDecided || Math.abs(dy) <= mSlop) {
                return false;
            }

            mDecided = true;

            if (dy > 0 && (mFromGrab || !canScrollVertically(-1)) && !(mOnList && mList != null && mList.canScrollVertically(-1))) {
                mDragging = true;
                animate().cancel();
                mDownY = e.getRawY() - getTranslationY(); // sin salto al empezar
            }

            return mDragging;
        }

        private void release(MotionEvent e) {
            float vy = 0f;

            if (mVelocity != null) {
                track(e);
                mVelocity.computeCurrentVelocity(1000);
                vy = mVelocity.getYVelocity();
            }

            recycleVelocity();
            mDragging = false;

            if (e.getActionMasked() == MotionEvent.ACTION_UP && (getTranslationY() > getHeight() * 0.3f || vy > 1500f)) {
                mClosing = true;
                animate().translationY(getHeight()).setDuration(140).withEndAction(() -> {
                    finish(); // el de la Activity: avisa al presenter
                    overridePendingTransition(0, 0); // la hoja ya salió: otra animación haría parpadeo
                }).start();
            } else {
                animate().translationY(0f).setDuration(160).start();
            }
        }

        private boolean isOnList(MotionEvent e) {
            if (mList == null) {
                return false;
            }

            mList.getLocationOnScreen(mListPos);
            float x = e.getRawX() - mListPos[0];
            float y = e.getRawY() - mListPos[1];

            return x >= 0 && x < mList.getWidth() && y >= 0 && y < mList.getHeight();
        }

        // En coordenadas de pantalla: las de la vista se mueven con la hoja y la velocidad saldría casi nula
        private void track(MotionEvent e) {
            if (mVelocity != null) {
                float dx = e.getRawX() - e.getX();
                float dy = e.getRawY() - e.getY();
                e.offsetLocation(dx, dy);
                mVelocity.addMovement(e);
                e.offsetLocation(-dx, -dy);
            }
        }

        private void recycleVelocity() {
            if (mVelocity != null) {
                mVelocity.recycle();
                mVelocity = null;
            }
        }
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(0x1FFFFFFF);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2)));
        return v;
    }

    /** Estilo común de fila: 48dp mínimo, texto claro 15sp, padding lateral 24dp y ripple. */
    private void styleItem(TextView t) {
        t.setTextColor(COLOR_TEXT);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setMinHeight(dp(48));
        t.setPadding(dp(24), dp(8), dp(24), dp(8));
        t.setGravity(Gravity.CENTER_VERTICAL);
        TypedValue tv = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) {
            t.setBackgroundResource(tv.resourceId);
        }
        if (t instanceof CompoundButton) {
            // Casilla/radio visibles en oscuro: acento azul marcado, gris claro sin marcar
            ColorStateList tint = new ColorStateList(
                    new int[][]{{android.R.attr.state_checked}, {}},
                    new int[]{COLOR_ACCENT, COLOR_TEXT_DIM});
            ((CompoundButton) t).setButtonTintList(tint);
        }
    }

    @Override
    public void show(List<OptionCategory> categories, CharSequence title, boolean isExpandable, boolean isTransparent, boolean isOverlay, int id) {
        mIsTransparent = isTransparent;
        mIsOverlay = isOverlay;
        mId = id;

        // Puede llamarse desde otro hilo, o cuando el diálogo ya está abierto (diálogo anidado): se reconstruye todo
        runOnUiThread(() -> render(categories, title));
    }

    private void render(List<OptionCategory> categories, CharSequence title) {
        if (mContent == null) {
            return;
        }

        mContent.removeAllViews();
        mList = null;

        // Con una sola categoría y sin título propio, su nombre hace de título del diálogo
        boolean single = categories != null && categories.size() == 1;
        CharSequence dialogTitle = !TextUtils.isEmpty(title) ? title : (single ? categories.get(0).title : null);

        mTitleView.setText(dialogTitle);
        mTitleView.setVisibility(TextUtils.isEmpty(dialogTitle) ? View.GONE : View.VISIBLE);

        if (categories == null) {
            return;
        }

        for (OptionCategory category : categories) {
            addCategory(category, single && TextUtils.isEmpty(title));
        }
    }

    private void addCategory(OptionCategory category, boolean titleAlreadyShown) {
        if (category == null || category.options == null) {
            return;
        }

        if (category.type == OptionCategory.TYPE_COMMENTS) {
            addComments(category);
            return;
        }

        if (category.type == OptionCategory.TYPE_CHAT) {
            Log.e(TAG, "Tipo de categoría no soportado en móvil: %d", category.type);
            return;
        }

        if (!titleAlreadyShown && !TextUtils.isEmpty(category.title)) {
            TextView header = new TextView(this);
            header.setText(category.title);
            header.setTextColor(COLOR_TEXT_DIM);
            header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            header.setPadding(dp(24), dp(12), dp(24), dp(4));
            mContent.addView(header);
        }

        switch (category.type) {
            case OptionCategory.TYPE_RADIO_LIST:
                addRadioList(category);
                break;
            case OptionCategory.TYPE_CHECKBOX_LIST:
            case OptionCategory.TYPE_SINGLE_SWITCH:
                for (OptionItem item : category.options) {
                    addCheckItem(item);
                }
                break;
            case OptionCategory.TYPE_SINGLE_BUTTON:
                for (OptionItem item : category.options) {
                    addButtonItem(item);
                }
                break;
            case OptionCategory.TYPE_STRING_LIST:
            case OptionCategory.TYPE_LONG_TEXT:
                for (OptionItem item : category.options) {
                    addTextItem(item, category.type == OptionCategory.TYPE_STRING_LIST);
                }
                break;
            default:
                Log.e(TAG, "Tipo de categoría desconocido: %d", category.type);
        }
    }

    /** Comentarios: lista con altura fija (la hoja es un ScrollView) alimentada por el receptor de la categoría. */
    private void addComments(OptionCategory category) {
        if (category.options.isEmpty() || category.options.get(0).getCommentsReceiver() == null) {
            return;
        }

        FrameLayout box = new FrameLayout(this);
        TextView status = new TextView(this);
        status.setTextColor(COLOR_TEXT_DIM);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(24), dp(24), dp(24), dp(24));

        RecyclerView list = new RecyclerView(this);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setItemAnimator(null);
        CommentsAdapter adapter = new CommentsAdapter(status);
        list.setAdapter(adapter);
        box.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        box.addView(status, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        mContent.addView(box, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.round(getResources().getDisplayMetrics().heightPixels * 0.6f)));

        mCommentsReceiver = category.options.get(0).getCommentsReceiver();
        adapter.attach(mCommentsReceiver, list);
        mList = list;
    }

    private void addRadioList(OptionCategory category) {
        List<RadioButton> buttons = new ArrayList<>();

        // AccountSettingsPresenter marca «Ninguna» siempre (isSelected=true) y además la cuenta activa.
        // Como los RadioButton van sueltos (sin RadioGroup), quedaban dos marcados: gana el último seleccionado.
        int lastSelected = -1;
        int i = 0;
        for (OptionItem item : category.options) {
            if (item.isSelected()) {
                lastSelected = i;
            }
            i++;
        }

        i = 0;
        for (OptionItem item : category.options) {
            RadioButton radio = new RadioButton(this);
            radio.setText(withDescription(item));
            radio.setChecked(i++ == lastSelected);
            styleItem(radio);
            radio.setOnClickListener(v -> {
                // Como en TV: el elegido recibe onSelect(true); el callback puede cerrar el diálogo
                item.onSelect(true);

                if (!mIsFinished) {
                    for (RadioButton other : buttons) {
                        other.setChecked(other == radio);
                    }
                }
            });
            buttons.add(radio);
            mContent.addView(radio);
        }
    }

    private void addCheckItem(OptionItem item) {
        CheckBox check = new CheckBox(this);
        check.setText(withDescription(item));
        check.setChecked(item.isSelected());
        styleItem(check);
        check.setOnCheckedChangeListener((CompoundButton button, boolean isChecked) -> {
            // Como en TV: los radio asociados se apagan al marcar este
            if (isChecked) {
                OptionItem[] radioItems = item.getRadio();

                if (radioItems != null) {
                    for (OptionItem radioItem : radioItems) {
                        radioItem.onSelect(false);
                    }
                }
            }

            item.onSelect(isChecked);
        });
        mContent.addView(check);
    }

    private void addButtonItem(OptionItem item) {
        TextView button = new TextView(this);
        styleItem(button);
        button.setText(item.getTitle());
        button.setOnClickListener(v -> item.onSelect(true));
        mContent.addView(button);
    }

    private void addTextItem(OptionItem item, boolean clickable) {
        TextView text = new TextView(this);
        text.setText(withDescription(item));
        styleItem(text);
        // Los ítems de lista de texto (p. ej. «Cerrar sesión») se tocan como en TV: onSelect(true).
        // El texto largo es solo lectura: sin fondo táctil ni listener.
        if (clickable) {
            text.setOnClickListener(v -> item.onSelect(true));
        } else {
            text.setBackground(null);
        }
        mContent.addView(text);
    }

    private static CharSequence withDescription(OptionItem item) {
        CharSequence title = item.getTitle();
        CharSequence description = item.getDescription();

        return TextUtils.isEmpty(description) ? title : TextUtils.concat(title, "\n", description);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void goBack() {
        finish();
    }

    @Override
    public void clearBackstack() {
        // NOP: no hay pila de categorías, la lista es plana
    }

    @Override
    public boolean canGoBack() {
        return false;
    }

    @Override
    public boolean isShown() {
        return !mIsPaused && !isFinishing();
    }

    @Override
    public boolean isTransparent() {
        return mIsTransparent;
    }

    @Override
    public boolean isOverlay() {
        return mIsOverlay;
    }

    @Override
    public boolean isPaused() {
        return mIsPaused;
    }

    @Override
    public int getViewId() {
        return mId;
    }
}
