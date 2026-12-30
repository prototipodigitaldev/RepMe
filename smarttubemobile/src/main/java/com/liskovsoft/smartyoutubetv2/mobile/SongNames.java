package com.liskovsoft.smartyoutubetv2.mobile;

import java.text.Normalizer;

/**
 * De los datos de una canción a nombres de carpeta y archivo. Igual que nombres.js de RepMe para PC, para que las
 * dos bibliotecas queden iguales. Sin dependencias de Android ni disco.
 */
final class SongNames {
    // En unidades UTF-16: como mucho 3 bytes UTF-8 cada una (180), así que con « (2)», la extensión y el prefijo
    // «.pending-…-» de MediaStore no se llega a los 255 bytes del sistema de archivos
    private static final int MAX = 60;

    private SongNames() {
    }

    static String safe(String text, String fallback) {
        String clean = Normalizer.normalize(text != null ? text : "", Normalizer.Form.NFC)
                .replaceAll("\\p{C}", "") // control, invisibles y sustitutos sueltos
                .replaceAll("[<>:\"/\\\\|?*]", "_")
                .replaceAll("[\\s\\p{Z}]+", " ")
                // En Android un punto inicial oculta el archivo («...Baby One More Time»)
                .replaceFirst("^[ .]+", "");
        if (clean.length() > MAX) {
            // Sin partir un par sustituto: medio emoji no es un nombre válido
            clean = clean.substring(0, Character.isHighSurrogate(clean.charAt(MAX - 1)) ? MAX - 1 : MAX);
        }
        // Sin puntos ni espacios al final (la PC los ignora); con lo anterior, tampoco quedan «.» ni «..»
        String name = clean.replaceFirst("[ .]+$", "");
        if (name.isEmpty()) {
            name = fallback;
        }
        // Nombres que Windows toma por dispositivos: la biblioteca se puede copiar a la PC
        return name.matches("(?i)(CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|(COM|LPT)[0-9¹²³]) *(\\..*)?") ? "_" + name : name;
    }

    /** Carpetas (artista y, si hay, álbum) bajo RepMe. */
    static String[] folders(String artist, String album) {
        String first = safe(artist != null ? artist.replaceFirst(" - Topic$", "") : null, "Artista desconocido");
        return album == null || album.isEmpty() ? new String[]{first} : new String[]{first, safe(album, "Álbum desconocido")};
    }

    static String title(String title) {
        return safe(title, "Sin título");
    }
}
