package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * Tarjeta de género, igual que en RepMe para PC: 16:9, nombre arriba a la izquierda y la carátula inclinada, asomando
 * por la esquina. Se mide sola para que valga en cualquier ancho (también al girar).
 */
final class GenreCardView extends ViewGroup {
    final TextView name;
    final ImageView cover;

    GenreCardView(Context context) {
        super(context);
        final float density = context.getResources().getDisplayMetrics().density;
        clip(this, density * 8);

        cover = new ImageView(context);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackgroundColor(0x40000000); // recuadro oscuro mientras no hay imagen
        cover.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        cover.setRotation(25);
        cover.setElevation(density * 3);
        clip(cover, density * 4);
        addView(cover);

        name = new TextView(context);
        name.setTextColor(Color.WHITE);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); // lo anuncia la tarjeta
        name.setElevation(density * 4); // por encima de la carátula
        addView(name);

        TypedValue ripple = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        setForeground(context.getDrawable(ripple.resourceId));
    }

    private static void clip(View view, float radius) {
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
        view.setClipToOutline(true);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int side = MeasureSpec.makeMeasureSpec(Math.round(width * 0.38f), MeasureSpec.EXACTLY);
        cover.measure(side, side);
        name.measure(MeasureSpec.makeMeasureSpec(Math.max(0, width - dp(24)), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        setMeasuredDimension(width, width * 9 / 16);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int width = r - l;
        int height = b - t;
        int side = cover.getMeasuredWidth();
        int right = width + Math.round(width * 0.07f);
        int bottom = height + Math.round(height * 0.12f);
        cover.layout(right - side, bottom - side, right, bottom);
        name.layout(dp(12), dp(10), dp(12) + name.getMeasuredWidth(), dp(10) + name.getMeasuredHeight());
    }
}
