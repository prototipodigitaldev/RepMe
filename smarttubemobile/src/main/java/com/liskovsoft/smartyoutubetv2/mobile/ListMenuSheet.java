package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.graphics.Color;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Hoja de opciones de una lista en Música (⋮ de la pantalla de la lista y toque largo en «Tus listas»):
 * cabecera con carátula y nombre, y las opciones que arma quien la abre. Usa la hoja deslizable MusicSheet.
 */
final class ListMenuSheet {
    private final List<Object[]> mItems = new ArrayList<>();
    private boolean mCompact;

    /** Versión chica: 360dp de ancho, cabecera con miniatura de 36dp y filas de 48dp (menú ⋯ del reproductor). */
    ListMenuSheet compact() {
        mCompact = true;
        return this;
    }

    /** Agrega una opción; action corre después de cerrar la hoja. */
    ListMenuSheet add(@DrawableRes int icon, CharSequence text, Runnable action) {
        mItems.add(new Object[]{icon, text, action});
        return this;
    }

    void show(Context c, @Nullable CharSequence title, @Nullable CharSequence subtitle, @Nullable String coverUrl) {
        final MusicSheet sheet = new MusicSheet(c);

        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);

        LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(MusicSheet.dp(c, 20), MusicSheet.dp(c, 4), MusicSheet.dp(c, 20), MusicSheet.dp(c, 12));
        head.addView(MusicSheet.cover(c, coverUrl, mCompact ? 36 : 48, 6));
        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.setMarginStart(MusicSheet.dp(c, mCompact ? 12 : 14));
        head.addView(texts, tp);
        texts.addView(line(c, title, Color.WHITE, mCompact ? 14 : 16, true));
        if (!TextUtils.isEmpty(subtitle)) {
            texts.addView(line(c, subtitle, 0xFFAAAAAA, mCompact ? 12 : 13, false));
        }
        root.addView(head);
        root.addView(SongMenuSheet.divider(c));

        LinearLayout rows = new LinearLayout(c);
        rows.setOrientation(LinearLayout.VERTICAL);
        for (Object[] item : mItems) {
            final Runnable action = (Runnable) item[2];
            rows.addView(MusicSheet.row(c, (Integer) item[0], (CharSequence) item[1], () -> {
                sheet.dismiss();
                action.run();
            }, mCompact ? 48 : 56, mCompact ? 15 : 16));
        }
        ScrollView scroll = new ScrollView(c);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(rows);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.setPadding(0, 0, 0, MusicSheet.dp(c, 8));

        if (mCompact) {
            sheet.setPopup(360, 16);
            // Tope de alto: 60 % de la pantalla; lo que no quepa se desplaza
            int max = Math.round(c.getResources().getDisplayMetrics().heightPixels * 0.6f) - MusicSheet.dp(c, 100);
            if (MusicSheet.dp(c, 48) * mItems.size() > max) {
                scroll.getLayoutParams().height = Math.max(max, MusicSheet.dp(c, 48));
            }
        }
        sheet.setBody(root, scroll);
        sheet.show();
    }

    private static TextView line(Context c, CharSequence text, int color, int sp, boolean bold) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (bold) {
            t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        }
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }
}
