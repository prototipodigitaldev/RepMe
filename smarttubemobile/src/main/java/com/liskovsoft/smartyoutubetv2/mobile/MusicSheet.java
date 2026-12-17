package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.ColorDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;

/**
 * Hoja inferior de la sección Música (opciones de canción, «Guardar en», opciones de lista). Dialog sin marco, pegado
 * abajo, con agarradera: se arrastra con el dedo, se cierra al llevarla hacia abajo, al tocar fuera o con atrás.
 * Entrada y salida las anima la ventana (misma que la hoja de ajustes del reproductor); durante el arrastre solo se
 * mueve translationY de la vista (sin capas ni animaciones caras).
 */
final class MusicSheet {
    private final Context mContext;
    private final Dialog mDialog;
    private final DragLayout mSheet;
    private final LinearLayout mBody;
    private Runnable mOnDismiss;

    MusicSheet(Context context) {
        mContext = context;
        mDialog = new Dialog(context, R.style.PlayerSheetDialog);
        mDialog.setCanceledOnTouchOutside(true);

        mSheet = new DragLayout(context, this);
        mSheet.setOrientation(LinearLayout.VERTICAL);
        mSheet.setBackgroundResource(R.drawable.bg_song_sheet);

        View handle = new View(context);
        handle.setBackgroundResource(R.drawable.bg_settings_handle);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(context, 36), dp(context, 4));
        hp.gravity = Gravity.CENTER_HORIZONTAL;
        hp.topMargin = dp(context, 10);
        hp.bottomMargin = dp(context, 8);
        mSheet.addView(handle, hp);

        mBody = new LinearLayout(context);
        mBody.setOrientation(LinearLayout.VERTICAL);
        mSheet.addView(mBody, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mDialog.setContentView(mSheet);
        Window window = mDialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.BOTTOM);
            window.setDimAmount(0.5f);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        mDialog.setOnDismissListener(d -> {
            if (mOnDismiss != null) {
                mOnDismiss.run();
            }
        });
    }

    Context context() {
        return mContext;
    }

    /** Cambia el contenido (sin cerrar la hoja). scroller: la vista que desplaza (o null) para no robarle el arrastre. */
    void setBody(View body, @Nullable View scroller) {
        mBody.removeAllViews();
        mBody.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mSheet.mScroller = scroller;
        mSheet.setTranslationY(0f);
    }

    /**
     * Popup chico anclado abajo a la izquierda (solo menú ⋯ en horizontal): ancho fijo, esquinas redondeadas en las cuatro
     * puntas y separado del borde, para tapar poco video.
     */
    void setPopup(int widthDp, int marginDp) {
        Window window = mDialog.getWindow();
        if (window == null) {
            return;
        }
        int w = Math.min(dp(mContext, widthDp), mContext.getResources().getDisplayMetrics().widthPixels);
        window.setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT);
        window.setGravity(Gravity.BOTTOM | Gravity.START);
        WindowManager.LayoutParams lp = window.getAttributes();
        lp.x = dp(mContext, marginDp);
        lp.y = dp(mContext, marginDp);
        window.setAttributes(lp);
        mSheet.setBackgroundResource(R.drawable.bg_popup_sheet);
    }

    void setOnDismiss(Runnable onDismiss) {
        mOnDismiss = onDismiss;
    }

    void show() {
        mDialog.show();
    }

    void dismiss() {
        mDialog.dismiss();
    }

    boolean isShowing() {
        return mDialog.isShowing();
    }

    /** Lleva la hoja al fondo y la cierra (fin de un arrastre hacia abajo). */
    private void slideOut() {
        mSheet.animate().translationY(mSheet.getHeight()).setDuration(140).withEndAction(mDialog::dismiss);
    }

    /**
     * Contenedor que decide si el dedo arrastra la hoja o desplaza su contenido: arrastra si empezó en la agarradera/cabecera
     * (primeros 48dp), o si baja con el contenido ya arriba del todo. Hacia arriba solo cede unos dp y vuelve.
     */
    private static final class DragLayout extends LinearLayout {
        private final MusicSheet mOwner;
        private final int mSlop;
        private final int mGrabZone;
        private final int mStretch;
        View mScroller;
        private float mDownY;
        private boolean mDragging;
        private boolean mFromGrab;
        private VelocityTracker mVelocity;

        DragLayout(Context context, MusicSheet owner) {
            super(context);
            mOwner = owner;
            mSlop = ViewConfiguration.get(context).getScaledTouchSlop();
            mGrabZone = dp(context, 48);
            mStretch = dp(context, 6);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    mDownY = e.getRawY();
                    mFromGrab = e.getY() < mGrabZone;
                    mDragging = false;
                    startVelocity(e);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (mVelocity != null) {
                        mVelocity.addMovement(e);
                    }
                    float dy = e.getRawY() - mDownY;
                    if (!mDragging && Math.abs(dy) > mSlop) {
                        boolean atTop = mScroller == null || !mScroller.canScrollVertically(-1);
                        if (mFromGrab || (dy > 0 && atTop)) {
                            mDragging = true;
                            mDownY = e.getRawY() - getTranslationY(); // sin salto al empezar
                            return true;
                        }
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    recycleVelocity();
                    break;
                default:
                    break;
            }
            return false;
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    // Toque sobre una zona sin hijos clicables (agarradera, cabecera): se queda con el gesto
                    mDownY = e.getRawY();
                    mFromGrab = true;
                    startVelocity(e);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (mVelocity != null) {
                        mVelocity.addMovement(e);
                    }
                    float dy = e.getRawY() - mDownY;
                    if (!mDragging && Math.abs(dy) > mSlop) {
                        mDragging = true;
                        mDownY = e.getRawY() - getTranslationY();
                        dy = e.getRawY() - mDownY;
                    }
                    if (mDragging) {
                        // Hacia arriba apenas cede (rebote mínimo): la ventana es del alto de la hoja y más arriba se vería cortada
                        setTranslationY(dy >= 0 ? dy : Math.max(-mStretch, dy * 0.1f));
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    boolean wasDragging = mDragging;
                    float vy = 0f;
                    if (mVelocity != null) {
                        mVelocity.addMovement(e);
                        mVelocity.computeCurrentVelocity(1000);
                        vy = mVelocity.getYVelocity();
                    }
                    recycleVelocity();
                    mDragging = false;
                    if (!wasDragging) {
                        return true;
                    }
                    if (e.getActionMasked() == MotionEvent.ACTION_UP && (getTranslationY() > getHeight() * 0.3f || vy > 1500f)) {
                        mOwner.slideOut();
                    } else {
                        animate().translationY(0f).setDuration(160).start();
                    }
                    return true;
                default:
                    return true;
            }
        }

        private void startVelocity(MotionEvent e) {
            recycleVelocity();
            mVelocity = VelocityTracker.obtain();
            mVelocity.addMovement(e);
        }

        private void recycleVelocity() {
            if (mVelocity != null) {
                mVelocity.recycle();
                mVelocity = null;
            }
        }
    }

    // ---- Piezas comunes ----

    static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics()));
    }

    /** Fila de opción: ícono a la izquierda y texto; 56dp de alto como las filas de la hoja de ajustes. */
    static View row(Context context, @DrawableRes int icon, CharSequence text, Runnable onClick) {
        return row(context, icon, text, onClick, 56, 16);
    }

    static View row(Context context, @DrawableRes int icon, CharSequence text, Runnable onClick, int heightDp, int textSp) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(context, 20), 0, dp(context, 16), 0);
        row.setBackgroundResource(selectableBackground(context));

        ImageView image = new ImageView(context);
        image.setImageResource(icon);
        row.addView(image, new LinearLayout.LayoutParams(dp(context, 24), dp(context, 24)));

        TextView label = new TextView(context);
        label.setText(text);
        label.setTextColor(Color.WHITE);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp);
        label.setMaxLines(1);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMarginStart(dp(context, 20));
        row.addView(label, lp);

        row.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(context, heightDp)));
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    static int selectableBackground(Context context) {
        TypedValue tv = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        return tv.resourceId;
    }

    /** Carátula cuadrada de esquinas redondeadas; con url nula queda el fondo gris con una nota. */
    static ImageView cover(Context context, @Nullable String url, int sizeDp, int radiusDp) {
        ImageView image = new ImageView(context);
        image.setBackgroundResource(R.drawable.bg_music_thumb);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        roundCorners(image, radiusDp);
        image.setLayoutParams(new LinearLayout.LayoutParams(dp(context, sizeDp), dp(context, sizeDp)));
        setCover(image, url);
        return image;
    }

    /** Recorta la vista con esquinas redondeadas (la imagen y su fondo). */
    static void roundCorners(View view, int radiusDp) {
        final float radius = dp(view.getContext(), radiusDp);
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
        view.setClipToOutline(true);
    }

    static void setCover(ImageView image, @Nullable String url) {
        setCover(image, url, 120);
    }

    /** sizeDp: lado al que Glide reduce la imagen (no se baja más de lo que se ve). */
    static void setCover(ImageView image, @Nullable String url, int sizeDp) {
        if (url == null || url.isEmpty()) {
            Glide.with(image).clear(image);
            image.setScaleType(ImageView.ScaleType.CENTER);
            image.setImageResource(R.drawable.ic_music_note);
            image.setAlpha(0.5f);
        } else {
            image.setAlpha(1f);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            Glide.with(image).load(url).override(dp(image.getContext(), sizeDp)).into(image);
        }
    }
}
