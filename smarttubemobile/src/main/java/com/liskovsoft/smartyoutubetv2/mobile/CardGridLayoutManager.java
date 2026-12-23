package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/** Rejilla de tarjetas de video que, al acostar y volver a parar el teléfono, deja la lista donde estaba. */
class CardGridLayoutManager extends GridLayoutManager {
    // Lo recordado de vertical: primera tarjeta visible, sus píxeles y cuántas había
    private int mSavedPosition = RecyclerView.NO_POSITION;
    private int mSavedOffset;
    private int mSavedCount;
    // Primera visible en horizontal (inicio de fila) mientras no se desplace
    private int mRowStart;

    CardGridLayoutManager(Context context, int columns) {
        super(context, columns);
    }

    /** @param keepPosition false en las filas de Música: ahí las columnas no cambian nada */
    void applyColumns(int columns, boolean keepPosition) {
        if (columns == getSpanCount()) {
            return;
        }

        int first = keepPosition ? findFirstVisibleItemPosition() : RecyclerView.NO_POSITION;
        View view = first != RecyclerView.NO_POSITION ? findViewByPosition(first) : null;

        if (view == null) {
            forget();
            setSpanCount(columns);
            return;
        }

        int target = first;
        int offset = 0;

        if (columns > 1) {
            mSavedPosition = first;
            // scrollToPositionWithOffset cuenta desde el padding hasta el borde con margen incluido
            mSavedOffset = getDecoratedTop(view) - ((RecyclerView.LayoutParams) view.getLayoutParams()).topMargin - getPaddingTop();
            mSavedCount = getItemCount();
            mRowStart = first - first % columns;
        } else {
            // Si no se desplazó acostado, vuelve exacto; si no, a la zona a la que llegó
            if (mSavedPosition != RecyclerView.NO_POSITION && first == mRowStart && getItemCount() == mSavedCount) {
                target = mSavedPosition;
                offset = mSavedOffset;
            }
            forget();
        }

        setSpanCount(columns);
        scrollToPositionWithOffset(target, offset);
    }

    private void forget() {
        mSavedPosition = RecyclerView.NO_POSITION;
    }

    // Sección nueva, recarga o cambios en la lista: lo recordado ya no vale

    @Override
    public void onItemsChanged(@NonNull RecyclerView recyclerView) {
        super.onItemsChanged(recyclerView);
        forget();
    }

    @Override
    public void onItemsAdded(@NonNull RecyclerView recyclerView, int positionStart, int itemCount) {
        super.onItemsAdded(recyclerView, positionStart, itemCount);
        forget();
    }

    @Override
    public void onItemsRemoved(@NonNull RecyclerView recyclerView, int positionStart, int itemCount) {
        super.onItemsRemoved(recyclerView, positionStart, itemCount);
        forget();
    }

    @Override
    public void onItemsMoved(@NonNull RecyclerView recyclerView, int from, int to, int itemCount) {
        super.onItemsMoved(recyclerView, from, to, itemCount);
        forget();
    }

    @Override
    public void onAdapterChanged(@Nullable RecyclerView.Adapter oldAdapter, @Nullable RecyclerView.Adapter newAdapter) {
        super.onAdapterChanged(oldAdapter, newAdapter);
        forget();
    }
}
