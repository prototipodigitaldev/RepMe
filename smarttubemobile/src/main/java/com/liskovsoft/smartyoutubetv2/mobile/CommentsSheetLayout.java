package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;

/**
 * Panel de comentarios que se cierra arrastrándolo hacia abajo (mismo gesto que la hoja de MobileAppDialogActivity):
 * desde la cabecera siempre; desde la lista solo si ya está arriba del todo.
 */
public class CommentsSheetLayout extends LinearLayout {
    private final int mSlop;
    private View mList;
    private Runnable mOnDragClose;
    private boolean mDragEnabled = true;
    private float mDownX;
    private float mDownY;
    private boolean mDecided; // el gesto ya es arrastre o desplazamiento: no cambia hasta levantar el dedo
    private boolean mDragging;
    private boolean mFromHeader;
    private boolean mClosing;
    private VelocityTracker mVelocity;
    private final Runnable mFinishClose = () -> {
        if (mOnDragClose != null) {
            mOnDragClose.run();
        }
    };

    public CommentsSheetLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        mSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        mList = findViewById(R.id.comments_list);
    }

    void setOnDragClose(Runnable onDragClose) {
        mOnDragClose = onDragClose;
    }

    /** En horizontal es un panel lateral: no se arrastra. */
    void setDragEnabled(boolean enabled) {
        mDragEnabled = enabled;
    }

    /** Vuelve a su sitio y olvida el gesto y el cierre en curso (un cierre viejo no debe cerrar la hoja recién abierta). */
    void reset() {
        animate().cancel(); // cancelar también descarta el withEndAction
        setTranslationY(0f);
        mClosing = false;
        mDragging = false;
        mDecided = true;
        recycleVelocity();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        if (mClosing) {
            return true;
        }

        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mDownX = e.getRawX();
                mDownY = e.getRawY();
                // Cabecera: todo lo que está encima del contenedor de la lista
                mFromHeader = e.getY() < ((View) mList.getParent()).getTop();
                mDragging = false;
                mDecided = !mDragEnabled;
                recycleVelocity();
                mVelocity = VelocityTracker.obtain();
                track(e);
                break;
            case MotionEvent.ACTION_MOVE:
                track(e);
                return startsDrag(e);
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
        if (mClosing) {
            return true;
        }

        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                // También llega aquí cuando el DOWN cayó sin hijos clicables (rayita, título)
                track(e);
                if (mDragging || startsDrag(e)) {
                    setTranslationY(Math.max(0f, e.getRawY() - mDownY));
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (mDragging) {
                    release(e);
                } else {
                    recycleVelocity();
                }
                break;
            default:
                break;
        }

        return true; // la hoja nunca deja pasar toques a lo que hay debajo
    }

    private boolean startsDrag(MotionEvent e) {
        float dx = Math.abs(e.getRawX() - mDownX);
        float dy = e.getRawY() - mDownY;

        if (mDecided || (dx <= mSlop && Math.abs(dy) <= mSlop)) {
            return false;
        }

        mDecided = true;

        if (dy > mSlop && dy > dx && (mFromHeader || !mList.canScrollVertically(-1))) {
            mDragging = true;
            animate().cancel();
            mDownY = e.getRawY() - getTranslationY(); // sin salto al empezar
            getParent().requestDisallowInterceptTouchEvent(true);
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
            animate().translationY(getHeight()).setDuration(140).withEndAction(mFinishClose).start();
        } else {
            animate().translationY(0f).setDuration(160).start();
        }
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
