package com.liskovsoft.smartyoutubetv2.mobile;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.text.Layout;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.animation.LinearInterpolator;

import androidx.appcompat.widget.AppCompatTextView;

/**
 * Título de una sola línea que, si no cabe, se desliza solo para leerse entero:
 * quieto al principio, desliza despacio hasta el final, pausa, vuelve más rápido y repite.
 *
 * Rendimiento: solo hay trabajo por cuadro mientras desliza; las pausas son postDelayed. Se mide si desborda
 * únicamente al cambiar texto o tamaño (nunca en onDraw). Si el texto cabe no se crea nada. Se detiene y vuelve a 0
 * al salir de pantalla, al quedar invisible o al pasar la app a segundo plano.
 * No usa el marquee nativo (da vueltas en bucle y no respeta este ritmo).
 */
public class MarqueeTitleView extends AppCompatTextView {
    /** Quieto al principio antes de empezar (ms). */
    private static final long START_DELAY_MS = 3000;
    /** Pausa al llegar al final (ms). */
    private static final long END_DELAY_MS = 1500;
    /** Velocidad de ida (dp/s). */
    private static final float SPEED_DP_S = 30f;
    /** La vuelta es más rápida que la ida. */
    private static final float BACK_FACTOR = 2f;
    /** Largo del borde difuminado que avisa de que el texto sigue (dp). */
    private static final float FADE_DP = 16f;

    private final int mGravity0;
    private boolean mOverflow;
    private boolean mConfigured; // ya se aplicó la configuración de texto (la primera vez aunque no desborde)
    private int mMax;           // px que hay que deslizar para ver el final
    private boolean mShown;     // visible y acoplada
    private boolean mSuspended; // tapada por otra capa que sigue «visible» para Android (reproductor grande sobre el mini)
    private ValueAnimator mAnim;
    private final Runnable mGoForward = () -> run(0, mMax, SPEED_DP_S, true);
    private final Runnable mGoBack = () -> run(mMax, 0, SPEED_DP_S * BACK_FACTOR, false);

    public MarqueeTitleView(Context c) {
        this(c, null);
    }

    public MarqueeTitleView(Context c, AttributeSet a) {
        this(c, a, android.R.attr.textViewStyle);
    }

    public MarqueeTitleView(Context c, AttributeSet a, int s) {
        super(c, a, s);
        mGravity0 = getGravity();
        setFadingEdgeLength(Math.round(FADE_DP * getResources().getDisplayMetrics().density));
    }

    @Override
    protected void onTextChanged(CharSequence text, int start, int before, int after) {
        super.onTextChanged(text, start, before, after);
        // El constructor de TextView llama a esto antes de que mi campo exista
        if (getWidth() > 0) {
            evaluate();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (w != ow) {
            evaluate();
        }
    }

    @Override
    public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (visible == mShown) {
            return;
        }
        mShown = visible;
        if (visible) {
            restart();
        } else {
            stop();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        mShown = false;
        stop();
        super.onDetachedFromWindow();
    }

    /** Decide si el texto desborda y ajusta la vista; reinicia el carrusel desde 0 y quieto. */
    private void evaluate() {
        stop();
        int avail = getWidth() - getTotalPaddingLeft() - getTotalPaddingRight();
        CharSequence t = getText();
        float tw = avail > 0 && t != null ? Layout.getDesiredWidth(t, getPaint()) : 0f;
        boolean over = avail > 0 && tw > avail;
        mMax = over ? (int) Math.ceil(tw - avail) : 0;
        // La primera vez se aplica siempre: android:singleLine deja horizontallyScrolling en true y, con el texto centrado,
        // TextView lo centra con un scrollX enorme (~524000 px). El scrollTo(0, 0) de abajo lo sacaba de la vista y el
        // texto corto (el artista) desaparecía.
        if (over != mOverflow || !mConfigured) {
            mConfigured = true;
            mOverflow = over;
            setHorizontalFadingEdgeEnabled(over);
            if (over) {
                // Sin «…» ni centrado: el texto empieza en el borde izquierdo y se mueve con scrollTo
                setEllipsize(null);
                setHorizontallyScrolling(true);
                setGravity((mGravity0 & Gravity.VERTICAL_GRAVITY_MASK) | Gravity.START);
            } else {
                setHorizontallyScrolling(false);
                setEllipsize(TextUtils.TruncateAt.END);
                setGravity(mGravity0);
            }
        }
        scrollTo(0, 0);
        if (mShown || isAttachedToWindow() && getWindowVisibility() == VISIBLE && isShown()) {
            mShown = true;
            restart();
        }
    }

    /**
     * Para el carrusel mientras algo lo tapa sin que Android lo sepa (la vista sigue VISIBLE). Lo avisa quien ya cambia
     * ese estado, así no hay que comprobarlo por cuadro. Al destaparse reanuda desde 0 y quieto.
     */
    public void setSuspended(boolean s) {
        if (s == mSuspended) {
            return;
        }
        mSuspended = s;
        restart();
    }

    private void restart() {
        stop();
        if (!mSuspended && mOverflow && mMax > 0) {
            postDelayed(mGoForward, START_DELAY_MS);
        }
    }

    private void stop() {
        removeCallbacks(mGoForward);
        removeCallbacks(mGoBack);
        if (mAnim != null) {
            mAnim.removeAllListeners();
            mAnim.cancel();
            mAnim = null;
        }
        if (getScrollX() != 0) {
            scrollTo(0, 0);
        }
    }

    private void run(int from, int to, float dpPerSec, final boolean forward) {
        float pxPerSec = dpPerSec * getResources().getDisplayMetrics().density;
        long dur = Math.max(1, Math.round(Math.abs(to - from) / pxPerSec * 1000f));
        ValueAnimator a = ValueAnimator.ofInt(from, to);
        a.setInterpolator(new LinearInterpolator());
        a.setDuration(dur);
        a.addUpdateListener(v -> scrollTo((Integer) v.getAnimatedValue(), 0));
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                mAnim = null;
                postDelayed(forward ? mGoBack : mGoForward, forward ? END_DELAY_MS : START_DELAY_MS);
            }
        });
        mAnim = a;
        a.start();
    }

    // Difuminado solo del lado donde aún hay texto
    @Override
    protected float getLeftFadingEdgeStrength() {
        return mOverflow && getScrollX() > 0 ? 1f : 0f;
    }

    @Override
    protected float getRightFadingEdgeStrength() {
        return mOverflow && getScrollX() < mMax ? 1f : 0f;
    }
}
