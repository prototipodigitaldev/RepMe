package com.liskovsoft.smartyoutubetv2.mobile;

import android.graphics.Bitmap;
import android.graphics.Color;

import androidx.core.graphics.ColorUtils;

/**
 * Colores {arriba, abajo} del degradado de «Descargas», siempre claramente visibles y legibles con texto blanco. No usa
 * Palette como el reproductor: con carátulas oscuras elegía tonos casi negros.
 */
final class DownloadColors {
    private static final int HUES = 24;
    private static final float TOP = 0.50f; // brillo HSV de las listas
    private static final float MIN_TOP = 0.42f; // límites del brillo tomado de la carátula
    private static final float MAX_TOP = 0.62f;
    private static final float BOTTOM = 0.18f;
    private static final float GRAY_TOP = 0.42f;
    private static final float MAX_SATURATION = 0.85f;
    private static final double MIN_CONTRAST = 4.5; // texto blanco sobre el color de arriba
    private static final int MIN_COLORED = 6; // % de píxeles con color; menos es un logo o ruido
    // Para las listas, que mezclan carátulas: tonos fijos
    private static final int[] LIST_TONES = {0xFF8E2F3F, 0xFF8C4A1F, 0xFF7D6520, 0xFF2F6B3A, 0xFF1F6B66,
            0xFF24578A, 0xFF3B3F8F, 0xFF5E3587, 0xFF80306B, 0xFF3D5A73};

    private DownloadColors() {
    }

    /** El mismo tono siempre para la misma lista. */
    static int[] ofList(String key) {
        float[] hsv = new float[3];
        Color.colorToHSV(LIST_TONES[(key.hashCode() & 0x7FFFFFFF) % LIST_TONES.length], hsv);
        return gradient(hsv, TOP);
    }

    /**
     * El color que de verdad domina en la carátula: el grupo de tonos vecinos con más peso (cantidad por intensidad),
     * promediado solo entre sí. Promediar la portada entera daba tonos que no están en ella (mostaza + rojo = marrón).
     */
    static int[] ofCover(Bitmap cover) {
        int width = cover.getWidth();
        int[] pixels = new int[width * cover.getHeight()];
        cover.getPixels(pixels, 0, width, 0, 0, width, cover.getHeight());
        int[] weights = new int[HUES];
        int[] hues = new int[pixels.length]; // casilla de cada píxel; -1: no cuenta
        float[] hsv = new float[3];
        int colored = 0;
        for (int i = 0; i < pixels.length; i++) {
            int r = Color.red(pixels[i]), g = Color.green(pixels[i]), b = Color.blue(pixels[i]);
            int max = Math.max(r, Math.max(g, b));
            int min = Math.min(r, Math.min(g, b));
            int chroma = max - min;
            hues[i] = -1;
            if (max < 45 || min > 215 || chroma < 22 || chroma * 100 < max * 22) {
                continue; // casi negro, casi blanco o gris
            }
            Color.colorToHSV(pixels[i], hsv);
            hues[i] = (int) (hsv[0] * HUES / 360) % HUES;
            weights[hues[i]] += chroma;
            colored++;
        }
        if (colored * 100 < pixels.length * MIN_COLORED) {
            hsv[0] = hsv[1] = 0;
            return gradient(hsv, GRAY_TOP); // carátula gris o casi: gris, sin inventar un color por un detalle
        }
        int best = 0;
        int bestWeight = -1;
        for (int i = 0; i < HUES; i++) { // con las vecinas: un tono repartido en dos casillas no pierde
            int weight = weights[(i + HUES - 1) % HUES] + weights[i] + weights[(i + 1) % HUES];
            if (weight > bestWeight) {
                best = i;
                bestWeight = weight;
            }
        }
        long red = 0, green = 0, blue = 0;
        int count = 0;
        for (int i = 0; i < pixels.length; i++) {
            if (hues[i] >= 0 && (hues[i] - best + HUES + 1) % HUES <= 2) {
                red += Color.red(pixels[i]);
                green += Color.green(pixels[i]);
                blue += Color.blue(pixels[i]);
                count++;
            }
        }
        Color.colorToHSV(Color.rgb((int) (red / count), (int) (green / count), (int) (blue / count)), hsv);
        hsv[1] = Math.min(MAX_SATURATION, hsv[1] * 1.1f); // apenas un empujón: el degradado apaga un poco
        float top = Math.max(MIN_TOP, Math.min(MAX_TOP, hsv[2]));
        hsv[2] = top;
        // Amarillos y cianes son claros: se bajan hasta que el texto blanco se lea
        while (ColorUtils.calculateContrast(Color.WHITE, Color.HSVToColor(hsv)) < MIN_CONTRAST) {
            hsv[2] = top -= 0.02f;
        }
        return gradient(hsv, top);
    }

    private static int[] gradient(float[] hsv, float top) {
        hsv[2] = top;
        int first = Color.HSVToColor(hsv);
        hsv[2] = BOTTOM;
        return new int[]{first, Color.HSVToColor(hsv)};
    }
}
